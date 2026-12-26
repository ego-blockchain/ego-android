package com.egoblockchain.wallet

import android.app.Application
import android.content.Context
import android.net.ConnectivityManager
import android.net.Network
import android.os.Build
import androidx.compose.runtime.getValue
import androidx.compose.runtime.setValue
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.egoblockchain.egokit.CachedGateway
import com.egoblockchain.egokit.EGUSD
import com.egoblockchain.egokit.EgoAddress
import com.egoblockchain.egokit.EgoChain
import com.egoblockchain.egokit.EgoKey
import com.egoblockchain.egokit.EgoNetwork
import com.egoblockchain.egokit.FileGatewayStore
import com.egoblockchain.egokit.Gateway
import com.egoblockchain.egokit.GatewayClient
import com.egoblockchain.egokit.GatewayDirectory
import com.egoblockchain.egokit.GatewayError
import com.egoblockchain.egokit.HistoryItem
import com.egoblockchain.egokit.MarketOps
import com.egoblockchain.egokit.Mnemonic
import com.egoblockchain.egokit.NodeLinkPending
import com.egoblockchain.egokit.RecoveryInput
import com.egoblockchain.egokit.SignedTransaction
import com.egoblockchain.egokit.StorageRecord
import com.egoblockchain.egokit.EgoStorage
import com.egoblockchain.egokit.Transactions
import com.egoblockchain.egokit.creditsMint
import com.egoblockchain.egokit.creditsPay
import com.egoblockchain.egokit.credits
import com.egoblockchain.egokit.egocPriceUsd
import com.egoblockchain.egokit.isConfirmed
import com.egoblockchain.egokit.nodeEarnings
import com.egoblockchain.egokit.rewards
import com.egoblockchain.egokit.storageFile
import com.egoblockchain.egokit.storagePlan
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.JsonElement
import java.io.File

class AppModel(app: Application) : AndroidViewModel(app) {
    enum class Phase { LOADING, ONBOARDING, LOCKED, READY }

    data class State(
        val phase: Phase = Phase.LOADING,
        val network: EgoChain = EgoChain.TESTNET,
        val address: String = "",
        val balance: Long? = null,
        val height: Long? = null,
        val history: List<HistoryItem> = emptyList(),
        val refreshing: Boolean = false,
        val error: String? = null,
        val gatewayHost: String? = null,
        val lockProblem: String? = null,
        val seedMissing: Boolean = false,
        val unlocking: Boolean = false,
        val credits: Long? = null,
        val queued: List<com.egoblockchain.egokit.QueuedPayment> = emptyList(),
        val historyLimit: Int = HISTORY_STEP,
        val updatedAt: Long = 0,
    ) {
        val mayHaveOlderHistory: Boolean get() = history.size >= historyLimit && historyLimit < HISTORY_MAX
    }

    sealed class BlockCheck {
        data object Pending : BlockCheck()
        data class Confirmed(val height: Long) : BlockCheck()
        data class OneSource(val height: Long) : BlockCheck()
    }

    sealed class SendOutcome {
        data class Sent(val hash: String) : SendOutcome()
        data class Failed(val message: String) : SendOutcome()
        data object Queued : SendOutcome()
    }

    private sealed class SeedRead {
        class Got(val seed: ByteArray) : SeedRead()
        data object Cancelled : SeedRead()
        data class Problem(val message: String, val missing: Boolean = false) : SeedRead()
    }

    private val prefs = app.getSharedPreferences("ego", Context.MODE_PRIVATE)
    private val vault = SeedVault(app)
    val authenticator = Authenticator(app)
    val codeGate = CodeGate(authenticator)
    private val _state = MutableStateFlow(State())
    val state: StateFlow<State> = _state
    private var key: EgoKey? = null
    private lateinit var directory: GatewayDirectory
    private lateinit var outbox: com.egoblockchain.egokit.Outbox
    private var flushing = false
    private var flushLoop: Job? = null
    private val justSent = mutableListOf<HistoryItem>()
    private var refreshJob: Job? = null
    val alerts by lazy { AlertStore(getApplication<Application>()) }
    var alertTarget by androidx.compose.runtime.mutableStateOf<AlertTarget?>(null)
    private lateinit var kindHistoryFile: File
    private var savedByKind: Map<String, List<HistoryItem>>? = null
    private var leftAt: Long? = null
    private var steppedOutAt = 0L
    private val nearby = LocalGatewayBrowser(app) { list -> viewModelScope.launch { directory.setLocal(list) } }
    val nodeLinkPending = NodeLinkPending(File(app.filesDir, "nodelink-pending.json"))
    val gameWins = com.egoblockchain.egokit.GameWinStore(File(app.filesDir, "game-wins.json"))
    val gameWinsLock = kotlinx.coroutines.sync.Mutex()
    internal val walletKey: EgoKey? get() = key
    val account by lazy { AccountStore(this) }
    val messenger by lazy { MessengerStore(this, account) }
    val storage by lazy { StorageStore(this) }
    val explorer by lazy { ExplorerTabs(this) }
    val shielded by lazy { ShieldedStore(this) }
    val external by lazy { ExternalStore(this) }
    val buyBook by lazy { com.egoblockchain.egokit.BuyBook(File(getApplication<Application>().filesDir, "buys.json")) }
    val presaleFolder: File get() = File(getApplication<Application>().filesDir, "Pre-sale IOUs")
    val presaleAddresses: Pair<String, String>? get() = key?.let { com.egoblockchain.egokit.Presale.mainnetAddress(it.publicKey) to it.address(EgoChain.TESTNET) }

