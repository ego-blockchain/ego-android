package com.egoblockchain.wallet

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.util.Base64
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import com.egoblockchain.egokit.writeSyncedText
import com.egoblockchain.egokit.AccountRecord
import com.egoblockchain.egokit.EgoAI
import com.egoblockchain.egokit.EgoShareLink
import com.egoblockchain.egokit.Hex
import com.egoblockchain.egokit.ChatAlerts
import com.egoblockchain.egokit.PushRelay
import com.egoblockchain.egokit.Messenger
import com.egoblockchain.egokit.MessengerPQ
import com.egoblockchain.egokit.RatchetCache
import com.egoblockchain.egokit.SecureBytes
import com.egoblockchain.egokit.askEgoAI
import com.egoblockchain.egokit.deliver
import com.egoblockchain.egokit.egoJson
import com.egoblockchain.egokit.mail
import com.egoblockchain.egokit.sendMail
import com.egoblockchain.wallet.ui.shortAddress
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.JsonObject
import java.io.ByteArrayOutputStream
import java.io.File
import java.util.UUID

@Serializable
data class ThreadMessage(
    val id: String,
    val from: String,
    val to: String,
    val ts: Long,
    val type: String,
    val text: String,
    val replyTo: String? = null,
    val reactions: Map<String, String> = emptyMap(),
    val editedAt: Long? = null,
    val delivered: Boolean = false,
    val read: Boolean = false,
) {
    fun mine(me: String) = from == me

    val link: EgoShareLink? get() = if (type == "file_bundle") EgoShareLink.parse(text) else null

    val preview: String
        get() = when (type) {
            "file_bundle" -> "📎 " + (link?.name ?: "File")
            "decrypt_key" -> "🔑 File key"
            else -> text
        }
}

@Serializable
data class PhoneContact(
    val address: String,
    val name: String = "",
    val ed25519: String,
    val sharedKeyHex: String,
    val status: String,
    val token: String = "",
    val addedAt: Long = 0,
    val lastRequestAt: Long = 0,
    val unverified: Boolean = false,
    val pq: Boolean = false,
    val peerMlkem: String = "",
    val peerDm2: Boolean = false,
    val prevKeyHex: String = "",
    val prevUntil: Long = 0,
    val rekeyRoot: String = "",
    val rekeyMsg: String = "",
    val rekeyStarted: Long = 0,
    val rekeySentAt: Long = 0,
    val pqKeySentAt: Long = 0,
    val pqKeyFirst: Long = 0,
    val toldDm2: Int = 0,
) {
    val contact: AccountRecord.Contact
        get() = AccountRecord.Contact(address = address, name = name, ed25519 = ed25519, sharedKeyHex = sharedKeyHex, prevKeyHex = prevKeyHex, prevUntil = prevUntil, pq = pq)
}

@Serializable
data class Stamped(val value: String, val at: Long)

@Serializable
data class AIMessage(val id: String, val fromMe: Boolean, val text: String, val ts: Long)

@Serializable
private data class SavedMessenger(
    val owner: String,
    val threads: Map<String, List<ThreadMessage>> = emptyMap(),
    val ai: List<AIMessage> = emptyList(),
    val lastRead: Map<String, Long> = emptyMap(),
    val cursors: Map<String, Long> = emptyMap(),
    val seen: List<String> = emptyList(),
    val phoneContacts: List<PhoneContact> = emptyList(),
    val avatars: Map<String, String> = emptyMap(),
    val myAvatar: String = "",
    val myToken: String = "",
    val myName: String = "",
    val historyAskedAt: Long = 0,
    val blocks: List<AccountRecord.Block> = emptyList(),
    val deleted: List<String> = emptyList(),
    val clearedAt: Map<String, Long> = emptyMap(),
    val myRenames: Map<String, Stamped> = emptyMap(),
    val theirNames: Map<String, Stamped> = emptyMap(),
    val customAvatars: Map<String, Stamped> = emptyMap(),
    val avatarsAt: Map<String, Long> = emptyMap(),
    val myNameAt: Long = 0,
)

class MessengerStore(private val model: AppModel, private val account: AccountStore) {
    var threads by mutableStateOf<Map<String, List<ThreadMessage>>>(emptyMap())
        private set
    var ai by mutableStateOf<List<AIMessage>>(emptyList())
        private set
    var lastRead by mutableStateOf<Map<String, Long>>(emptyMap())
        private set
    var phoneContacts by mutableStateOf<List<PhoneContact>>(emptyList())
        private set
    var avatars by mutableStateOf<Map<String, String>>(emptyMap())
        private set
    var myAvatar by mutableStateOf("")
        private set
    var myName by mutableStateOf("")
        private set
    var thinking by mutableStateOf(false)
        private set
    var outgoing by mutableStateOf<Set<String>>(emptySet())
        private set
    var sending by mutableStateOf(false)
        private set
    var refreshing by mutableStateOf(false)
        private set
    var historyAskedAt by mutableStateOf(0L)
        private set
    var blocks by mutableStateOf<List<AccountRecord.Block>>(emptyList())
        private set
    var myRenames by mutableStateOf<Map<String, Stamped>>(emptyMap())
        private set
    var theirNames by mutableStateOf<Map<String, Stamped>>(emptyMap())
        private set
    var customAvatars by mutableStateOf<Map<String, Stamped>>(emptyMap())
        private set
    var problem by mutableStateOf<String?>(null)
    var notice by mutableStateOf<String?>(null)
    var viewing: String? = null

    private var cursors = mapOf<String, Long>()
    private val seen = ArrayDeque<String>()
    private val seenSet = HashSet<String>()
    private val deleted = ArrayDeque<String>()
    private val deletedSet = HashSet<String>()
    private var clearedAt = mapOf<String, Long>()
    private var avatarsAt = mapOf<String, Long>()
    private var myNameAt = 0L
    private var myToken = ""
    private var owner = ""
    private var folder: File? = null
    private val ratchet = RatchetCache()

