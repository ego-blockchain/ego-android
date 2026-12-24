package com.egoblockchain.wallet

import com.egoblockchain.egokit.writeSyncedText
import com.egoblockchain.egokit.AccountRecord
import com.egoblockchain.egokit.EgoKey
import com.egoblockchain.egokit.GatewayClient
import com.egoblockchain.egokit.HistoryItem
import com.egoblockchain.egokit.accountRecord
import com.egoblockchain.egokit.deliver
import com.egoblockchain.egokit.egoJson
import com.egoblockchain.egokit.putAccountRecord
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import java.io.File

class AccountStore(private val model: AppModel) {
    data class View(
        val desktop: AccountRecord.Content? = null,
        val desktopVersion: Long = 0,
        val loading: Boolean = false,
        val problem: String? = null,
        val sent: List<AccountRecord.Sent> = emptyList(),
    )

    private val _view = MutableStateFlow(View())
    val view: StateFlow<View> = _view
    private val lock = Mutex()
    private var phone = AccountRecord.Content(v = 1)
    private var phoneVersion = 0L
    private var phoneDirty = false
    private var owner = ""
    private var folder: File? = null

    private val desktopFile get() = File(model.networkFolder, "account-desktop.json")
    private val phoneFile get() = File(model.networkFolder, "account-phone.json")

    val desktop: AccountRecord.Content? get() = _view.value.desktop
    val contacts: List<AccountRecord.Contact> get() = desktop?.contacts ?: emptyList()
    val files: List<AccountRecord.File> get() = desktop?.files ?: emptyList()
    val payments: List<HistoryItem> get() = desktop?.payments ?: emptyList()
    val phoneContent: AccountRecord.Content get() = phone
    val desktopCard: String get() = desktop?.bundle ?: ""
    val desktopName: String get() = desktop?.name ?: ""

    fun load(key: EgoKey) {
        owner = key.address
        folder = model.networkFolder
        phone = AccountRecord.Content(v = 1)
        phoneVersion = 0
        var desktop: AccountRecord.Content? = null
        var desktopVersion = 0L
        read(desktopFile)?.takeIf { it.owner == key.address }?.let { saved ->
            runCatching { AccountRecord.open(saved, key) }.getOrNull()?.let {
                desktop = it
                desktopVersion = saved.ver
            }
        }
        read(phoneFile)?.takeIf { it.owner == key.address }?.let { saved ->
            runCatching { AccountRecord.open(saved, key) }.getOrNull()?.let {
                phone = it
                phoneVersion = saved.ver
            }
        }
        _view.value = View(desktop = desktop, desktopVersion = desktopVersion, sent = phone.sent)
    }

    fun forget() {
        desktopFile.delete()
        phoneFile.delete()
        phone = AccountRecord.Content(v = 1)
        phoneVersion = 0
        owner = ""
        folder = null
        _view.value = View()
    }

    private fun ensure(key: EgoKey) {
        if (owner != key.address || folder != model.networkFolder) load(key)
    }

    private fun read(file: File): AccountRecord.Envelope? = runCatching {
        egoJson.decodeFromString(AccountRecord.Envelope.serializer(), file.readText())
    }.getOrNull()

    private fun write(envelope: AccountRecord.Envelope, file: File) {
        runCatching {
            val tmp = File(file.parentFile, file.name + ".tmp")
            tmp.writeSyncedText(egoJson.encodeToString(AccountRecord.Envelope.serializer(), envelope))
            if (!tmp.renameTo(file)) {
                file.delete()
                tmp.renameTo(file)
            }
        }
    }

    suspend fun places(owner: String): List<GatewayClient> {
        val clients = model.gatewayCandidates().toMutableList()
        val known = model.knownGateways()
        val chosen = AccountRecord.places(owner, known.map { it.announcement.node })
        for (entry in known) {
            if (!chosen.contains(entry.announcement.node)) continue
            val gateway = entry.announcement.gateway
            if (clients.any { it.gateway.endpoint == gateway.endpoint }) continue
            clients.add(GatewayClient(gateway, 10))
        }
        return clients
    }

    suspend fun refresh() {
        val key = model.walletKey ?: return
        if (_view.value.loading) return
        lock.withLock {
            ensure(key)
            _view.value = _view.value.copy(loading = true)
            try {
                refreshLocked(key)
            } finally {
                _view.value = _view.value.copy(loading = false)
            }
        }
    }

