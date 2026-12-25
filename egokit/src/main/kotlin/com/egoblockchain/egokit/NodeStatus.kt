package com.egoblockchain.egokit

import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put

@Serializable
data class NodeSighting(
    val address: String,
    val now: Long,
    @SerialName("last_seen") val lastSeen: Long? = null,
    val version: String? = null,
    @SerialName("watching_since") val watchingSince: Long = 0,
    val listening: Boolean = false,
    @SerialName("last_checkin") val lastCheckin: Long? = null,
    @SerialName("blocks_24h") val blocks24h: Long = 0,
    @SerialName("blocks_7d") val blocks7d: Long = 0,
    @SerialName("last_block_height") val lastBlockHeight: Long? = null,
    @SerialName("last_block_at") val lastBlockAt: Long? = null,
) {
    val quietFor: Long?
        get() = listOfNotNull(lastSeen, lastCheckin, lastBlockAt).maxOrNull()?.let { maxOf(0L, now - it) }

    val canTellOffline: Boolean
        get() = listening && watchingSince > 0 && now - watchingSince >= NodeWatch.OFFLINE_AFTER
}

object NodeWatch {
    const val ONLINE_WITHIN = 600L
    const val OFFLINE_AFTER = 1_800L
    const val SOURCES = 5
    private const val WITNESSES = 2

    enum class Verdict { ONLINE, OFFLINE, UNKNOWN }

    data class Summary(
        val quietFor: Long?,
        val version: String?,
        val blocks24h: Long,
        val blocks7d: Long,
        val lastBlockHeight: Long?,
        val lastBlockAgo: Long?,
        val verdict: Verdict,
    ) {
        val online: Boolean get() = quietFor != null && quietFor < ONLINE_WITHIN
        val known: Boolean get() = quietFor != null || blocks7d > 0
    }

    @Serializable
    data class Book(val lastOnline: Long = 0, val alerted: Boolean = false)

    fun summary(answers: List<NodeSighting>): Summary? {
        if (answers.isEmpty()) return null
        val quiet = answers.mapNotNull { it.quietFor }.minOrNull()
        val blocks = answers.maxWith(compareBy({ it.lastBlockHeight ?: 0L }, { it.blocks7d }))
        val verdict = when {
            quiet != null && quiet < OFFLINE_AFTER -> Verdict.ONLINE
            answers.count { it.canTellOffline } >= WITNESSES -> Verdict.OFFLINE
            else -> Verdict.UNKNOWN
        }
        return Summary(
            quietFor = quiet,
            version = answers.filter { it.version != null }.maxByOrNull { it.lastSeen ?: 0L }?.version,
            blocks24h = blocks.blocks24h,
            blocks7d = blocks.blocks7d,
            lastBlockHeight = blocks.lastBlockHeight,
            lastBlockAgo = blocks.lastBlockAt?.let { maxOf(0L, blocks.now - it) },
            verdict = verdict,
        )
    }

    fun note(book: Book, summary: Summary, now: Long): Pair<Book, Boolean> = when (summary.verdict) {
        Verdict.ONLINE -> Book(now - (summary.quietFor ?: 0L), false) to false
        Verdict.OFFLINE -> if (book.lastOnline > 0 && !book.alerted) book.copy(alerted = true) to true else book to false
        Verdict.UNKNOWN -> book to false
    }
}

suspend fun GatewayClient.nodeStatus(address: String): NodeSighting =
    call("node.status", buildJsonObject { put("address", address) })

suspend fun askNodeStatus(clients: List<GatewayClient>, address: String): NodeWatch.Summary? = coroutineScope {
    val answers = clients.take(NodeWatch.SOURCES).map { c -> async { runCatching { c.nodeStatus(address) }.getOrNull() } }
    NodeWatch.summary(answers.mapNotNull { it.await() }.filter { it.address == address })
}