    companion object {
        const val MAX_SEEN = 4_000
        const val MAX_PER_THREAD = 1_000
        const val MAX_AI = 200
        const val PAGES_PER_GATEWAY = 5
        const val REQUEST_RETRY = 120L
        const val REQUEST_GIVE_UP = 7 * 86_400L
        const val RECEIPT_WINDOW = 2 * 86_400L
        const val MAX_AVATAR_BYTES = 96 * 1024
        const val ALERT_WINDOW = 10 * 60L

        fun validAvatar(avatar: String): Boolean =
            avatar.isEmpty() || (avatar.toByteArray().size <= MAX_AVATAR_BYTES && avatar.startsWith("data:image/") && avatar.contains(";base64,"))

        fun avatarURL(image: Bitmap): String? {
            val side = 192f
            val scale = side / maxOf(image.width, image.height, 1)
            val w = maxOf(1, (image.width * scale).toInt())
            val h = maxOf(1, (image.height * scale).toInt())
            val resized = Bitmap.createScaledBitmap(image, w, h, true)
            for (quality in listOf(80, 60, 45, 30, 20)) {
                val out = ByteArrayOutputStream()
                resized.compress(Bitmap.CompressFormat.JPEG, quality, out)
                val jpeg = out.toByteArray()
                if (jpeg.size <= 40_000) return "data:image/jpeg;base64," + Base64.encodeToString(jpeg, Base64.NO_WRAP)
            }
            return null
        }

        fun image(dataURL: String): Bitmap? {
            if (!dataURL.startsWith("data:image/")) return null
            val comma = dataURL.indexOf(',')
            if (comma < 0) return null
            return runCatching {
                val bytes = Base64.decode(dataURL.substring(comma + 1), Base64.DEFAULT)
                BitmapFactory.decodeByteArray(bytes, 0, bytes.size)
            }.getOrNull()
        }
    }

    private val file get() = File(model.networkFolder, "messenger.json")

    private fun now() = System.currentTimeMillis() / 1000

    fun load(address: String) {
        if (owner == address && folder == model.networkFolder) return
        owner = address
        folder = model.networkFolder
        val saved = runCatching { egoJson.decodeFromString(SavedMessenger.serializer(), file.readText()) }.getOrNull()
            ?.takeIf { it.owner == address } ?: SavedMessenger(address)
        threads = saved.threads
        ai = saved.ai
        lastRead = saved.lastRead
        cursors = saved.cursors
        seen.clear()
        seen.addAll(saved.seen)
        seenSet.clear()
        seenSet.addAll(saved.seen)
        phoneContacts = saved.phoneContacts
        avatars = saved.avatars
        myAvatar = saved.myAvatar
        myToken = saved.myToken
        myName = saved.myName
        historyAskedAt = saved.historyAskedAt
        blocks = saved.blocks
        deleted.clear()
        deleted.addAll(saved.deleted)
        deletedSet.clear()
        deletedSet.addAll(saved.deleted)
        clearedAt = saved.clearedAt
        myRenames = saved.myRenames
        theirNames = saved.theirNames
        customAvatars = saved.customAvatars
        avatarsAt = saved.avatarsAt
        myNameAt = saved.myNameAt
    }

    fun forget() {
        file.delete()
        owner = ""
        folder = null
        threads = emptyMap()
        ai = emptyList()
        lastRead = emptyMap()
        cursors = emptyMap()
        seen.clear()
        seenSet.clear()
        phoneContacts = emptyList()
        avatars = emptyMap()
        myAvatar = ""
        myToken = ""
        myName = ""
        historyAskedAt = 0
        blocks = emptyList()
        deleted.clear()
        deletedSet.clear()
        clearedAt = emptyMap()
        myRenames = emptyMap()
        theirNames = emptyMap()
        customAvatars = emptyMap()
        avatarsAt = emptyMap()
        myNameAt = 0
    }

    private fun save() {
        if (owner.isEmpty()) return
        val saved = SavedMessenger(
            owner, threads, ai, lastRead, cursors, seen.toList(), phoneContacts, avatars, myAvatar, myToken, myName, historyAskedAt,
            blocks, deleted.toList(), clearedAt, myRenames, theirNames, customAvatars, avatarsAt, myNameAt,
        )
        val target = file
        runCatching {
            val tmp = File(target.parentFile, target.name + ".tmp")
            tmp.writeSyncedText(egoJson.encodeToString(SavedMessenger.serializer(), saved))
            if (!tmp.renameTo(target)) {
                target.delete()
                tmp.renameTo(target)
            }
        }
        writeAlertNames()
    }

    private var lastAlertNames: Map<String, String>? = null

    private fun writeAlertNames() {
        val names = contacts.filter { !isBlocked(it.address) }.associate { it.address to name(it.address) }
        if (names == lastAlertNames) return
        lastAlertNames = names
        AlertStore.saveNames(model.networkFolder, names)
    }

    val contacts: List<AccountRecord.Contact>
        get() {
            val out = account.contacts.toMutableList()
            val known = out.map { it.address }.toSet()
            out += phoneContacts.filter { it.status == "approved" && !known.contains(it.address) }.map { it.contact }
            return out
        }

    val requests: List<PhoneContact>
        get() {
            val known = account.contacts.map { it.address }.toSet()
            return phoneContacts.filter { it.status == "pending_in" && !known.contains(it.address) && !isBlocked(it.address) }
        }

    val waiting: List<PhoneContact> get() = phoneContacts.filter { it.status == "pending_out" }

    fun contact(address: String): AccountRecord.Contact? = contacts.firstOrNull { it.address == address }

    fun avatar(address: String): String {
        if (address == owner) return myAvatar
        val mine = customAvatars[address]
        if (mine != null && mine.at > (avatarsAt[address] ?: 0)) return mine.value
        return avatars[address] ?: ""
    }

    fun name(address: String): String {
        var best = Stamped("", -1)
        val c = account.contacts.firstOrNull { it.address == address }
        if (c != null) {
            best = Stamped(c.name, c.nameAt)
        } else {
            phoneContacts.firstOrNull { it.address == address }?.let { best = Stamped(it.name, 0) }
        }
        for (candidate in listOfNotNull(theirNames[address], myRenames[address])) {
            if (candidate.at > best.at && candidate.value.isNotEmpty()) best = candidate
        }
        return best.value.ifEmpty { shortAddress(address) }
    }