    fun launch(block: suspend kotlinx.coroutines.CoroutineScope.() -> Unit): Job = viewModelScope.launch(block = block)

    override fun onCleared() {
        nearby.stop()
        super.onCleared()
    }

    init {
        val chain = EgoChain.of(prefs.getString("ego.network", null)) ?: EgoNetwork.defaultChain()
        useNetwork(chain)
        watchNetwork(app)
        nearby.start()
        Notify.channels(app)
        AlertWorker.schedule(app)
        _state.update {
            if (vault.exists) it.copy(phase = Phase.LOCKED, address = storedAddress()) else it.copy(phase = Phase.ONBOARDING)
        }
    }

    private fun addressKey() = if (EgoNetwork.current == EgoChain.MAINNET) "ego.wallet.address.mainnet" else "ego.wallet.address"

    private fun storedAddress() = prefs.getString(addressKey(), null) ?: ""

    private fun remember(k: EgoKey) {
        val edit = prefs.edit().putString("ego.wallet.address", k.address(EgoChain.TESTNET))
        val main = runCatching { k.address(EgoChain.MAINNET) }.getOrDefault("")
        if (main.isNotEmpty()) edit.putString("ego.wallet.address.mainnet", main)
        edit.apply()
    }

    private fun useNetwork(chain: EgoChain) {
        EgoNetwork.current = chain
        val base = getApplication<Application>().filesDir
        val dir = if (chain == EgoChain.MAINNET) File(base, "Mainnet") else base
        directory = GatewayDirectory(FileGatewayStore(File(dir, "gateways.json")))
        outbox = com.egoblockchain.egokit.Outbox(File(dir, "outbox.json"))
        kindHistoryFile = File(dir, "history-kinds.json")
        savedByKind = null
        justSent.clear()
        _state.update {
            it.copy(network = chain, address = key?.address ?: storedAddress(), balance = null, height = null, history = emptyList(), credits = null, queued = outbox.items(key?.address ?: storedAddress()), historyLimit = HISTORY_STEP, updatedAt = 0)
        }
    }

    private fun watchNetwork(app: Application) {
        val cm = app.getSystemService(ConnectivityManager::class.java) ?: return
        runCatching {
            cm.registerDefaultNetworkCallback(object : ConnectivityManager.NetworkCallback() {
                override fun onAvailable(network: Network) {
                    viewModelScope.launch { directory.networkChanged() }
                    nearby.restart()
                }
            })
        }
    }

    private fun open(k: EgoKey) {
        key = k
        viewModelScope.launch(Dispatchers.IO) { runCatching { alerts.renewGrant(k) } }
        _state.update { it.copy(phase = Phase.READY, address = k.address, error = null, lockProblem = null, seedMissing = false, queued = outbox.items(k.address)) }
        refresh()
        if (_state.value.queued.any { it.waiting }) keepFlushing()
    }

    private suspend fun readSeed(auth: DeviceAuth, title: String): SeedRead {
        when (val r = auth.confirm(title)) {
            DeviceAuth.Result.Ok -> Unit
            DeviceAuth.Result.Cancelled -> return SeedRead.Cancelled
            DeviceAuth.Result.NoScreenLock -> return SeedRead.Problem(VaultError.NoScreenLock().message!!)
            is DeviceAuth.Result.Failed -> return SeedRead.Problem(r.message)
        }
        repeat(2) { attempt ->
            try {
                return SeedRead.Got(withContext(Dispatchers.IO) { vault.load() })
            } catch (e: VaultError.NeedsAuth) {
                if (attempt == 0 && Build.VERSION.SDK_INT < 30 && auth.confirmCredential(title)) return@repeat
                return SeedRead.Problem("The phone didn't open the wallet's key. Try again and use your PIN, pattern or password.")
            } catch (e: VaultError.Missing) {
                return SeedRead.Problem(e.message!!, missing = true)
            } catch (e: Exception) {
                return SeedRead.Problem(e.message ?: "The wallet's key couldn't be read.")
            }
        }
        return SeedRead.Cancelled
    }