    private suspend fun refreshLocked(key: EgoKey) {
        val address = key.address
        val clients = places(address)
        val answers = coroutineScope {
            clients.map { client ->
                async {
                    val d = runCatching { client.accountRecord(address, AccountRecord.DESKTOP) }.getOrNull()
                    val p = runCatching { client.accountRecord(address, AccountRecord.PHONE) }.getOrNull()
                    d to p
                }
            }.awaitAll()
        }
        if (model.walletKey?.address != address) return
        val desktops = answers.mapNotNull { it.first }
        val phones = answers.mapNotNull { it.second }
        var view = _view.value
        val newestDesktop = AccountRecord.newest(desktops, address, AccountRecord.DESKTOP)
        if (newestDesktop != null && newestDesktop.ver > view.desktopVersion) {
            val opened = withContext(Dispatchers.Default) { runCatching { AccountRecord.open(newestDesktop, key) } }
            view = if (opened.isSuccess) {
                write(newestDesktop, desktopFile)
                view.copy(desktop = opened.getOrThrow(), desktopVersion = newestDesktop.ver, problem = null)
            } else {
                view.copy(problem = "Your Ego Desktop's record couldn't be opened with this wallet.")
            }
        }
        val newestPhone = AccountRecord.newest(phones, address, AccountRecord.PHONE)
        if (newestPhone != null && newestPhone.ver > phoneVersion) {
            val content = withContext(Dispatchers.Default) { runCatching { AccountRecord.open(newestPhone, key) }.getOrNull() }
            if (content != null) {
                val known = phone.sent.map { it.id }.toSet()
                val sent = (phone.sent + content.sent.filter { !known.contains(it.id) }).sortedByDescending { it.ts }.take(AccountRecord.MAX_SENT)
                val knownContacts = phone.contacts.map { it.address }.toSet()
                val contacts = phone.contacts + content.contacts.filter { !knownContacts.contains(it.address) }
                val avatarNewer = content.avatarAt > phone.avatarAt
                phone = phone.copy(
                    sent = sent,
                    contacts = contacts,
                    token = phone.token.ifEmpty { content.token },
                    avatar = if (avatarNewer) content.avatar else phone.avatar,
                    avatarAt = if (avatarNewer) content.avatarAt else phone.avatarAt,
                    wantHistory = maxOf(phone.wantHistory, content.wantHistory),
                )
                phoneVersion = newestPhone.ver
                phoneDirty = phoneDirty || sent.size != content.sent.size || contacts.size != content.contacts.size
            }
        }
        if (view.desktop == null && desktops.isEmpty() && clients.isEmpty()) {
            view = view.copy(problem = "No Ego Desktop can be reached right now.")
        }
        _view.value = view.copy(sent = phone.sent)
        if (phoneDirty) publishPhone(key)
    }

    private suspend fun publishPhone(key: EgoKey) {
        val ver = maxOf(System.currentTimeMillis(), phoneVersion + 1)
        val content = phone
        val envelope = withContext(Dispatchers.Default) { runCatching { AccountRecord.seal(content, key, AccountRecord.PHONE, ver) }.getOrNull() } ?: return
        phoneVersion = ver
        write(envelope, phoneFile)
        val clients = places(key.address)
        val stored = coroutineScope {
            clients.map { client -> async { runCatching { client.putAccountRecord(envelope) }.isSuccess } }.awaitAll()
        }.count { it }
        phoneDirty = stored == 0
        _view.value = _view.value.copy(sent = phone.sent)
    }

    suspend fun send(file: AccountRecord.File, contact: AccountRecord.Contact) {
        val key = model.walletKey ?: throw IllegalStateException("Unlock your wallet first.")
        val ts = System.currentTimeMillis() / 1000
        val link = file.shareLink(key.address)
        val message = AccountRecord.chatMessage(key.address, contact.address, ts, "file_bundle", link, contact.sharedKeyHex)
        val delivery = AccountRecord.delivery(message.bundle, contact, ts, key)
        model.perform { it.deliver(delivery) }
        recordSent(AccountRecord.Sent(message.id, contact.address, link, "file_bundle", ts))
    }

    suspend fun recordSent(sent: AccountRecord.Sent) {
        val key = model.walletKey ?: return
        lock.withLock {
            ensure(key)
            phone = phone.copy(sent = (listOf(sent) + phone.sent).take(AccountRecord.MAX_SENT))
            phoneDirty = true
            publishPhone(key)
        }
    }

    suspend fun updatePhone(change: (AccountRecord.Content) -> AccountRecord.Content) {
        val key = model.walletKey ?: return
        lock.withLock {
            ensure(key)
            phone = change(phone)
            phoneDirty = true
            publishPhone(key)
        }
    }

    suspend fun announcePhone() {
        val key = model.walletKey ?: return
        lock.withLock {
            ensure(key)
            if (phoneVersion != 0L) return
            phoneDirty = true
            publishPhone(key)
        }
    }

    fun sent(to: String): List<AccountRecord.Sent> = phone.sent.filter { it.to == to }
}