    val displayedName: String
        get() {
            val desk = account.desktopName
            if (myName.isEmpty() || desk.isEmpty()) return myName.ifEmpty { desk }
            return if (myNameAt >= (account.desktop?.nameAt ?: 0)) myName else desk
        }

    fun isBlocked(address: String): Boolean = blocks.any { it.address == address && it.blocked }

    val blockedAddresses: List<String> get() = blocks.filter { it.blocked }.map { it.address }

    suspend fun setBlocked(address: String, blocked: Boolean) {
        val list = (listOf(AccountRecord.Block(address, blocked, now())) + blocks.filter { it.address != address }).take(1_000)
        blocks = list
        save()
        account.updatePhone { it.copy(blocks = list) }
    }

    private fun forgetForever(id: String) {
        deleted.addLast(id)
        deletedSet.add(id)
        while (deleted.size > MAX_SEEN) deletedSet.remove(deleted.removeFirst())
    }

    fun deleteForMe(message: ThreadMessage, peer: String) {
        threads[peer]?.let { list -> threads = threads + (peer to list.filter { it.id != message.id }) }
        forgetForever(message.id)
        save()
    }

    suspend fun deleteForEveryone(message: ThreadMessage, contact: AccountRecord.Contact) {
        if (message.from != model.walletKey?.address) return
        if (send(Messenger.Body.Delete(message.id), contact)) deleteForMe(message, contact.address)
    }

    fun clear(peer: String) {
        threads = threads + (peer to emptyList())
        clearedAt = clearedAt + (peer to now())
        save()
    }

    suspend fun rename(address: String, name: String) {
        val clean = name.trim().take(32)
        if (clean.isEmpty()) return
        myRenames = myRenames + (address to Stamped(clean, now()))
        save()
        val renames = myRenames.map { AccountRecord.Rename(it.key, it.value.value, it.value.at) }.sortedByDescending { it.at }.take(500)
        account.updatePhone { it.copy(renames = renames) }
    }

    fun setPicture(image: Bitmap, address: String) {
        val url = avatarURL(image)
        if (url == null) {
            problem = "That picture couldn't be used."
            return
        }
        customAvatars = customAvatars + (address to Stamped(url, now()))
        save()
    }

    fun resetPicture(address: String) {
        customAvatars = customAvatars - address
        save()
    }

    private val tokens: Set<String>
        get() {
            val out = mutableSetOf<String>()
            if (myToken.isNotEmpty()) out.add(myToken)
            Messenger.ContactCard.parse(account.desktopCard)?.token?.takeIf { it.isNotEmpty() }?.let { out.add(it) }
            return out
        }

    fun myCard(): String {
        val desk = account.desktopCard
        if (Messenger.ContactCard.parse(desk) != null) return desk
        val key = model.walletKey ?: return ""
        return Messenger.ContactCard(key.address, key.publicKey, displayedName, "", myToken).text
    }

    val cardFromDesktop: Boolean get() = Messenger.ContactCard.parse(account.desktopCard) != null

    fun messages(contact: String): List<ThreadMessage> = threads[contact] ?: emptyList()

    fun last(contact: String): ThreadMessage? = threads[contact]?.lastOrNull()

    fun unread(contact: String): Int {
        val read = lastRead[contact] ?: 0
        return (threads[contact] ?: emptyList()).count { it.from == contact && it.ts > read }
    }

    val totalUnread: Int get() = threads.keys.sumOf { unread(it) } + requests.size

    fun markRead(contact: String) {
        val read = lastRead[contact] ?: 0
        val fresh = (threads[contact] ?: emptyList()).filter { it.from == contact && it.ts > read }
        val newest = fresh.maxOfOrNull { it.ts } ?: return
        lastRead = lastRead + (contact to newest)
        save()
        val key = model.walletKey ?: return
        val peer = contact(contact) ?: return
        val ids = fresh.map { it.id }
        model.launch { runCatching { post(Messenger.Outgoing.receipt(true, key.address, contact, ids), contact, peer.ed25519) } }
    }

    private suspend fun post(fields: JsonObject, address: String, ed25519: String) {
        val key = model.walletKey ?: throw IllegalStateException("Unlock your wallet first.")
        val ed = Messenger.publicKey(ed25519) ?: throw IllegalStateException("This contact's key is unreadable.")
        val mlkem = envelopeKey(address)
        val sealed = withContext(Dispatchers.Default) {
            Messenger.seal(Messenger.Outgoing.data(fields), address, ed, mlkem, Messenger.alert(fields, address))
        }
        model.perform { it.sendMail(sealed, key) }
    }

    private fun envelopeKey(address: String): String? =
        phoneContacts.firstOrNull { it.address == address && it.status == "approved" && it.peerDm2 && MessengerPQ.isKemPublic(it.peerMlkem) }?.peerMlkem

    private suspend fun ensureToken() {
        if (myToken.isNotEmpty()) return
        val saved = account.phoneContent.token
        myToken = saved.ifEmpty { Hex.encode(SecureBytes.random(16)) }
        save()
        if (saved.isEmpty()) {
            val token = myToken
            account.updatePhone { it.copy(token = token) }
        }
    }

    private suspend fun publishContacts() {
        val approved = phoneContacts.filter { it.status == "approved" }.map { it.contact }
        val token = myToken
        account.updatePhone { it.copy(contacts = approved, token = token) }
    }

    private fun updateContact(address: String, change: (PhoneContact) -> PhoneContact) {
        phoneContacts = phoneContacts.map { if (it.address == address) change(it) else it }
    }

    private class Chat(val bundle: Messenger.Bundle, val seq: Long, val sealedId: String)

    suspend fun refresh() {
        val key = model.walletKey ?: return
        if (refreshing) return
        load(key.address)
        refreshing = true
        try {
            refreshLocked()
        } finally {
            refreshing = false
        }
    }

