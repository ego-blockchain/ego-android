package com.egoblockchain.wallet

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.media.MediaMetadataRetriever
import android.os.Build
import android.util.Base64
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import com.egoblockchain.egokit.writeSynced
import com.egoblockchain.egokit.EGUSD
import com.egoblockchain.egokit.EgoKey
import com.egoblockchain.egokit.EgoShareLink
import com.egoblockchain.egokit.EgoStorage
import com.egoblockchain.egokit.EncryptedFile
import com.egoblockchain.egokit.FileCrypto
import com.egoblockchain.egokit.FileLibrary
import com.egoblockchain.egokit.GatewayClient
import com.egoblockchain.egokit.GatewayError
import com.egoblockchain.egokit.LibraryFile
import com.egoblockchain.egokit.StorageBlock
import com.egoblockchain.egokit.StorageCapacity
import com.egoblockchain.egokit.StorageError
import com.egoblockchain.egokit.StorageManifest
import com.egoblockchain.egokit.StorageRecord
import com.egoblockchain.egokit.deleteFile
import com.egoblockchain.egokit.getBlock
import com.egoblockchain.egokit.getManifest
import com.egoblockchain.egokit.putBlock
import com.egoblockchain.egokit.putManifest
import com.egoblockchain.egokit.storageCommitment
import com.egoblockchain.egokit.storagePlanList
import com.egoblockchain.egokit.storageRecorded
import com.egoblockchain.egokit.storedFiles
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import java.io.ByteArrayOutputStream
import java.io.File
import java.text.DateFormat
import java.util.Date
import java.util.UUID

class StorageStore(private val model: AppModel) {
    var files by mutableStateOf<List<LibraryFile>>(emptyList())
        private set
    var subscription by mutableStateOf<EgoStorage.Subscription?>(null)
        private set
    var subscriptionChecked by mutableStateOf(false)
        private set
    var capacity by mutableStateOf<StorageCapacity?>(null)
        private set
    var openPlans by mutableStateOf(EgoStorage.openPlans(null as EgoStorage.Listing?))
        private set
    var priceMicroUsd by mutableStateOf<Long?>(null)
        private set
    var problem by mutableStateOf<String?>(null)
    var working by mutableStateOf<String?>(null)
        private set
    var planChosen by mutableStateOf(false)
        private set
    var uploadNote by mutableStateOf<String?>(null)
        private set
    var downloads by mutableStateOf<Map<String, Float>>(emptyMap())
        private set
    var onDevice by mutableStateOf<Set<String>>(emptySet())
        private set
    var kept by mutableStateOf<Set<String>>(emptySet())
        private set
    var optimize by mutableStateOf(true)
        private set
    var autoRenew by mutableStateOf(true)
        private set
    var renewNote by mutableStateOf<String?>(null)
        private set

    private var uploading = false
    private var recording = false
    private var library: FileLibrary? = null
    private var owner = ""
    private var folder: File? = null
    private val app = model.getApplication<android.app.Application>()
    private val prefs = app.getSharedPreferences("ego.storage", Context.MODE_PRIVATE)
    private val openingShared = mutableMapOf<String, CompletableDeferred<File>>()

    private val support: File get() = model.networkFolder
    private val blocksDir: File get() = File(support, "StorageBlocks").also { it.mkdirs() }
    private val openedDir: File get() = File(app.cacheDir, "Opened")
    private val sharedDir: File get() = File(app.cacheDir, "SharedFiles")

    companion object {
        const val KEEP_OPENED_SECONDS = 3 * 86_400L
        const val RECORD_RETRY_SECONDS = 3600L
        const val MAX_SHARE_BYTES = 25_000_000
        const val LOCKED = "Unlock your wallet first."
        const val FULL = "That's more than your plan's space. Choose a bigger plan or delete some files."
        const val TOO_BIG = "That's too big to share here. The limit is 25 MB."
        const val NOT_FOUND = "The network couldn't find that file. It may have been deleted."
    }

    class StoreError(message: String) : Exception(message)

    private fun now() = System.currentTimeMillis() / 1000