    suspend fun unlock(auth: DeviceAuth) {
        if (_state.value.unlocking || _state.value.phase != Phase.LOCKED) return
        _state.update { it.copy(unlocking = true) }
        when (val r = readSeed(auth, "Unlock your Ego wallet")) {
            is SeedRead.Got -> {
                val k = withContext(Dispatchers.Default) { EgoKey(r.seed) }
                remember(k)
                open(k)
            }
            SeedRead.Cancelled -> _state.update { it.copy(lockProblem = null) }
            is SeedRead.Problem -> _state.update { it.copy(lockProblem = r.message, seedMissing = r.missing) }
        }
        _state.update { it.copy(unlocking = false) }
    }

    fun lock() {
        if (!vault.exists || _state.value.phase != Phase.READY) return
        key = null
        refreshJob?.cancel()
        _state.update { it.copy(phase = Phase.LOCKED, lockProblem = null, refreshing = false) }
    }

    fun stepOut() {
        steppedOutAt = System.currentTimeMillis()
    }

    fun wentToBackground() {
        if (_state.value.phase != Phase.READY) return
        val now = System.currentTimeMillis()
        if (authenticator.awaitingCode || now - steppedOutAt < 15_000) {
            leftAt = now
        } else {
            lock()
        }
    }

    fun cameBack() {
        val left = leftAt ?: return
        leftAt = null
        steppedOutAt = 0
        if (System.currentTimeMillis() - left > Authenticator.CODE_TRIP_MS) lock()
    }

    fun newPhrase(): Pair<ByteArray, List<String>> {
        val k = EgoKey.generate()
        return k.seed to k.phrase
    }

    suspend fun create(auth: DeviceAuth, seed: ByteArray): String? {
        try {
            withContext(Dispatchers.IO) { vault.prepare() }
        } catch (e: VaultError) {
            return e.message
        } catch (e: Exception) {
            return e.message ?: "This phone couldn't make a key for the wallet."
        }
        when (val r = auth.confirm("Protect your Ego wallet")) {
            DeviceAuth.Result.Ok -> Unit
            DeviceAuth.Result.Cancelled -> return null
            DeviceAuth.Result.NoScreenLock -> return VaultError.NoScreenLock().message
            is DeviceAuth.Result.Failed -> return r.message
        }
        repeat(2) { attempt ->
            try {
                withContext(Dispatchers.IO) { vault.save(seed) }
                val k = withContext(Dispatchers.Default) { EgoKey(seed) }
                remember(k)
                open(k)
                return null
            } catch (e: VaultError.NeedsAuth) {
                if (attempt == 0 && Build.VERSION.SDK_INT < 30 && auth.confirmCredential("Protect your Ego wallet")) return@repeat
                return "The phone didn't open the wallet's key. Try again and use your PIN, pattern or password."
            } catch (e: Exception) {
                return e.message ?: "The wallet couldn't be saved on this phone."
            }
        }
        return null
    }

    suspend fun restore(auth: DeviceAuth, text: String): String? = when (val r = RecoveryInput.seed(text)) {
        is RecoveryInput.Result.Seed -> create(auth, r.seed)
        is RecoveryInput.Result.UnknownWord -> "\"${r.word}\" isn't one of the recovery words. Check the spelling."
        RecoveryInput.Result.InvalidPhrase -> "These words don't form a valid phrase. Check the order and spelling."
        RecoveryInput.Result.InvalidSeed -> "A raw seed is 64 characters, 0 to 9 and a to f. Check it against Ego Desktop."
    }

    sealed class Reveal {
        class Words(val words: List<String>) : Reveal()
        data object Cancelled : Reveal()
        data class Problem(val message: String) : Reveal()
    }

    suspend fun revealPhrase(auth: DeviceAuth): Reveal {
        if (!codeGate.require(Authenticator.Action.REVEAL)) return Reveal.Cancelled
        stepOut()
        return when (val r = readSeed(auth, "Show your recovery phrase")) {
            is SeedRead.Got -> Reveal.Words(Mnemonic.words(r.seed))
            SeedRead.Cancelled -> Reveal.Cancelled
            is SeedRead.Problem -> Reveal.Problem(r.message)
        }
    }

    suspend fun logOut(auth: DeviceAuth): String? {
        stepOut()
        return when (val r = auth.confirm("Log out of Ego Wallet on this phone")) {
            DeviceAuth.Result.Ok -> {
                deleteWallet()
                null
            }
            DeviceAuth.Result.Cancelled -> null
            DeviceAuth.Result.NoScreenLock -> {
                deleteWallet()
                null
            }
            is DeviceAuth.Result.Failed -> r.message
        }
    }