    private suspend fun refreshLocked() {
        val key = model.walletKey ?: return
        account.refresh()
        account.announcePhone()
        ensureToken()
        announceDm2(key.seed)
        val me = key.address
        val savedContacts = account.phoneContent.contacts
        if (phoneContacts.isEmpty() && savedContacts.isNotEmpty()) {
            phoneContacts = savedContacts.map {
                PhoneContact(
                    address = it.address, name = it.name, ed25519 = it.ed25519, sharedKeyHex = it.sharedKeyHex, status = "approved",
                    pq = it.pq, prevKeyHex = it.prevKeyHex, prevUntil = it.prevUntil,
                )
            }
        }
        if (myAvatar.isEmpty() && account.phoneContent.avatar.isNotEmpty()) myAvatar = account.phoneContent.avatar
        account.desktop?.blocks?.let { desk ->
            val list = blocks.toMutableList()
            if (AccountRecord.merge(desk, list, now())) {
                blocks = list
                save()
            }
        }
        mergeSent(account.phoneContent.sent, me)
        askForHistoryOnce()

        val clients = account.places(me)
        val startCursors = cursors
        val results = coroutineScope {
            clients.map { client ->
                async {
                    val name = client.gateway.endpoint
                    var since = startCursors[name] ?: 0L
                    val all = mutableListOf<Messenger.Kept>()
                    var failed = false
                    for (i in 0 until PAGES_PER_GATEWAY) {
                        val page = runCatching { client.mail(key, since) }.getOrNull()
                        if (page == null) {
                            failed = true
                            break
                        }
                        all += page.first
                        since = page.first.maxOfOrNull { it.at } ?: since
                        if (!page.second || page.first.isEmpty()) break
                    }
                    Triple(name, all.toList(), if (failed && all.isEmpty()) null else since)
                }
            }.awaitAll()
        }
        val fetched = mutableListOf<Messenger.Kept>()
        var nextCursors = cursors
        for ((name, mail, cursor) in results) {
            fetched += mail
            if (cursor != null) nextCursors = nextCursors + (name to cursor)
        }
        cursors = nextCursors

        val seed = key.seed
        val fresh = fetched.sortedBy { it.at }.filter { !seenSet.contains(it.id) }.distinctBy { it.id }
        fresh.forEach { remember(it.id) }
        val alertedAlready = model.alerts.seen()
        model.alerts.markSeen(fresh.map { "mail/${it.id}" })
        val inners = withContext(Dispatchers.Default) {
            fresh.mapNotNull { kept -> Messenger.open(kept.sealed, seed)?.let { it to kept.id } }
        }

        var contactsChanged = false
        val chats = mutableListOf<Chat>()
        for ((inner, sealedId) in inners) {
            when (inner.type) {
                "chat_message" -> {
                    val bundle = inner.bundle?.let { Messenger.Bundle.parse(it) }
                    if (bundle != null && (bundle.from == me || bundle.to == me) && !isBlocked(bundle.from)) chats.add(Chat(bundle, inner.seq ?: 0, sealedId))
                }
                "contact_request" -> if (!isBlocked(inner.fromAddr ?: "")) {
                    val before = requests.size
                    contactsChanged = handleRequest(inner, me) || contactsChanged
                    val from = inner.fromAddr
                    if (requests.size > before && from != null && !alertedAlready.contains("mail/$sealedId")) {
                        Notify.post(
                            model.getApplication<android.app.Application>(), "request/$from", "New contact request",
                            "${inner.fromName?.takeIf { it.isNotBlank() } ?: AlertStore.shortAddress(from)} wants to connect with you.", AlertTarget.Chats,
                        )
                    }
                }
                "contact_response" -> contactsChanged = handleResponse(inner, me) || contactsChanged
                "pq_key", "pq_rekey", "pq_rekey_ack" -> {
                    val from = inner.from
                    if (runsSwitch && from != null && !isBlocked(from)) contactsChanged = handleSwitch(inner, me) || contactsChanged
                }
                "profile_update" -> {
                    val from = inner.fromAddr
                    if (from != null && !isBlocked(from)) {
                        val at = now()
                        val avatar = inner.avatar
                        if (avatar != null && validAvatar(avatar) && avatars[from] != avatar) {
                            avatars = avatars + (from to avatar)
                            avatarsAt = avatarsAt + (from to at)
                        }
                        val name = inner.name?.trim()
                        if (!name.isNullOrEmpty() && theirNames[from]?.value != name) theirNames = theirNames + (from to Stamped(name.take(32), at))
                    }
                }
                "delivery_receipt", "read_receipt" -> {
                    val from = inner.from
                    val ids = inner.messageIds
                    if (inner.to == me && from != null && ids != null) mark(ids, from, inner.type == "read_receipt")
                }
                "history" -> mergeHistory(inner, me)
            }
        }

        val book = contacts.associateBy { it.address }.toMutableMap()
        val arrived = mutableMapOf<String, MutableList<String>>()
        val alerting = mutableMapOf<String, MutableList<ThreadMessage>>()
        val now = now()
        for (chat in chats.sortedBy { it.bundle.ts }) {
            val bundle = chat.bundle
            val peer = if (bundle.from == me) bundle.to else bundle.from
            val contact = book[peer] ?: continue
            var plain = withContext(Dispatchers.Default) { Messenger.decrypt(bundle, chat.seq, me, contact.keys(now), ratchet)?.first }
            if (plain == null && bundle.from == peer) {
                val text = openWithPendingRoot(bundle, chat.seq, me, now)
                if (text != null) {
                    plain = text
                    contactsChanged = true
                    contact(peer)?.let { book[peer] = it }
                }
            }
            if (plain == null) continue
            if (apply(bundle, plain, me) && bundle.from != me) {
                if (now - bundle.ts < RECEIPT_WINDOW) arrived.getOrPut(peer) { mutableListOf() }.add(bundle.id)
                if (now - bundle.ts < ALERT_WINDOW && !alertedAlready.contains("mail/${chat.sealedId}") && !(AppModel.inFront && viewing == peer)) {
                    threads[peer]?.lastOrNull { it.id == bundle.id }?.let { alerting.getOrPut(peer) { mutableListOf() }.add(it) }
                }
            }
        }
        for ((peer, messages) in alerting) {
            val newest = messages.lastOrNull() ?: continue
            val body = if (messages.size == 1) newest.preview else "${messages.size} new messages. Latest: ${newest.preview}"
            Notify.post(model.getApplication<android.app.Application>(), "chat/$peer", name(peer), body, AlertTarget.Chat(peer))
        }
        save()
        if (runSwitch(me, seed)) contactsChanged = true
        if (contactsChanged) publishContacts()
        for ((peer, ids) in arrived) {
            val contact = book[peer] ?: continue
            runCatching { post(Messenger.Outgoing.receipt(false, me, peer, ids), peer, contact.ed25519) }
        }
        resendRequests()
    }