    fun attach() {
        val key = model.walletKey ?: return
        if (key.address == owner && library != null && folder == model.networkFolder) return
        owner = key.address
        folder = model.networkFolder
        val lib = FileLibrary(File(support, "storage-library-${key.address}.sealed"), key.seed)
        library = lib
        files = lib.files
        planChosen = prefs.getBoolean(planChosenKey, false) || files.isNotEmpty()
        kept = prefs.getStringSet(keptKey, emptySet())?.toSet() ?: emptySet()
        optimize = prefs.getBoolean(optimizeKey, true)
        autoRenew = prefs.getBoolean(autoRenewKey, true)
        subscription = null
        subscriptionChecked = false
        scanDevice()
    }

    fun forget() {
        library = null
        owner = ""
        folder = null
        files = emptyList()
        subscription = null
        subscriptionChecked = false
        onDevice = emptySet()
        kept = emptySet()
    }

    private val planChosenKey get() = "planChosen.$owner"
    private val keptKey get() = "kept.$owner"
    private val optimizeKey get() = "optimize.$owner"
    private val openedAtKey get() = "openedAt.$owner"
    private val autoRenewKey get() = "autoRenew.$owner"
    private val renewedForKey get() = "renewedFor.$owner"
    private val pendingDeletesKey get() = "pendingDeletes.$owner"
    private val onChainKey get() = "onChain.$owner"
    private val recordTriedKey get() = "onChainTried.$owner"
    private val offChainKey get() = "offChain.$owner"

    private fun stamps(key: String): Map<String, Long> =
        prefs.getStringSet(key, emptySet())!!.mapNotNull { e ->
            val i = e.lastIndexOf('=')
            if (i <= 0) null else e.substring(0, i) to (e.substring(i + 1).toLongOrNull() ?: return@mapNotNull null)
        }.toMap()

    private fun saveStamps(key: String, map: Map<String, Long>) {
        prefs.edit().putStringSet(key, map.map { "${it.key}=${it.value}" }.toSet()).apply()
    }

    private fun list(key: String): List<String> = prefs.getString(key, null)?.split("\n")?.filter { it.isNotEmpty() } ?: emptyList()

    private fun saveList(key: String, items: List<String>) {
        prefs.edit().putString(key, items.joinToString("\n")).apply()
    }

    private var openedAt: Map<String, Long>
        get() = stamps(openedAtKey)
        set(v) = saveStamps(openedAtKey, v)

    private var pendingDeletes: List<String>
        get() = list(pendingDeletesKey)
        set(v) = saveList(pendingDeletesKey, v)

    private var onChain: Set<String>
        get() = list(onChainKey).toSet()
        set(v) = saveList(onChainKey, v.toList())

    private var recordTried: Map<String, Long>
        get() = stamps(recordTriedKey)
        set(v) = saveStamps(recordTriedKey, v)

    private var offChainPending: List<String>
        get() = list(offChainKey)
        set(v) = saveList(offChainKey, v)

    private fun blockFile(cid: String) = File(blocksDir, cid)

    private fun scanDevice() {
        val dir = blocksDir
        onDevice = files.filter { f -> f.manifest.blocks.all { File(dir, it.blockCid).exists() } }.map { it.cid }.toSet()
    }

    val onDeviceBytes: Long get() = files.filter { onDevice.contains(it.cid) }.sumOf { it.size }

    fun chooseFree() {
        prefs.edit().putBoolean(planChosenKey, true).apply()
        planChosen = true
    }

    fun changeOptimize(on: Boolean) {
        optimize = on
        prefs.edit().putBoolean(optimizeKey, on).apply()
        if (on) model.launch { freeUpSpace() }
    }

    suspend fun refresh() = coroutineScope {
        attach()
        if (library == null) return@coroutineScope
        val cap = async { runCatching { model.perform { it.storageCapacity() } }.getOrNull() }
        val price = async { runCatching { model.egocPriceMicroUsd() }.getOrNull() }
        val history = async { runCatching { model.longHistory() }.getOrNull() }
        val listed = async { runCatching { model.perform { it.storagePlanList() } }.getOrNull() }
        val c = cap.await()
        val p = price.await()
        val h = history.await()
        val l = listed.await()
        if (c != null) capacity = c
        if (l != null) openPlans = EgoStorage.openPlans(l)
        if (p != null) priceMicroUsd = p
        if (h != null) {
            subscription = EgoStorage.subscription(h, owner, p ?: priceMicroUsd)
            subscriptionChecked = true
            if (subscription != null && !planChosen) chooseFree()
            renewIfDue()
        }
        problem = if (c == null && h == null) "Couldn't reach the Ego network. Your files on this phone still open." else null
        if (c != null) {
            retryDeletes()
            uploadWaiting()
            recordOnChain()
            freeUpSpace()
        }
    }

