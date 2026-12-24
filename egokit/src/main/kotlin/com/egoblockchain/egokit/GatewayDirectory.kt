package com.egoblockchain.egokit

import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.builtins.ListSerializer
import java.io.File

@Serializable
data class GatewayAnnouncement(
    val endpoint: String,
    @SerialName("cert_sha256") val certSha256: String,
    val node: String,
    val ts: Long,
    val pubkey: String,
    val sig: String,
) {
    val signingBytes: ByteArray get() = "ego/gateway/v1\n$endpoint\n$certSha256\n$ts".toByteArray()

    val gateway: Gateway get() = Gateway(endpoint, certSha256, node)

    fun isAuthentic(now: Long): Boolean {
        if (!isPublicEndpoint(endpoint)) return false
        if (ts > now + 300 || ts < now - MAX_AGE) return false
        if (certSha256.length != 64 || !certSha256.all { it in '0'..'9' || it in 'a'..'f' }) return false
        val pk = Hex.decode(pubkey) ?: return false
        val signature = Hex.decode(sig) ?: return false
        if (signature.size != 64) return false
        if (EgoAddress.of(pk, EgoNetwork.current) != node) return false
        return EgoKey.verify(signature, signingBytes, pk.copyOfRange(0, 32))
    }

    companion object {
        const val MAX_AGE: Long = 30L * 24 * 60 * 60

        fun isPublicEndpoint(endpoint: String): Boolean {
            if (!endpoint.startsWith("https://") || !endpoint.endsWith("/rpc")) return false
            val hostPort = endpoint.removePrefix("https://").removeSuffix("/rpc")
            if (hostPort.startsWith("[")) {
                val close = hostPort.indexOf(']')
                if (close < 0) return false
                val after = hostPort.substring(close + 1)
                if (!after.startsWith(":")) return false
                val port = after.drop(1).toIntOrNull() ?: return false
                if (port !in 1024..65535) return false
                val groups = ipv6Groups(hostPort.substring(1, close)) ?: return false
                return isGlobalIPv6(groups)
            }
            val pieces = hostPort.split(":")
            if (pieces.size != 2) return false
            val port = pieces[1].toIntOrNull() ?: return false
            if (port !in 1024..65535) return false
            val octets = pieces[0].split(".").mapNotNull { it.toIntOrNull()?.takeIf { v -> v in 0..255 } }
            if (octets.size != 4 || "${octets[0]}.${octets[1]}.${octets[2]}.${octets[3]}:$port" != hostPort) return false
            val (a, b) = octets[0] to octets[1]
            val reserved = a == 0 || a == 10 || a == 127 || a >= 224 ||
                (a == 169 && b == 254) || (a == 172 && b in 16..31) || (a == 192 && b == 168) ||
                (a == 100 && b in 64..127) || (a == 192 && b == 0) || (a == 198 && b in 18..19) ||
                (a == 198 && b == 51) || (a == 203 && b == 0)
            return !reserved
        }

        fun ipv6Groups(text: String): List<Int>? {
            if (text.isEmpty() || text != text.lowercase()) return null
            val halves = text.split("::")
            if (halves.size > 2) return null
            fun parse(part: String): List<Int>? {
                if (part.isEmpty()) return emptyList()
                return part.split(":").map { piece ->
                    if (piece.length !in 1..4 || !piece.all { it in '0'..'9' || it in 'a'..'f' }) return null
                    piece.toInt(16)
                }
            }
            val head = parse(halves[0]) ?: return null
            if (halves.size == 1) return if (head.size == 8) head else null
            val tail = parse(halves[1]) ?: return null
            if (head.size + tail.size > 7) return null
            return head + List(8 - head.size - tail.size) { 0 } + tail
        }

        fun isGlobalIPv6(groups: List<Int>): Boolean =
            groups.size == 8 && (groups[0] and 0xe000) == 0x2000 &&
                !(groups[0] == 0x2001 && (groups[1] == 0x0db8 || groups[1] == 0)) && groups[0] != 0x2002
    }
}