    private suspend fun askForHistoryOnce() {
        if (historyAskedAt != 0L || !cardFromDesktop) return
        askForHistory()
    }

    suspend fun askForHistory() {
        val now = now()
        historyAskedAt = now
        save()
        account.updatePhone { it.copy(wantHistory = now) }
    }

    fun hasOpened(sealedId: String) = seenSet.contains(sealedId)

    private fun remember(id: String) {
        seen.addLast(id)
        seenSet.add(id)
        while (seen.size > MAX_SEEN) seenSet.remove(seen.removeFirst())
    }

    private suspend fun handleRequest(inner: Messenger.Inner, me: String): Boolean {
        val from = inner.fromAddr ?: return false
        if (from == me || !from.startsWith("ego")) return false
        val ed = inner.fromEd25519 ?: return false
        if (Messenger.publicKey(ed) == null) return false
        val shared = inner.fromSharedKey ?: return false
        if (Hex.decode(shared)?.size != 32) return false
        if (!tokens.contains(inner.bundleToken ?: "")) return false
        val unverified = when (withContext(Dispatchers.Default) { MessengerPQ.check(inner, me) }) {
            MessengerPQ.ContactCheck.Signed -> false
            MessengerPQ.ContactCheck.Unsigned -> true
            is MessengerPQ.ContactCheck.Bad -> return false
        }
        if (account.contacts.any { it.address == from }) return false
        val existing = phoneContacts.firstOrNull { it.address == from }
        if (existing != null) {
            val key = model.walletKey
            if (existing.status == "approved" && !existing.pq && key != null) {
                runCatching {
                    post(
                        Messenger.Outgoing.contactResponse(key.address, from, displayedName, Hex.encode(key.publicKey), true, existing.sharedKeyHex, key.seed),
                        from, existing.ed25519,
                    )
                }
            }
            return false
        }
        phoneContacts = phoneContacts + PhoneContact(
            address = from, name = inner.fromName ?: "", ed25519 = ed, sharedKeyHex = shared, status = "pending_in",
            addedAt = now(), unverified = unverified,
        )
        notice = "${inner.fromName?.ifEmpty { null } ?: shortAddress(from)} wants to connect with you"
        return false
    }

    private suspend fun handleResponse(inner: Messenger.Inner, me: String): Boolean {
        if (withContext(Dispatchers.Default) { MessengerPQ.check(inner, me) } is MessengerPQ.ContactCheck.Bad) return false
        val shared = inner.sharedKey ?: return false
        val from = inner.fromAddr ?: return false
        val c = phoneContacts.firstOrNull {
            it.sharedKeyHex == shared && it.address == from && !it.pq && (it.status == "pending_out" || it.status == "approved")
        } ?: return false
        if (inner.approved == true) {
            val first = c.status != "approved"
            val name = if (first && !inner.fromName.isNullOrEmpty()) inner.fromName!! else c.name
            val ed = inner.fromEd25519?.takeIf { Messenger.publicKey(it) != null } ?: c.ed25519
            updateContact(from) { it.copy(name = name, ed25519 = ed, status = "approved") }
            if (first) notice = "${name.ifEmpty { shortAddress(from) }} accepted your request"
            return true
        }
        if (c.status == "pending_out") {
            phoneContacts = phoneContacts.filter { it !== c }
            notice = "Your contact request was declined."
        }
        return false
    }

    private val runsSwitch: Boolean get() = account.desktop == null

    private suspend fun announceDm2(seed: ByteArray) {
        if (account.phoneContent.dm2) return
        if (withContext(Dispatchers.Default) { runCatching { MessengerPQ.kemPublic(seed) }.isFailure }) return
        account.updatePhone { it.copy(dm2 = true) }
    }

    private fun switched(c: PhoneContact, root: String, keepCurrent: Boolean, now: Long) = c.copy(
        prevKeyHex = if (keepCurrent) c.sharedKeyHex else c.prevKeyHex,
        sharedKeyHex = root,
        prevUntil = now + MessengerPQ.GRACE_SECONDS,
        pq = true,
        rekeyRoot = "",
        rekeyMsg = "",
        rekeySentAt = 0,
        rekeyStarted = 0,
    )

    private fun openWithPendingRoot(bundle: Messenger.Bundle, seq: Long, me: String, now: Long): String? {
        if (!runsSwitch) return null
        val c = phoneContacts.firstOrNull { it.address == bundle.from && it.status == "approved" && !it.pq && it.rekeyRoot.isNotEmpty() } ?: return null
        val text = Messenger.decrypt(bundle, seq, me, c.rekeyRoot, ratchet) ?: return null
        updateContact(c.address) { switched(it, c.rekeyRoot, true, now) }
        return text
    }