    suspend fun uploadWaiting() {
        val key = model.walletKey ?: return
        if (uploading) return
        val waiting = files.filter { it.state == LibraryFile.State.WAITING }.reversed()
        if (waiting.isEmpty()) return
        uploading = true
        try {
            for (file in waiting) {
                working = "Uploading ${file.name}…"
                try {
                    send(file, key)
                    uploadNote = null
                } catch (e: GatewayError.Rpc) {
                    if (e.code == AppModel.NOT_HERE) {
                        uploadNote = "Uploads start once a gateway runs the latest Ego Desktop. Your files stay encrypted on this phone until then."
                    } else {
                        problem = model.message(e)
                    }
                    return
                } catch (e: Exception) {
                    if (!AppModel.isUnreachable(e)) problem = model.message(e)
                    return
                }
            }
        } finally {
            uploading = false
            if (working?.startsWith("Uploading") == true) working = null
        }
    }

    private suspend fun send(file: LibraryFile, key: EgoKey) {
        val dir = blocksDir
        val count = file.manifest.blocks.size
        model.perform { client ->
            file.manifest.blocks.forEachIndexed { i, entry ->
                val sealed = withContext(Dispatchers.IO) { File(dir, entry.blockCid).readBytes() }
                client.putBlock(entry.blockCid, sealed, key)
                if (count > 4) {
                    withContext(Dispatchers.Main) { working = "Uploading ${file.name}… ${((i + 1) * 100) / count}%" }
                }
            }
            val missing = client.putManifest(file.manifest, key)
            if (missing.isNotEmpty()) throw GatewayError.Rpc(-32011, "The gateway lost part of this file. It'll be sent again.")
        }
        val entry = files.firstOrNull { it.cid == file.cid } ?: return
        withContext(Dispatchers.IO) { runCatching { library?.update(entry.copy(state = LibraryFile.State.STORED)) } }
        files = library?.files ?: emptyList()
    }

    private suspend fun retryDeletes() {
        val key = model.walletKey ?: return
        for (cid in pendingDeletes) {
            if (runCatching { model.perform { it.deleteFile(cid, key) } }.isSuccess) {
                pendingDeletes = pendingDeletes.filter { it != cid }
            }
        }
    }

    private suspend fun fetchBlock(cid: String): ByteArray {
        val local = blockFile(cid)
        withContext(Dispatchers.IO) { if (local.exists()) local.readBytes() else null }?.let { return it }
        for (attempt in 0 until 8) {
            val data = model.perform { it.getBlock(cid) }
            if (data != null) {
                if (StorageBlock.cid(data) != cid) throw StorageError.corrupt
                withContext(Dispatchers.IO) { writeAtomic(local, data) }
                return data
            }
            delay(if (attempt < 3) 1000 else 3000)
        }
        throw StorageError.missingBlock
    }

    private fun writeAtomic(file: File, data: ByteArray) {
        file.parentFile?.mkdirs()
        val tmp = File(file.parentFile, file.name + "." + UUID.randomUUID() + ".tmp")
        tmp.writeSynced(data)
        if (!tmp.renameTo(file)) {
            file.delete()
            tmp.renameTo(file)
        }
    }

    suspend fun download(file: LibraryFile) {
        val dir = blocksDir
        val missing = file.manifest.blocks.map { it.blockCid }.filter { !File(dir, it).exists() }
        if (missing.isEmpty()) {
            onDevice = onDevice + file.cid
            return
        }
        val total = file.manifest.blocks.size.toFloat()
        var have = total - missing.size
        downloads = downloads + (file.cid to have / total)
        try {
            for (cid in missing) {
                fetchBlock(cid)
                have += 1
                downloads = downloads + (file.cid to have / total)
            }
            onDevice = onDevice + file.cid
        } finally {
            downloads = downloads - file.cid
        }
    }

    fun removeDownload(file: LibraryFile) {
        if (file.state != LibraryFile.State.STORED) return
        for (entry in file.manifest.blocks) blockFile(entry.blockCid).delete()
        File(openedDir, file.cid).deleteRecursively()
        onDevice = onDevice - file.cid
        setKept(file, false, fetch = false)
    }