    fun setNetwork(chain: EgoChain) {
        if (chain == _state.value.network) return
        prefs.edit().putString("ego.network", chain.key).apply()
        useNetwork(chain)
        nearby.restart()
        refresh()
    }

    fun deleteWallet() {
        refreshJob?.cancel()
        outbox.removeAll(_state.value.address)
        flushLoop?.cancel()
        flushLoop = null
        justSent.clear()
        vault.delete()
        authenticator.forget()
        account.forget()
        messenger.forget()
        shielded.forget()
        external.forget()
        runCatching { kindHistoryFile.delete() }
        savedByKind = null
        alerts.forget()
        alertTarget = null
        prefs.edit().remove("ego.wallet.address").remove("ego.wallet.address.mainnet").apply()
        key = null
        _state.value = State(phase = Phase.ONBOARDING, network = EgoNetwork.current)
    }

    internal suspend fun gateway(): GatewayClient = directory.client()

    internal suspend fun <T> perform(work: suspend (GatewayClient) -> T): T {
        val client = directory.client()
        _state.update { it.copy(gatewayHost = hostOf(client.gateway.endpoint)) }
        return try {
            work(client)
        } catch (e: GatewayError.Rpc) {
            if (e.code == NOT_HERE || tooOld(e.code, e.message ?: "")) {
                for (other in gatewayCandidates()) {
                    if (other.gateway.endpoint == client.gateway.endpoint) continue
                    val answer = runCatching { work(other) }
                    if (answer.isSuccess) return answer.getOrThrow()
                }
            }
            throw e
        } catch (e: Exception) {
            directory.reportFailure()
            val next = directory.client()
            _state.update { it.copy(gatewayHost = hostOf(next.gateway.endpoint)) }
            work(next)
        }
    }

    internal val networkFolder: File
        get() {
            val base = getApplication<Application>().filesDir
            return if (EgoNetwork.current == EgoChain.MAINNET) File(base, "Mainnet").also { it.mkdirs() } else base
        }

    internal suspend fun knownGateways(): List<CachedGateway> = directory.known()

    sealed class NodeLookup {
        data class Found(val node: com.egoblockchain.egokit.NodeEarnings) : NodeLookup()
        data object NotFound : NodeLookup()
        data class Unreachable(val why: String) : NodeLookup()
    }

    suspend fun myNodeEarnings(): NodeLookup {
        val k = key ?: return NodeLookup.Unreachable("Unlock your wallet first.")
        var own = directory.gateways(k.address)
        if (own.isEmpty()) {
            runCatching { perform { it.gatewayList() } }.getOrNull()?.let {
                directory.merge(it)
                own = directory.gateways(k.address)
            }
        }
        var problem: String? = null
        for (g in own.take(3)) {
            try {
                return NodeLookup.Found(GatewayClient(g, 8).nodeEarnings(k))
            } catch (e: Exception) {
                problem = message(e)
            }
        }
        val tried = own.take(3).map { it.endpoint }.toSet()
        val forwarders = directory.known().map { it.announcement.gateway }.filter { it.endpoint !in tried }.take(NOT_HERE_TRIES)
        for (g in forwarders) {
            try {
                return NodeLookup.Found(GatewayClient(g, 8).nodeEarnings(k))
            } catch (e: GatewayError.Rpc) {
                if (e.code == com.egoblockchain.egokit.NodeEarningsRequest.CANNOT_FORWARD || e.code == NOT_HERE) continue
                if (e.code == com.egoblockchain.egokit.NodeEarningsRequest.DESKTOP_ABSENT) return NodeLookup.Unreachable(e.message ?: "")
                if (problem == null) problem = message(e)
            } catch (e: Exception) {
                if (problem == null) problem = message(e)
            }
        }
        return problem?.let { NodeLookup.Unreachable(it) } ?: NodeLookup.NotFound
    }

    suspend fun nodeStatus(): com.egoblockchain.egokit.NodeWatch.Summary? {
        val address = _state.value.address
        if (address.isEmpty()) return null
        val summary = com.egoblockchain.egokit.askNodeStatus(gatewayCandidates(), address) ?: return null
        if (address == _state.value.address) alerts.noteNode(address, summary)
        return summary
    }

    suspend fun rewards(): com.egoblockchain.egokit.RewardsSummary {
        val address = _state.value.address
        return perform { it.rewards(address) }
    }

    internal suspend fun gatewayCandidates(): List<GatewayClient> {
        val out = mutableListOf<GatewayClient>()
        runCatching { directory.client() }.getOrNull()?.let { out.add(it) }
        val nearby = directory.nearby()
        val homeCerts = nearby.mapNotNull { it.certSha256 }.toSet()
        fun add(g: Gateway, timeout: Long? = null) {
            if (out.any { it.gateway.endpoint == g.endpoint || (it.gateway.certSha256 != null && it.gateway.certSha256 == g.certSha256) }) return
            out.add(if (timeout != null) GatewayClient(g, timeout) else GatewayClient(g))
        }
        for (g in nearby) add(g)
        for (other in directory.known().take(NOT_HERE_TRIES)) {
            val g = other.announcement.gateway
            if (homeCerts.contains(g.certSha256 ?: "")) continue
            add(g, 8)
        }
        return out
    }