    private suspend fun handleSwitch(inner: Messenger.Inner, me: String): Boolean {
        val seed = model.walletKey?.seed ?: return false
        if (inner.to != me) return false
        val from = inner.from ?: return false
        if (from == me) return false
        val c = phoneContacts.firstOrNull { it.address == from && it.status == "approved" } ?: return false
        val now = now()
        val lower = !MessengerPQ.isUpper(me, from)
        when (inner.type) {
            "pq_key" -> {
                val mlkem = inner.mlkem ?: return false
                if (!MessengerPQ.isKemPublic(mlkem)) return false
                if (!withContext(Dispatchers.Default) { MessengerPQ.verifyKey(inner, c.ed25519) }) return false
                updateContact(from) {
                    var n = it.copy(peerDm2 = inner.dm2 ?: false)
                    if (c.peerMlkem != mlkem) {
                        n = n.copy(peerMlkem = mlkem)
                        if (!c.pq) n = n.copy(rekeyMsg = "", rekeyRoot = "", rekeyStarted = 0)
                    } else if (lower && !c.pq) {
                        n = n.copy(rekeySentAt = 0, rekeyStarted = if (now - c.rekeyStarted > MessengerPQ.REKEY_GIVE_UP) now else n.rekeyStarted)
                    }
                    n
                }
                save()
                return false
            }
            "pq_rekey" -> {
                if (lower) return false
                val base = inner.base ?: return false
                val kemCt = inner.kemCt ?: return false
                val eph = inner.eph ?: return false
                val confirm = inner.confirm ?: return false
                if (!withContext(Dispatchers.Default) { MessengerPQ.verifyRekey(inner, c.ed25519) }) return false
                val mlkem = inner.mlkem
                if (mlkem != null && MessengerPQ.isKemPublic(mlkem)) updateContact(from) { it.copy(peerMlkem = mlkem, peerDm2 = inner.dm2 ?: false) }
                try {
                    val (old, keepCurrent) = when {
                        runCatching { MessengerPQ.base(c.sharedKeyHex) }.getOrNull() == base -> c.sharedKeyHex to true
                        c.prevKeyHex.isNotEmpty() && now <= c.prevUntil && runCatching { MessengerPQ.base(c.prevKeyHex) }.getOrNull() == base -> c.prevKeyHex to false
                        else -> return false
                    }
                    val accepted = withContext(Dispatchers.Default) {
                        runCatching { MessengerPQ.acceptRekey(seed, me, from, old, kemCt, eph, confirm) }.getOrNull()
                    } ?: return false
                    val changed = c.sharedKeyHex != accepted.first
                    if (changed) updateContact(from) { switched(it, accepted.first, keepCurrent, now) }
                    runCatching { post(MessengerPQ.ackMessage(me, from, accepted.second), from, c.ed25519) }
                    return changed
                } finally {
                    save()
                }
            }
            "pq_rekey_ack" -> {
                if (!lower || c.rekeyRoot.isEmpty()) return false
                val confirm = inner.confirm ?: return false
                if (runCatching { MessengerPQ.tag(c.rekeyRoot, "ack") }.getOrNull() != confirm) return false
                updateContact(from) { switched(it, c.rekeyRoot, true, now) }
                save()
                return true
            }
        }
        return false
    }

    private suspend fun runSwitch(me: String, seed: ByteArray): Boolean {
        if (!runsSwitch) return false
        val myKem = withContext(Dispatchers.Default) { runCatching { MessengerPQ.kemPublic(seed) }.getOrNull() } ?: return false
        val dm2 = account.phoneContent.dm2
        val told = if (dm2) 2 else 1
        val now = now()
        val out = mutableListOf<Triple<String, String, JsonObject>>()
        var changed = false
        val updated = withContext(Dispatchers.Default) {
            phoneContacts.map { start ->
                var c = start
                if (c.status != "approved" || c.sharedKeyHex.length != 64 || c.address == me || isBlocked(c.address)) return@map c
                if (c.prevKeyHex.isNotEmpty() && now > c.prevUntil) {
                    c = c.copy(prevKeyHex = "")
                    changed = true
                }
                val upper = MessengerPQ.isUpper(me, c.address)
                val tell = if (c.pq) {
                    c.toldDm2 != told && now - c.pqKeySentAt >= MessengerPQ.TELL_RESEND
                } else if (upper) {
                    if (c.pqKeyFirst == 0L) c = c.copy(pqKeyFirst = now)
                    now - c.pqKeyFirst <= MessengerPQ.KEY_GIVE_UP && now - c.pqKeySentAt >= MessengerPQ.KEY_RESEND
                } else {
                    false
                }
                if (tell) {
                    runCatching { MessengerPQ.keyMessage(seed, me, c.address, myKem, dm2) }.getOrNull()?.let {
                        c = c.copy(pqKeySentAt = now, toldDm2 = told)
                        out.add(Triple(c.address, c.ed25519, it))
                    }
                }
                if (!(c.pq || upper || c.peerMlkem.isEmpty())) {
                    if (c.rekeyMsg.isEmpty() || c.toldDm2 != told) {
                        runCatching { MessengerPQ.rekeyMessage(seed, me, c.address, c.sharedKeyHex, c.ed25519, c.peerMlkem, myKem, dm2) }.getOrNull()?.let { (m, r) ->
                            c = c.copy(
                                rekeyMsg = Messenger.Outgoing.data(m), rekeyRoot = r.root,
                                rekeyStarted = if (c.rekeyStarted == 0L) now else c.rekeyStarted, rekeySentAt = 0, toldDm2 = told,
                            )
                        }
                    }
                    if (c.rekeyMsg.isNotEmpty() && now - c.rekeyStarted <= MessengerPQ.REKEY_GIVE_UP && now - c.rekeySentAt >= MessengerPQ.REKEY_RESEND) {
                        val m = runCatching { egoJson.parseToJsonElement(c.rekeyMsg) as? JsonObject }.getOrNull()
                        if (m != null) {
                            c = c.copy(rekeySentAt = now)
                            out.add(Triple(c.address, c.ed25519, m))
                        }
                    }
                }
                c
            }
        }
        phoneContacts = updated
        save()
        for ((address, ed, fields) in out) runCatching { post(fields, address, ed) }
        return changed
    }