    fun setKept(file: LibraryFile, keep: Boolean, fetch: Boolean = true) {
        kept = if (keep) kept + file.cid else kept - file.cid
        prefs.edit().putStringSet(keptKey, kept).apply()
        if (keep && fetch && !onDevice.contains(file.cid)) {
            model.launch {
                try {
                    download(file)
                } catch (e: Exception) {
                    problem = model.message(e)
                }
            }
        }
    }

    suspend fun freeUpSpace() {
        if (!optimize) return
        val now = now()
        val opened = openedAt
        val candidates = files.filter {
            it.state == LibraryFile.State.STORED && onDevice.contains(it.cid) && !kept.contains(it.cid) &&
                now - (opened[it.cid] ?: 0L) > KEEP_OPENED_SECONDS && downloads[it.cid] == null
        }
        if (candidates.isEmpty()) return
        val who = owner
        val held = runCatching { model.perform { it.storedFiles(who) } }.getOrNull() ?: return
        for (file in candidates) if (held.contains(file.cid)) removeDownload(file)
    }

    val quota: Long get() = EgoStorage.quotaBytes(subscription, now())
    val used: Long get() = files.sumOf { it.size }

    val currentPlan: EgoStorage.Plan
        get() {
            val s = subscription ?: return EgoStorage.plans[0]
            val now = now()
            return if (s.confirmed && (s.active(now) || s.inGrace(now))) s.plan else EgoStorage.plans[0]
        }

    fun networkHasRoom(plan: EgoStorage.Plan): Boolean = plan.isFree || (capacity?.let { it.freeBytes >= plan.bytes } ?: false)

    suspend fun subscribe(plan: EgoStorage.Plan, billing: EgoStorage.Billing): String {
        val hash = model.payStoragePlan(plan, billing)
        changeAutoRenew(true)
        chooseFree()
        refresh()
        return hash
    }

    fun changeAutoRenew(on: Boolean) {
        autoRenew = on
        prefs.edit().putBoolean(autoRenewKey, on).apply()
        if (!on) renewNote = null
        if (on) model.launch { renewIfDue() }
    }

    suspend fun renewIfDue() {
        val s = subscription ?: return
        if (!autoRenew || !s.confirmed || s.plan.isFree) return
        val renewal = EgoStorage.current(s.plan, openPlans)
        val cost = renewal.credits(s.billing)
        val have = model.spendableCredits ?: 0L
        val now = now()
        if (s.active(now)) {
            val known = model.spendableCredits
            renewNote = if (s.renewsSoon(now) && known != null && s.renewalShortfall(known, openPlans) != null) {
                val date = DateFormat.getDateInstance(DateFormat.MEDIUM).format(Date(s.expiresAt * 1000))
                "${s.plan.name} renews on $date for ${EGUSD.format(cost)} EGUSD and you have ${EGUSD.format(known)}. Convert some EGOC to EGUSD before then so your space doesn't lapse."
            } else {
                null
            }
            return
        }
        if (model.walletKey == null || !s.inGrace(now)) return
        if (prefs.getLong(renewedForKey, 0) == s.expiresAt) return
        if (have < cost) {
            renewNote = "Auto-renew is waiting: ${s.plan.name} needs ${EGUSD.format(cost)} EGUSD and you have ${EGUSD.format(have)}. Convert some EGOC to EGUSD."
            return
        }
        prefs.edit().putLong(renewedForKey, s.expiresAt).apply()
        try {
            model.payStoragePlan(renewal, s.billing)
            renewNote = null
            runCatching { model.longHistory() }.getOrNull()?.let {
                subscription = EgoStorage.subscription(it, owner, priceMicroUsd)
            }
        } catch (e: Exception) {
            prefs.edit().remove(renewedForKey).apply()
            renewNote = "Auto-renew couldn't pay yet: ${model.message(e)}"
        }
    }

    fun files(kind: LibraryFile.Kind?): List<LibraryFile> = if (kind == null) files else files.filter { it.kind == kind }

    private suspend fun encryptAndKeep(data: ByteArray): EncryptedFile {
        val dir = blocksDir
        return withContext(Dispatchers.Default) {
            FileCrypto.encrypt(data) { block -> writeAtomic(File(dir, block.cid), block.sealed) }
        }
    }