    companion object {
        const val NOT_HERE = -32601
        const val NOT_HERE_TRIES = 4
        const val HISTORY_MAX = 500
        const val HISTORY_STEP = 50
        @Volatile
        var inFront = false
        const val HISTORY_SOURCES = 3
        const val HISTORY_KEEP = 2_000

        fun isUnreachable(e: Throwable): Boolean = when (e) {
            is GatewayError.Unreachable -> true
            is GatewayError.Http -> e.code == 0 || e.code >= 500
            is java.io.IOException -> true
            else -> false
        }

        fun tooOld(code: Int, message: String) = code == -32602 && message.contains("network understands")
    }

    private fun hostOf(endpoint: String) = endpoint.removePrefix("https://").substringBefore("/")

    fun refresh() {
        val k = key ?: return
        refreshJob?.cancel()
        refreshJob = viewModelScope.launch {
            _state.update { it.copy(refreshing = true) }
            val address = k.address
            var reached = false
            try {
                val balance = perform { it.balance(address) }
                _state.update { it.copy(balance = balance.uegoc, height = balance.height, error = null) }
                reached = true
                val history = runCatching { perform { it.history(address, _state.value.historyLimit) } }.getOrNull()
                if (history != null) {
                    if (address == key?.address) AlertCheck.notePayments(getApplication<Application>(), alerts, history, address, AlertStore.names(networkFolder))
                    confirmJustSent(history)
                    _state.update { it.copy(history = withJustSent(history.distinctBy { h -> h.hash })) }
                }
                _state.update { it.copy(updatedAt = System.currentTimeMillis()) }
                val credits = runCatching { perform { it.credits(address) }.credits }.getOrNull()
                if (credits != null) _state.update { it.copy(credits = credits) }
            } catch (e: Exception) {
                _state.update { it.copy(error = e.message ?: "Couldn't reach the Ego network.") }
            } finally {
                _state.update { it.copy(refreshing = false) }
            }
            if (reached) flushOutbox()
        }
    }

    suspend fun loadOlderHistory() {
        if (!_state.value.mayHaveOlderHistory) return
        _state.update { it.copy(historyLimit = minOf(it.historyLimit + HISTORY_STEP, HISTORY_MAX)) }
        refresh()
        refreshJob?.join()
    }

    fun savedHistory(kind: String): List<HistoryItem>? {
        val address = key?.address ?: return null
        return kindLists(address)[kind]
    }

    private fun kindLists(address: String): Map<String, List<HistoryItem>> {
        savedByKind?.let { return it }
        val loaded = com.egoblockchain.egokit.KindHistorySnapshot.load(kindHistoryFile)?.takeIf { it.address == address }?.lists ?: emptyMap()
        savedByKind = loaded
        return loaded
    }

    suspend fun history(kind: String, limit: Int): List<HistoryItem> {
        val address = key?.address ?: throw locked()
        val sources = maxOf(HISTORY_SOURCES, 1 + directory.nearby().size)
        val clients = gatewayCandidates().take(sources)
        if (clients.isEmpty()) throw GatewayError.Unreachable("Couldn't reach the Ego network.")
        val results = coroutineScope {
            clients.map { c -> async { runCatching { c.history(address, limit, kind) } } }.map { it.await() }
        }
        val answers = results.mapNotNull { it.getOrNull() }.map { com.egoblockchain.egokit.Activity.only(it, kind, address) }
        if (answers.isEmpty()) {
            directory.reportFailure()
            throw results.firstNotNullOfOrNull { it.exceptionOrNull() } ?: GatewayError.Unreachable("Couldn't reach the Ego network.")
        }
        val saved = com.egoblockchain.egokit.Activity.only(kindLists(address)[kind] ?: emptyList(), kind, address)
        val merged = com.egoblockchain.egokit.Activity.union(answers + listOf(saved), HISTORY_KEEP)
        if (address == key?.address) {
            val lists = kindLists(address) + (kind to merged)
            savedByKind = lists
            withContext(Dispatchers.IO) { com.egoblockchain.egokit.KindHistorySnapshot(address, lists).save(kindHistoryFile) }
        }
        return merged
    }