@Serializable
data class CachedGateway(
    var announcement: GatewayAnnouncement,
    var lastOK: Long? = null,
    var failures: Int = 0,
    var lastFailure: Long? = null,
)

interface GatewayStore {
    fun load(): List<CachedGateway>
    fun save(gateways: List<CachedGateway>)
}

class FileGatewayStore(private val file: File) : GatewayStore {
    private val serializer = ListSerializer(CachedGateway.serializer())

    override fun load(): List<CachedGateway> =
        runCatching { egoJson.decodeFromString(serializer, file.readText()) }.getOrDefault(emptyList())

    override fun save(gateways: List<CachedGateway>) {
        runCatching {
            file.parentFile?.mkdirs()
            val tmp = File(file.path + ".tmp")
            tmp.writeSyncedText(egoJson.encodeToString(serializer, gateways))
            if (!tmp.renameTo(file)) {
                file.delete()
                tmp.renameTo(file)
            }
        }
    }
}

class MemoryGatewayStore(private var saved: List<CachedGateway> = emptyList()) : GatewayStore {
    override fun load() = saved
    override fun save(gateways: List<CachedGateway>) {
        saved = gateways.map { it.copy() }
    }
}

class GatewayDirectory(
    private val store: GatewayStore,
    private val probe: suspend (GatewayAnnouncement) -> Boolean = { a -> GatewayClient(a.gateway, 10).health() },
    private val fetchBootstrap: suspend () -> List<GatewayAnnouncement> = { defaultBootstrap() },
    private val exchange: suspend (GatewayAnnouncement) -> List<GatewayAnnouncement> = { a -> GatewayClient(a.gateway).gatewayList() },
    private val localProbe: suspend (Gateway) -> Boolean = { g -> GatewayClient(g, 3).health() },
    private val clock: () -> Long = { System.currentTimeMillis() / 1000 },
) {
    companion object {
        val bootstrapURLs: List<String>
            get() = when (EgoNetwork.current) {
                EgoChain.TESTNET -> listOf(
                    "https://rpc.egoblockchain.com/gateways",
                    "https://rpc2.egoblockchain.com/gateways",
                    "https://rpc3.egoblockchain.com/gateways",
                )
                EgoChain.MAINNET -> listOf("https://rpc-mainnet.egoblockchain.com/gateways")
            }
        const val MAX_CACHED = 200
        const val WAVE_SIZE = 3
        const val MAX_TRIES = 9
        const val FIRST_CONTACT_GAP = 30L
        const val FIRST_CONTACT_MAX_GAP = 600L
        const val BOOTSTRAP_GAP = 600L
        const val MAX_BOOTSTRAP_GAP = 6L * 60 * 60
        const val BASE_COOLDOWN = 60L
        const val MAX_COOLDOWN = 6L * 60 * 60
        const val FORGET_AFTER = 14L * 24 * 60 * 60
        const val LOCAL_COOLDOWN = 60L

        fun cooldown(failures: Int): Long =
            if (failures <= 0) 0 else minOf(BASE_COOLDOWN shl minOf(failures - 1, 20), MAX_COOLDOWN)

        suspend fun defaultBootstrap(): List<GatewayAnnouncement> {
            var last: Exception = GatewayError.BadResponse()
            for (url in bootstrapURLs) {
                try {
                    val (code, data) = Http.get(Http.shared, url)
                    if (code !in 200..299) throw GatewayError.Http(code)
                    return egoJson.decodeFromString(GatewayListing.serializer(), data.decodeToString()).gateways
                } catch (e: Exception) {
                    last = e
                }
            }
            throw last
        }
    }

    private val lock = Mutex()
    private val cache = LinkedHashMap<String, CachedGateway>()
    private var lastBootstrap: Long? = null
    private var bootstrapMisses = 0
    private var current: GatewayAnnouncement? = null
    private var local: List<Gateway> = emptyList()
    private val localFailures = HashMap<String, Long>()
    private var currentLocal: Gateway? = null

    init {
        for (c in store.load()) cache.putIfAbsent(c.announcement.endpoint, c)
    }

    suspend fun known(): List<CachedGateway> = lock.withLock { ranked() }

    suspend fun nearby(): List<Gateway> = lock.withLock {
        val now = clock()
        local.filter { g -> localFailures[g.endpoint]?.let { now < it || now - it >= LOCAL_COOLDOWN } ?: true }
    }

    suspend fun setLocal(gateways: List<Gateway>) = lock.withLock {
        local = gateways
        if (currentLocal != null && currentLocal !in gateways) currentLocal = null
    }

    suspend fun gateways(runBy: String): List<Gateway> = lock.withLock {
        if (runBy.isEmpty()) return@withLock emptyList()
        val near = local.filter { it.node == runBy }
        val remote = ranked().filter { it.announcement.node == runBy }.map { it.announcement.gateway }
        near + remote.filter { r -> near.none { it.endpoint == r.endpoint } }
    }

    suspend fun client(): GatewayClient {
        lock.withLock { currentLocal }?.let { return GatewayClient(it) }
        pickLocal()?.let { g ->
            lock.withLock { currentLocal = g }
            return GatewayClient(g)
        }
        lock.withLock { current }?.let { return GatewayClient(it.gateway) }
        val winner = pick() ?: throw GatewayError.Unreachable("No gateway answered. Check your internet connection and try again.")
        lock.withLock { current = winner }
        learn(winner)
        return GatewayClient(winner.gateway)
    }

    suspend fun reportFailure() = lock.withLock {
        val c = currentLocal
        if (c != null) {
            localFailures[c.endpoint] = clock()
            currentLocal = null
            return@withLock
        }
        current?.let { mark(it.endpoint, false) }
        current = null
    }

    suspend fun networkChanged() = lock.withLock {
        currentLocal = null
        localFailures.clear()
        for (entry in cache.values) {
            if (entry.failures > 0) {
                entry.failures = 0
                entry.lastFailure = null
            }
        }
        current = null
        bootstrapMisses = 0
        persist()
    }

    suspend fun merge(announcements: List<GatewayAnnouncement>): Int = lock.withLock { mergeLocked(announcements) }

    private fun mergeLocked(announcements: List<GatewayAnnouncement>): Int {
        val now = clock()
        var added = 0
        for (a in announcements) {
            if (!a.isAuthentic(now)) continue
            val existing = cache[a.endpoint]
            if (existing != null) {
                if (a.ts <= existing.announcement.ts) continue
                val rekeyed = existing.announcement.certSha256 != a.certSha256 || existing.announcement.node != a.node
                if (rekeyed) existing.lastOK = null
                if (rekeyed || a.ts > (existing.lastFailure ?: Long.MIN_VALUE)) {
                    existing.failures = 0
                    existing.lastFailure = null
                }
                existing.announcement = a
            } else {
                cache[a.endpoint] = CachedGateway(a)
                added++
            }
        }
        trim(now)
        persist()
        return added
    }

    private suspend fun learn(gateway: GatewayAnnouncement) {
        runCatching { exchange(gateway) }.getOrNull()?.let { merge(it) }
    }

    private suspend fun pickLocal(): Gateway? {
        val now = clock()
        val candidates = lock.withLock {
            local.filter { g -> localFailures[g.endpoint]?.let { now < it || now - it >= LOCAL_COOLDOWN } ?: true }
        }
        if (candidates.isEmpty()) return null
        val wave = candidates.take(WAVE_SIZE)
        val (winner, failed) = race(wave) { localProbe(it) }
        lock.withLock { for (g in failed) localFailures[g.endpoint] = now }
        return winner
    }

    private suspend fun pick(): GatewayAnnouncement? {
        if (lock.withLock { usable() }.isEmpty()) bootstrap()
        tryCandidates()?.let { return it }
        if (bootstrap()) return tryCandidates()
        return null
    }

    private suspend fun tryCandidates(): GatewayAnnouncement? {
        val candidates = lock.withLock { usable().take(MAX_TRIES) }
        var start = 0
        while (start < candidates.size) {
            val wave = candidates.subList(start, minOf(start + WAVE_SIZE, candidates.size))
            val (winner, _) = race(wave) { probe(it) }
            if (winner != null) {
                lock.withLock {
                    mark(winner.endpoint, true)
                    bootstrapMisses = 0
                }
                return winner
            }
            lock.withLock { for (a in wave) mark(a.endpoint, false) }
            start += WAVE_SIZE
        }
        return null
    }

    private suspend fun <T> race(wave: List<T>, test: suspend (T) -> Boolean): Pair<T?, List<T>> = coroutineScope {
        val results = Channel<Pair<T, Boolean>>(wave.size)
        val jobs = wave.map { item -> launch { results.send(item to runCatching { test(item) }.getOrDefault(false)) } }
        val failed = ArrayList<T>()
        var winner: T? = null
        var left = wave.size
        while (left > 0) {
            val (item, ok) = results.receive()
            left--
            if (ok) {
                winner = item
                jobs.forEach { it.cancel() }
                break
            }
            failed.add(item)
        }
        winner to failed
    }

    private fun bootstrapWait(): Long {
        val misses = minOf(bootstrapMisses, 20)
        return if (cache.values.any { it.lastOK != null }) {
            minOf(BOOTSTRAP_GAP shl misses, MAX_BOOTSTRAP_GAP)
        } else {
            minOf(FIRST_CONTACT_GAP shl misses, FIRST_CONTACT_MAX_GAP)
        }
    }

    private suspend fun bootstrap(): Boolean {
        val now = clock()
        val skip = lock.withLock {
            val last = lastBootstrap
            if (last != null && now >= last && now - last < bootstrapWait()) {
                true
            } else {
                lastBootstrap = now
                false
            }
        }
        if (skip) return false
        val fetched = runCatching { fetchBootstrap() }.getOrNull()
        return lock.withLock {
            if (fetched == null) {
                bootstrapMisses++
                return@withLock false
            }
            mergeLocked(fetched)
            if (usable().isEmpty()) {
                bootstrapMisses++
                false
            } else {
                true
            }
        }
    }

    private fun usable(): List<GatewayAnnouncement> {
        val now = clock()
        return ranked().filter { !coolingDown(it, now) }.map { it.announcement }
    }

    private fun coolingDown(entry: CachedGateway, now: Long): Boolean {
        val last = entry.lastFailure ?: return false
        if (entry.failures <= 0 || now < last) return false
        return now - last < cooldown(entry.failures)
    }

    private fun ranked(): List<CachedGateway> = cache.values.sortedWith(
        compareByDescending<CachedGateway> { it.lastOK ?: Long.MIN_VALUE }
            .thenBy { it.failures }
            .thenByDescending { it.announcement.ts }
            .thenBy { it.announcement.endpoint },
    )

    private fun mark(endpoint: String, ok: Boolean) {
        val entry = cache[endpoint] ?: return
        if (ok) {
            entry.lastOK = clock()
            entry.failures = 0
            entry.lastFailure = null
        } else {
            entry.failures++
            entry.lastFailure = clock()
        }
        persist()
    }

    private fun trim(now: Long) {
        cache.entries.removeIf { (_, e) -> !(e.failures == 0 || maxOf(e.lastOK ?: Long.MIN_VALUE, e.announcement.ts) > now - FORGET_AFTER) }
        if (cache.size <= MAX_CACHED) return
        val keep = ranked().take(MAX_CACHED).map { it.announcement.endpoint }.toSet()
        cache.keys.retainAll(keep)
    }

    private fun persist() {
        store.save(ranked().map { it.copy() })
    }
}