    suspend fun add(items: List<Pair<String, ByteArray>>) {
        if (library == null) {
            problem = LOCKED
            return
        }
        val total = items.sumOf { it.second.size.toLong() }
        if (used + total > quota) {
            problem = FULL
            return
        }
        problem = null
        items.forEachIndexed { i, (name, data) ->
            working = if (items.size > 1) "Encrypting ${i + 1} of ${items.size}…" else "Encrypting $name…"
            try {
                val file = encryptAndKeep(data)
                val thumb = Thumbnail.make(LibraryFile.Kind.of(name), data, app.cacheDir)
                val entry = LibraryFile.of(file, name).copy(thumbnail = thumb)
                withContext(Dispatchers.IO) { library?.add(entry) }
                files = library?.files ?: emptyList()
                onDevice = onDevice + entry.cid
            } catch (e: Exception) {
                problem = model.message(e)
            }
        }
        working = null
        uploadWaiting()
    }

    suspend fun contents(file: LibraryFile): ByteArray {
        download(file)
        openedAt = openedAt + (file.cid to now())
        val dir = blocksDir
        return withContext(Dispatchers.Default) {
            FileCrypto.decrypt(file.manifest, file.key) { cid -> File(dir, cid).takeIf { it.exists() }?.readBytes() }
        }
    }

    suspend fun openedCopy(file: LibraryFile): File {
        val dir = File(openedDir, file.cid)
        val out = File(dir, safeName(file.name))
        if (out.exists()) return out
        val data = contents(file)
        withContext(Dispatchers.IO) {
            dir.mkdirs()
            writeAtomic(out, data)
        }
        return out
    }

    private fun safeName(name: String): String = name.substringAfterLast('/').ifEmpty { "file" }

    suspend fun uploadForSharing(name: String, data: ByteArray): EgoShareLink {
        val key = model.walletKey
        if (library == null || key == null) throw StoreError(LOCKED)
        if (data.size > MAX_SHARE_BYTES) throw StoreError(TOO_BIG)
        if (used + data.size > quota) throw StoreError(FULL)
        val file = encryptAndKeep(data)
        val thumb = Thumbnail.make(LibraryFile.Kind.of(name), data, app.cacheDir)
        val entry = LibraryFile.of(file, name).copy(thumbnail = thumb)
        withContext(Dispatchers.IO) { library?.add(entry) }
        files = library?.files ?: emptyList()
        onDevice = onDevice + entry.cid
        send(entry, key)
        withContext(Dispatchers.IO) { runCatching { writeAtomic(sharedCopy(entry.cid, name), data) } }
        return EgoShareLink(entry.cid, entry.key, name, owner)
    }

    private fun sharedCopy(cid: String, name: String) = File(File(sharedDir, cid), safeName(name))

    fun cachedShared(link: EgoShareLink): File? = sharedCopy(link.cid, link.name).takeIf { it.exists() }

    suspend fun openShared(link: EgoShareLink): File {
        val out = sharedCopy(link.cid, link.name)
        if (out.exists()) return out
        openingShared[link.cid]?.let { return it.await() }
        val running = CompletableDeferred<File>()
        openingShared[link.cid] = running
        try {
            val mine = files.firstOrNull { it.cid == link.cid }
            val data = if (mine != null) contents(mine) else fetchShared(link)
            withContext(Dispatchers.IO) { writeAtomic(out, data) }
            running.complete(out)
            return out
        } catch (e: Exception) {
            running.completeExceptionally(e)
            throw e
        } finally {
            openingShared.remove(link.cid)
        }
    }

    private suspend fun <T> fromAnyGateway(work: suspend (GatewayClient) -> T?): T? {
        var last: Exception? = null
        for (client in model.gatewayCandidates()) {
            try {
                work(client)?.let { return it }
            } catch (e: Exception) {
                last = e
            }
        }
        if (last != null && AppModel.isUnreachable(last)) throw last
        return null
    }

    private suspend fun fetchShared(link: EgoShareLink): ByteArray {
        var manifest: StorageManifest? = null
        for (attempt in 0 until 6) {
            manifest = fromAnyGateway { it.getManifest(link.cid) }
            if (manifest != null) break
            delay(if (attempt < 2) 1000 else 3000)
        }
        val m = manifest ?: throw StoreError(NOT_FOUND)
        val blocks = mutableMapOf<String, ByteArray>()
        for (entry in m.blocks) {
            var found: ByteArray? = null
            for (attempt in 0 until 6) {
                found = fromAnyGateway { it.getBlock(entry.blockCid) }
                if (found != null) break
                delay(if (attempt < 2) 1000 else 3000)
            }
            val data = found
            if (data == null || StorageBlock.cid(data) != entry.blockCid) throw StoreError(NOT_FOUND)
            blocks[entry.blockCid] = data
        }
        val key = link.key
        return withContext(Dispatchers.Default) { FileCrypto.decrypt(m, key) { blocks[it] } }
    }