    suspend fun blockCheck(item: HistoryItem): BlockCheck {
        val height = item.blockHeight ?: return BlockCheck.Pending
        val clients = gatewayCandidates().take(3)
        val answers = coroutineScope {
            clients.map { c -> async { runCatching { c.transaction(item.hash) }.getOrNull() } }.map { it.await() }
        }
        val (count, seen) = com.egoblockchain.egokit.Activity.confirmations(item.hash, answers)
        return if (count >= 2) BlockCheck.Confirmed(seen ?: height) else BlockCheck.OneSource(seen ?: height)
    }

    private fun withJustSent(list: List<HistoryItem>): List<HistoryItem> {
        val known = list.map { it.hash.lowercase() }.toSet()
        val now = System.currentTimeMillis() / 1000
        synchronized(justSent) {
            justSent.removeAll { known.contains(it.hash.lowercase()) || it.timestamp < now - (if (it.blockHeight == null) 30 * 60 else 24 * 3_600) }
            if (justSent.isEmpty()) return list.sortedByDescending { it.timestamp }
            return (justSent + list).sortedByDescending { it.timestamp }
        }
    }

    private suspend fun confirmJustSent(list: List<HistoryItem>) {
        val known = list.map { it.hash.lowercase() }.toSet()
        val waiting = synchronized(justSent) { justSent.filter { it.blockHeight == null && !known.contains(it.hash.lowercase()) } }
        for (item in waiting) {
            val found = runCatching { perform { it.transaction(item.hash) } }.getOrNull() ?: continue
            if (!found.hash.equals(item.hash, ignoreCase = true) || found.blockHeight == null) continue
            synchronized(justSent) {
                val i = justSent.indexOfFirst { it.hash == item.hash }
                if (i >= 0) justSent[i] = found
            }
        }
    }

    private fun notePending(item: com.egoblockchain.egokit.QueuedPayment, hash: String) {
        val pending = HistoryItem(
            hash, item.from, item.to, item.amount, System.currentTimeMillis() / 1000, item.memo.ifEmpty { null },
            if (item.kind == com.egoblockchain.egokit.QueuedPayment.Kind.EGOC) "transfer" else "credits_pay", null, item.signed?.feeUegoc,
        )
        synchronized(justSent) {
            justSent.removeAll { it.hash == hash }
            justSent.add(pending)
        }
        _state.update { s -> s.copy(history = withJustSent(s.history.filter { it.hash != hash })) }
        watchJustSent()
    }

    private var watchingJustSent = false

    private fun watchJustSent() {
        if (watchingJustSent) return
        watchingJustSent = true
        viewModelScope.launch {
            try {
                repeat(24) {
                    delay(5_000)
                    if (synchronized(justSent) { justSent.none { it.blockHeight == null } }) return@launch
                    refreshJob?.join()
                    refresh()
                }
            } finally {
                watchingJustSent = false
            }
        }
    }

    val spendableEGOC: Long?
        get() = _state.value.balance?.let { b ->
            val held = outbox.committed(com.egoblockchain.egokit.QueuedPayment.Kind.EGOC, _state.value.address)
            if (b > held) b - held else 0
        }

    val spendableCredits: Long?
        get() = _state.value.credits?.let { c ->
            val held = outbox.committed(com.egoblockchain.egokit.QueuedPayment.Kind.EGUSD, _state.value.address)
            if (c > held) c - held else 0
        }

    private suspend fun sign(item: com.egoblockchain.egokit.QueuedPayment): SignedTransaction {
        val k = key
        if (k == null || k.address != item.from) throw locked()
        val info = perform { it.nonce(k.address) }
        return withContext(Dispatchers.Default) {
            when (item.kind) {
                com.egoblockchain.egokit.QueuedPayment.Kind.EGOC ->
                    Transactions.transfer(k, item.to, item.amount, info.next, info.feeUegoc, item.memo, version = info.txVersion)
                com.egoblockchain.egokit.QueuedPayment.Kind.EGUSD ->
                    Transactions.creditsPay(k, item.to, item.amount, info.next, info.feeUegoc, version = info.txVersion)
            }
        }
    }

    private suspend fun alreadySent(tx: SignedTransaction): Boolean {
        if (_state.value.history.any { it.hash == tx.hash }) return true
        return perform { it.transaction(tx.hash) }?.hash == tx.hash
    }

    private suspend fun pay(start: com.egoblockchain.egokit.QueuedPayment): SendOutcome {
        var item = start
        return try {
            val signed = item.signed ?: sign(item).also { item = item.copy(signed = it) }
            val hash = submit(signed)
            notePending(item, hash)
            SendOutcome.Sent(hash)
        } catch (e: Exception) {
            if (!isUnreachable(e)) throw e
            outbox.add(item)
            _state.update { it.copy(queued = outbox.items(item.from)) }
            keepFlushing()
            SendOutcome.Queued
        }
    }