    private fun mark(ids: List<String>, peer: String, read: Boolean) {
        val list = threads[peer] ?: return
        val wanted = ids.toSet()
        var changed = false
        val next = list.map { m ->
            if (wanted.contains(m.id) && m.from != peer) {
                val n = m.copy(delivered = true, read = m.read || read)
                if (n != m) changed = true
                n
            } else {
                m
            }
        }
        if (changed) threads = threads + (peer to next)
    }

    private fun mergeHistory(inner: Messenger.Inner, me: String) {
        for (m in inner.messages ?: emptyList()) {
            val peer = if (m.from == me) m.to else m.from
            val message = ThreadMessage(
                id = m.id, from = m.from, to = m.to, ts = m.ts, type = if (m.type == "reply") "text" else m.type, text = m.content,
                replyTo = m.replyTo, reactions = m.reactions.associate { it.from to it.emoji }, editedAt = m.editedAt,
                delivered = m.delivered, read = m.read,
            )
            insert(message, peer)
            if (m.from != me && (lastRead[peer] ?: 0) < m.ts) lastRead = lastRead + (peer to m.ts)
        }
        for (p in inner.profiles ?: emptyList()) {
            val avatar = p.avatar ?: continue
            if (!validAvatar(avatar)) continue
            if (p.address == me) {
                if (myAvatar.isEmpty()) myAvatar = avatar
            } else {
                avatars = avatars + (p.address to avatar)
            }
        }
    }

    private fun mergeSent(sent: List<AccountRecord.Sent>, me: String) {
        for (s in sent) {
            if ((threads[s.to] ?: emptyList()).any { it.id == s.id }) continue
            insert(ThreadMessage(s.id, me, s.to, s.ts, s.messageType, s.content), s.to)
        }
    }

    private fun insert(message: ThreadMessage, peer: String): Boolean {
        if (deletedSet.contains(message.id) || message.ts <= (clearedAt[peer] ?: 0)) return false
        val list = (threads[peer] ?: emptyList()).toMutableList()
        if (list.any { it.id == message.id }) return false
        val at = list.indexOfLast { it.ts <= message.ts } + 1
        list.add(at, message)
        while (list.size > MAX_PER_THREAD) list.removeAt(0)
        threads = threads + (peer to list)
        return true
    }

    private fun replace(peer: String, id: String, change: (ThreadMessage) -> ThreadMessage?) {
        val list = threads[peer] ?: return
        threads = threads + (peer to list.mapNotNull { if (it.id == id) change(it) else it })
    }

    private fun apply(bundle: Messenger.Bundle, content: String, me: String): Boolean {
        val peer = if (bundle.from == me) bundle.to else bundle.from
        fun message(type: String, text: String, replyTo: String? = null) = ThreadMessage(bundle.id, bundle.from, bundle.to, bundle.ts, type, text, replyTo)
        return when (val body = Messenger.body(bundle.type, content)) {
            is Messenger.Body.React -> {
                if (threads[peer]?.any { it.id == body.target } != true) return false
                replace(peer, body.target) { m -> m.copy(reactions = if (body.remove) m.reactions - bundle.from else m.reactions + (bundle.from to body.code)) }
                false
            }
            is Messenger.Body.Edit -> {
                val target = threads[peer]?.firstOrNull { it.id == body.target } ?: return false
                if (target.from != bundle.from || bundle.ts - target.ts > Messenger.EDIT_WINDOW + 300) return false
                replace(peer, body.target) { it.copy(text = body.text, editedAt = bundle.ts) }
                false
            }
            is Messenger.Body.Delete -> {
                val target = threads[peer]?.firstOrNull { it.id == body.target }
                if (target != null && target.from == bundle.from) replace(peer, body.target) { null }
                forgetForever(body.target)
                false
            }
            is Messenger.Body.Text -> insert(message("text", body.text), peer)
            is Messenger.Body.Reply -> insert(message("text", body.text, body.to), peer)
            is Messenger.Body.File -> insert(message("file_bundle", body.link), peer)
            is Messenger.Body.Other -> insert(message(body.type, body.content), peer)
        }
    }

    suspend fun send(body: Messenger.Body, contact: AccountRecord.Contact): Boolean {
        val key = model.walletKey
        if (key == null) {
            problem = "Unlock your wallet first."
            return false
        }
        val shownEarly = body is Messenger.Body.Text || body is Messenger.Body.Reply || body is Messenger.Body.File
        val isEdit = body is Messenger.Body.Edit
        if (isEdit) sending = true
        var early: String? = null
        try {
            val (type, content) = Messenger.encode(body)
            val ts = now()
            val message = AccountRecord.chatMessage(key.address, contact.address, ts, type, content, contact.sharedKeyHex)
            val delivery = AccountRecord.delivery(message.bundle, contact, ts, key)
            val bundle = Messenger.Bundle.parse(message.bundle)
            if (shownEarly && bundle != null) {
                early = message.id
                outgoing = outgoing + message.id
                apply(bundle, content, key.address)
            }
            try {
                model.perform { it.deliver(delivery) }
            } finally {
                outgoing = outgoing - message.id
            }
            if (!shownEarly && bundle != null) apply(bundle, content, key.address)
            problem = null
            save()
            val sent = when (body) {
                is Messenger.Body.Text -> AccountRecord.Sent(message.id, contact.address, body.text, "text", ts)
                is Messenger.Body.Reply -> AccountRecord.Sent(message.id, contact.address, body.text, "text", ts)
                is Messenger.Body.File -> AccountRecord.Sent(message.id, contact.address, body.link, "file_bundle", ts)
                else -> null
            }
            if (sent != null) {
                model.launch { account.recordSent(sent) }
                val preview = ChatAlerts.seal(if (sent.messageType == "text") sent.content else "📎 Photo or file", contact.sharedKeyHex) ?: ""
                val to = contact.address
                model.launch { PushRelay.notify(key, to, message.id, preview = preview) }
            }
            return true
        } catch (e: Exception) {
            early?.let { id -> threads[contact.address]?.let { list -> threads = threads + (contact.address to list.filter { it.id != id }) } }
            problem = friendly(e)
            return false
        } finally {
            if (isEdit) sending = false
        }
    }