    fun shareLink(file: LibraryFile): String = EgoShareLink(file.cid, file.key, file.name, owner).text

    fun rename(file: LibraryFile, name: String) {
        val clean = name.trim()
        val entry = files.firstOrNull { it.cid == file.cid } ?: return
        if (clean.isEmpty()) return
        runCatching { library?.update(entry.copy(name = clean)) }
        files = library?.files ?: emptyList()
        File(openedDir, file.cid).deleteRecursively()
    }

    val paysHosts: Boolean
        get() {
            val s = subscription ?: return false
            if (!s.confirmed || s.plan.isFree) return false
            val now = now()
            return s.active(now) || s.inGrace(now)
        }

    private suspend fun recordedOnChain(cid: String): Boolean? =
        runCatching { model.perform { it.storageRecorded(cid) }.recorded }.getOrNull()

    suspend fun recordOnChain() {
        if (model.walletKey == null || recording) return
        recording = true
        try {
            retryUnrecords()
            if (!paysHosts) return
            val done = onChain.toMutableSet()
            try {
                for (file in files) {
                    if (file.state != LibraryFile.State.STORED || done.contains(file.cid)) continue
                    val tried = recordTried[file.cid]
                    val known = recordedOnChain(file.cid)
                    if (known == true) {
                        done.add(file.cid)
                        continue
                    }
                    if (tried != null && (known == null || now() - tried < RECORD_RETRY_SECONDS)) continue
                    val record = chainRecord(file) ?: continue
                    recordTried = recordTried + (file.cid to now())
                    try {
                        model.recordStoredFile(record)
                    } catch (e: Exception) {
                        return
                    }
                }
            } finally {
                onChain = done
            }
        } finally {
            recording = false
        }
    }

    private suspend fun chainRecord(file: LibraryFile): StorageRecord.Record? {
        val dir = blocksDir
        val paths = file.manifest.blocks.map { File(dir, it.blockCid) }
        if (paths.all { it.exists() }) {
            return withContext(Dispatchers.IO) {
                runCatching {
                    val it = paths.iterator()
                    StorageRecord.record(file.cid) { if (it.hasNext()) it.next().readBytes() else null }
                }.getOrNull()
            }
        }
        val r = runCatching { model.perform { it.storageCommitment(file.cid) } }.getOrNull() ?: return null
        return if (r.cid == file.cid) r else null
    }

    private suspend fun unrecord(cid: String) {
        if (recordedOnChain(cid) == false) {
            offChainPending = offChainPending.filter { it != cid }
            return
        }
        if (runCatching { model.recordStoredFile(StorageRecord.Record.removal(cid), delete = true) }.isSuccess) {
            offChainPending = offChainPending.filter { it != cid }
        }
    }

    private suspend fun retryUnrecords() {
        for (cid in offChainPending) unrecord(cid)
    }

    fun delete(file: LibraryFile) {
        val key = model.walletKey
        if (file.state == LibraryFile.State.STORED && key != null) {
            pendingDeletes = pendingDeletes + file.cid
            val wasRecorded = onChain.contains(file.cid) || recordTried[file.cid] != null
            if (wasRecorded) {
                offChainPending = offChainPending + file.cid
                onChain = onChain - file.cid
                recordTried = recordTried - file.cid
            }
            model.launch {
                if (runCatching { model.perform { it.deleteFile(file.cid, key) } }.isSuccess) {
                    pendingDeletes = pendingDeletes.filter { it != file.cid }
                }
                if (wasRecorded) unrecord(file.cid)
            }
        }
        for (entry in file.manifest.blocks) blockFile(entry.blockCid).delete()
        File(openedDir, file.cid).deleteRecursively()
        runCatching { library?.remove(file.cid) }
        files = library?.files ?: emptyList()
        onDevice = onDevice - file.cid
        if (kept.contains(file.cid)) {
            kept = kept - file.cid
            prefs.edit().putStringSet(keptKey, kept).apply()
        }
    }

    fun clearOpenedCopies() {
        val dir = openedDir
        model.launch { withContext(Dispatchers.IO) { dir.deleteRecursively() } }
    }