    suspend fun flushOutbox() {
        val k = key ?: return
        if (flushing) return
        flushing = true
        var sentAny = false
        try {
            for (id in outbox.items(k.address).filter { it.waiting }.map { it.id }) {
                var item = outbox.items.firstOrNull { it.id == id } ?: continue
                try {
                    val already = item.signed
                    if (already != null && alreadySent(already)) {
                        outbox.remove(id)
                        sentAny = true
                        continue
                    }
                    val signed = item.signed ?: sign(item).also {
                        item = item.copy(signed = it)
                        outbox.update(item)
                    }
                    val hash = submit(signed, refreshAfter = false)
                    notePending(item, hash)
                    outbox.remove(id)
                    sentAny = true
                } catch (e: Exception) {
                    if (isUnreachable(e)) return
                    outbox.update(item.copy(rejected = message(e)))
                }
            }
        } finally {
            flushing = false
            _state.update { it.copy(queued = outbox.items(k.address)) }
            if (sentAny) viewModelScope.launch { refreshJob?.join(); refresh() }
        }
    }

    private fun keepFlushing() {
        if (flushLoop?.isActive == true) return
        flushLoop = viewModelScope.launch {
            while (true) {
                delay(30_000)
                if (_state.value.queued.none { it.waiting }) break
                if (_state.value.phase == Phase.READY) flushOutbox()
            }
        }
    }

    suspend fun retryQueued(id: String) {
        val item = outbox.items.firstOrNull { it.id == id } ?: return
        val signed = item.signed
        if (signed != null && runCatching { alreadySent(signed) }.getOrDefault(false)) {
            outbox.remove(id)
            _state.update { it.copy(queued = outbox.items(item.from)) }
            return
        }
        outbox.update(item.copy(signed = null, rejected = null))
        _state.update { it.copy(queued = outbox.items(item.from)) }
        flushOutbox()
        keepFlushing()
    }

    fun cancelQueued(id: String) {
        outbox.remove(id)
        _state.update { it.copy(queued = outbox.items(it.address)) }
    }

    suspend fun payEGUSD(to: String, credits: Long): SendOutcome {
        val k = key ?: return SendOutcome.Failed("Unlock your wallet first.")
        if (!codeGate.require(Authenticator.Action.SEND)) return SendOutcome.Failed("")
        val spendable = spendableCredits
        if (spendable != null && credits > spendable) return SendOutcome.Failed("You have ${EGUSD.format(spendable)}.")
        return try {
            pay(com.egoblockchain.egokit.QueuedPayment(kind = com.egoblockchain.egokit.QueuedPayment.Kind.EGUSD, from = k.address, to = to.trim(), amount = credits))
        } catch (e: Exception) {
            SendOutcome.Failed(message(e))
        }
    }

    fun isAddress(text: String) = EgoAddress.isValid(text.trim())

    suspend fun networkFee(): Long? = runCatching {
        val k = key ?: return null
        perform { it.nonce(k.address) }.feeUegoc
    }.getOrNull()

    suspend fun send(to: String, amount: Long, memo: String): SendOutcome {
        val k = key ?: return SendOutcome.Failed("Unlock your wallet first.")
        if (!codeGate.require(Authenticator.Action.SEND)) return SendOutcome.Failed("")
        val item = com.egoblockchain.egokit.QueuedPayment(kind = com.egoblockchain.egokit.QueuedPayment.Kind.EGOC, from = k.address, to = to.trim(), amount = amount, memo = memo.trim())
        return try {
            val info = runCatching { perform { it.nonce(k.address) } }.getOrElse { e ->
                if (isUnreachable(e)) return pay(item)
                throw e
            }
            val spendable = spendableEGOC
            if (spendable != null && amount + info.feeUegoc > spendable) {
                return SendOutcome.Failed("Not enough EGOC for this amount and the network fee.")
            }
            val tx = withContext(Dispatchers.Default) {
                Transactions.transfer(k, item.to, amount, info.next, info.feeUegoc, item.memo, version = info.txVersion)
            }
            pay(item.copy(signed = tx))
        } catch (e: Exception) {
            SendOutcome.Failed(message(e).ifEmpty { "The payment wasn't sent." })
        }
    }

    fun message(e: Throwable): String {
        if (e is GatewayError.Rpc && e.code == NOT_HERE) {
            return "The Ego Desktop that connects this phone to the network is too old for this. Update Ego Desktop to the latest version, then try again."
        }
        return (e.message ?: "Something went wrong.").replace("rejected: ", "")
    }