    suspend fun toggle(code: String, message: ThreadMessage, contact: AccountRecord.Contact) {
        val mine = message.reactions[model.walletKey?.address ?: ""]
        send(Messenger.Body.React(message.id, code, mine == code), contact)
    }

    suspend fun addContact(text: String): String? {
        val key = model.walletKey ?: return "Unlock your wallet first."
        load(key.address)
        val card = Messenger.ContactCard.parse(text) ?: return "That isn't an Ego contact card. A card starts with egocontact1:"
        if (card.address == key.address) return "That's your own contact card."
        if (contacts.any { it.address == card.address }) return "They're already in your contacts."
        if (waiting.any { it.address == card.address }) return "A request to them is already waiting for an answer."
        phoneContacts.firstOrNull { it.address == card.address && it.status == "pending_in" }?.let {
            approve(it)
            return null
        }
        ensureToken()
        val now = now()
        val entry = PhoneContact(
            address = card.address, name = card.name, ed25519 = Hex.encode(card.ed25519), sharedKeyHex = Hex.encode(SecureBytes.random(32)),
            status = "pending_out", token = card.token, addedAt = now, lastRequestAt = now,
        )
        phoneContacts = phoneContacts + entry
        save()
        return try {
            sendRequest(entry)
            null
        } catch (e: Exception) {
            friendly(e)
        }
    }

    private suspend fun sendRequest(entry: PhoneContact) {
        val key = model.walletKey ?: throw IllegalStateException("Unlock your wallet first.")
        val fields = withContext(Dispatchers.Default) {
            Messenger.Outgoing.contactRequest(key.address, entry.address, displayedName, Hex.encode(key.publicKey), entry.sharedKeyHex, entry.token, key.seed)
        }
        post(fields, entry.address, entry.ed25519)
        val to = entry.address
        model.launch { PushRelay.notify(key, to, "request-${now()}", "request") }
    }

    private suspend fun resendRequests() {
        val now = now()
        val due = phoneContacts.filter { it.status == "pending_out" && now - it.addedAt < REQUEST_GIVE_UP && now - it.lastRequestAt >= REQUEST_RETRY }
        for (c in due) {
            updateContact(c.address) { it.copy(lastRequestAt = now) }
            runCatching { sendRequest(c) }
        }
        save()
    }

    fun cancelRequest(entry: PhoneContact) {
        phoneContacts = phoneContacts.filter { !(it.address == entry.address && it.status == "pending_out") }
        save()
    }

    suspend fun approve(request: PhoneContact) {
        val key = model.walletKey ?: return
        if (phoneContacts.none { it.address == request.address && it.status == "pending_in" }) return
        updateContact(request.address) { if (it.status == "pending_in") it.copy(status = "approved") else it }
        save()
        try {
            val fields = withContext(Dispatchers.Default) {
                Messenger.Outgoing.contactResponse(key.address, request.address, displayedName, Hex.encode(key.publicKey), true, request.sharedKeyHex, key.seed)
            }
            post(fields, request.address, request.ed25519)
            if (myAvatar.isNotEmpty()) runCatching { post(Messenger.Outgoing.profile(key.address, myAvatar), request.address, request.ed25519) }
            problem = null
        } catch (e: Exception) {
            problem = friendly(e)
        }
        publishContacts()
    }

    suspend fun decline(request: PhoneContact) {
        val key = model.walletKey ?: return
        phoneContacts = phoneContacts.filter { !(it.address == request.address && it.status == "pending_in") }
        save()
        runCatching {
            val fields = withContext(Dispatchers.Default) {
                Messenger.Outgoing.contactResponse(key.address, request.address, displayedName, Hex.encode(key.publicKey), false, request.sharedKeyHex, key.seed)
            }
            post(fields, request.address, request.ed25519)
        }
    }

    fun setName(name: String) {
        val clean = name.trim().take(32)
        if (clean.isEmpty() || clean == displayedName) return
        val now = now()
        myName = clean
        myNameAt = now
        save()
        model.launch {
            account.updatePhone { it.copy(name = clean, nameAt = now) }
            val key = model.walletKey ?: return@launch
            for (contact in contacts) runCatching { post(Messenger.Outgoing.profile(key.address, myAvatar, clean), contact.address, contact.ed25519) }
        }
    }

    suspend fun setAvatar(image: Bitmap) {
        val key = model.walletKey
        val url = withContext(Dispatchers.Default) { avatarURL(image) }
        if (key == null || url == null) {
            problem = "That picture couldn't be used."
            return
        }
        myAvatar = url
        save()
        val now = now()
        account.updatePhone { it.copy(avatar = url, avatarAt = now) }
        for (contact in contacts) runCatching { post(Messenger.Outgoing.profile(key.address, url, displayedName), contact.address, contact.ed25519) }
    }

    suspend fun ask(question: String) {
        val clean = question.trim()
        if (clean.isEmpty() || thinking) return
        model.walletKey?.let { load(it.address) }
        val history = ai.takeLast(10).map { Messenger.AITurn(if (it.fromMe) "user" else "assistant", it.text) }
        val lastQuestion = ai.lastOrNull { it.fromMe }?.text
        ai = ai + AIMessage(UUID.randomUUID().toString(), true, clean, now())
        thinking = true
        try {
            val local = withContext(Dispatchers.Default) { EgoAI.answer(clean, lastQuestion) }
            if (local != null) {
                delay(400)
                ai = ai + AIMessage(UUID.randomUUID().toString(), false, local, now())
                problem = null
            } else {
                try {
                    val answer = model.perform { it.askEgoAI(clean, history) }
                    ai = ai + AIMessage(UUID.randomUUID().toString(), false, answer, now())
                    problem = null
                } catch (e: Exception) {
                    problem = friendly(e)
                }
            }
        } finally {
            thinking = false
        }
        if (ai.size > MAX_AI) ai = ai.takeLast(MAX_AI)
        save()
    }

    fun clearAI() {
        ai = emptyList()
        save()
    }

    private fun friendly(e: Exception): String = e.message?.takeIf { it.isNotBlank() } ?: "Something went wrong. Try again."
}