    fun thumbnail(file: LibraryFile): Bitmap? = Thumbnail.bitmap(file.thumbnail)
}

object Thumbnail {
    private const val MAX = 360
    private val cache = android.util.LruCache<String, Bitmap>(120)

    fun bitmap(base64: String?): Bitmap? {
        if (base64.isNullOrEmpty()) return null
        cache.get(base64)?.let { return it }
        val bytes = runCatching { Base64.decode(base64, Base64.DEFAULT) }.getOrNull() ?: return null
        val bmp = BitmapFactory.decodeByteArray(bytes, 0, bytes.size) ?: return null
        cache.put(base64, bmp)
        return bmp
    }

    suspend fun make(kind: LibraryFile.Kind, data: ByteArray, tempDir: File): String? = withContext(Dispatchers.Default) {
        runCatching {
            val bmp = when (kind) {
                LibraryFile.Kind.PHOTO -> photo(data)
                LibraryFile.Kind.VIDEO -> video(data, tempDir)
                LibraryFile.Kind.DOCUMENT -> null
            } ?: return@runCatching null
            val out = ByteArrayOutputStream()
            bmp.compress(Bitmap.CompressFormat.JPEG, 70, out)
            Base64.encodeToString(out.toByteArray(), Base64.NO_WRAP)
        }.getOrNull()
    }

    fun photo(data: ByteArray, max: Int = MAX): Bitmap? {
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeByteArray(data, 0, data.size, bounds)
        if (bounds.outWidth <= 0 || bounds.outHeight <= 0) return null
        var sample = 1
        while (bounds.outWidth / (sample * 2) >= max && bounds.outHeight / (sample * 2) >= max) sample *= 2
        val decoded = BitmapFactory.decodeByteArray(data, 0, data.size, BitmapFactory.Options().apply { inSampleSize = sample }) ?: return null
        return rotate(scale(decoded, max), orientation(data))
    }

    private fun orientation(data: ByteArray): Int = runCatching {
        androidx.exifinterface.media.ExifInterface(data.inputStream()).getAttributeInt(
            androidx.exifinterface.media.ExifInterface.TAG_ORIENTATION,
            androidx.exifinterface.media.ExifInterface.ORIENTATION_NORMAL,
        )
    }.getOrDefault(androidx.exifinterface.media.ExifInterface.ORIENTATION_NORMAL)

    private fun rotate(bmp: Bitmap, orientation: Int): Bitmap {
        val degrees = when (orientation) {
            androidx.exifinterface.media.ExifInterface.ORIENTATION_ROTATE_90 -> 90f
            androidx.exifinterface.media.ExifInterface.ORIENTATION_ROTATE_180 -> 180f
            androidx.exifinterface.media.ExifInterface.ORIENTATION_ROTATE_270 -> 270f
            else -> return bmp
        }
        val m = android.graphics.Matrix().apply { postRotate(degrees) }
        return Bitmap.createBitmap(bmp, 0, 0, bmp.width, bmp.height, m, true)
    }

    fun scale(bmp: Bitmap, max: Int): Bitmap {
        val largest = maxOf(bmp.width, bmp.height)
        if (largest <= max) return bmp
        val ratio = max.toFloat() / largest
        return Bitmap.createScaledBitmap(bmp, (bmp.width * ratio).toInt().coerceAtLeast(1), (bmp.height * ratio).toInt().coerceAtLeast(1), true)
    }

    private fun video(data: ByteArray, tempDir: File): Bitmap? {
        val tmp = File(tempDir, UUID.randomUUID().toString() + ".mp4")
        return try {
            tmp.writeBytes(data)
            videoFrame(tmp, MAX)
        } finally {
            tmp.delete()
        }
    }

    fun videoFrame(file: File, max: Int): Bitmap? = runCatching {
        val r = MediaMetadataRetriever()
        try {
            r.setDataSource(file.absolutePath)
            val frame = if (Build.VERSION.SDK_INT >= 27) {
                r.getScaledFrameAtTime(500_000, MediaMetadataRetriever.OPTION_CLOSEST_SYNC, max, max)
            } else {
                r.getFrameAtTime(500_000, MediaMetadataRetriever.OPTION_CLOSEST_SYNC)
            }
            frame?.let { scale(it, max) }
        } finally {
            r.release()
        }
    }.getOrNull()
}