    suspend fun submit(tx: SignedTransaction, refreshAfter: Boolean = true): String {
        var hash = tx.hash
        val current = runCatching { directory.client() }.getOrNull()
        val backupClient = gatewayCandidates().firstOrNull { it.gateway.endpoint != current?.gateway?.endpoint }
        val backup = viewModelScope.async { backupClient != null && runCatching { backupClient.submit(tx) }.isSuccess }
        try {
            hash = perform { it.submit(tx) }.txHash
        } catch (e: Exception) {
            val viaBackup = backup.await()
            val landed = viaBackup || runCatching { perform { it.transaction(tx.hash) }?.hash == tx.hash }.getOrDefault(false)
            if (!landed) throw e
        }
        if (refreshAfter) refresh()
        return hash
    }

    private fun locked() = IllegalStateException("Unlock your wallet first.")

    suspend fun payStoragePlan(plan: EgoStorage.Plan, billing: EgoStorage.Billing): String {
        val k = key ?: throw locked()
        val info = perform { it.nonce(k.address) }
        val tx = withContext(Dispatchers.Default) { Transactions.storagePlan(k, plan, billing, info.next, info.feeUegoc, version = info.txVersion) }
        return submit(tx)
    }

    suspend fun recordStoredFile(record: StorageRecord.Record, delete: Boolean = false): String {
        val k = key ?: throw locked()
        val info = perform { it.nonce(k.address) }
        val tx = withContext(Dispatchers.Default) { Transactions.storageFile(k, record, delete, info.next, info.feeUegoc, version = info.txVersion) }
        return submit(tx, refreshAfter = false)
    }

    suspend fun longHistory(): List<HistoryItem> {
        val address = key?.address ?: throw locked()
        return perform { it.history(address, HISTORY_MAX) }
    }

    suspend fun egocPriceMicroUsd(): Long = EGUSD.priceMicroUsd(perform { it.egocPriceUsd() })

    suspend fun convertToEGUSD(amount: Long, priceMicroUsd: Long): String {
        val k = key ?: throw locked()
        val info = perform { it.nonce(k.address) }
        val tx = withContext(Dispatchers.Default) { Transactions.creditsMint(k, amount, priceMicroUsd, info.next, info.feeUegoc, version = info.txVersion) }
        return submit(tx)
    }

    suspend fun marketOperation(txType: String, body: JsonElement): String {
        val k = key ?: throw locked()
        val info = perform { it.nonce(k.address) }
        val tx = withContext(Dispatchers.Default) {
            MarketOps.operation(k, txType, body, info.next, info.feeUegoc, version = maxOf(3, info.txVersion))
        }
        return submit(tx)
    }

    suspend fun submitContractCall(tx: SignedTransaction, tries: Int = 15, everyMs: Long = 3000): Pair<String, Boolean> {
        val all = gatewayCandidates()
        if (all.isEmpty()) throw GatewayError.Unreachable("no gateway is known yet")
        var acceptedBy: String? = null
        var firstError: Exception? = null
        for (client in all.take(3)) {
            try {
                client.submit(tx)
                acceptedBy = client.gateway.endpoint
                break
            } catch (e: Exception) {
                if (firstError == null) firstError = e
                if (e is GatewayError.Rpc && e.code != NOT_HERE) break
            }
        }
        if (acceptedBy == null) throw firstError ?: GatewayError.Unreachable("no gateway answered")
        val others = all.filter { it.gateway.endpoint != acceptedBy }.take(2)
        if (others.isNotEmpty()) {
            for (attempt in 0 until tries) {
                for (client in others) {
                    if (runCatching { client.isConfirmed(tx.hash) }.getOrDefault(false)) {
                        refresh()
                        return tx.hash to true
                    }
                }
                if (attempt < tries - 1) delay(everyMs)
            }
        }
        refresh()
        return tx.hash to false
    }

    suspend fun followPurchase(purchase: com.egoblockchain.egokit.Buy.Purchase): com.egoblockchain.egokit.Buy.Purchase {
        var p = purchase
        if (p.voucher == null && !p.received) {
            p = com.egoblockchain.egokit.Buy.refresh(p)
            buyBook.save(p)
        }
        val voucher = p.voucher ?: return p
        if (p.received) return p
        val k = key ?: return p
        if (k.address != p.address) return p
        if (p.claimTx.isNotEmpty()) {
            val sent = p.claimTx
            if (runCatching { perform { it.isConfirmed(sent) } }.getOrDefault(false)) {
                p = p.copy(status = "received")
                buyBook.save(p)
                refresh()
                return p
            }
            if (System.currentTimeMillis() / 1000 - p.claimSentAt < com.egoblockchain.egokit.Buy.CLAIM_RESEND_AFTER) return p
        }
        val info = perform { it.nonce(k.address) }
        val tx = withContext(Dispatchers.Default) { com.egoblockchain.egokit.Buy.claim(k, voucher, info.next) }
        val hash = submit(tx)
        p = p.copy(claimTx = hash, claimSentAt = System.currentTimeMillis() / 1000, status = "claiming")
        buyBook.save(p)
        return p
    }
}
