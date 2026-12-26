package com.egoblockchain.egokit

import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import java.util.Base64

object GameChain {
    const val TX_TYPE = "game_claim"
    const val NODE_LINK = "nodelink"
    const val HOP = "hop"
    private const val MEMO_DOMAIN = "ego/game-claim/v1:"

    fun poolAddress(net: EgoChain = EgoNetwork.current): String = net.prefix + "gamepool" + "0".repeat(32)

    fun memo(body: String): String = "game:" + Blake3.hex((MEMO_DOMAIN + body).toByteArray()).take(32)

    fun nodeLinkBody(day: Int, level: Int, moves: List<Int>): String {
        val bytes = ByteArray(moves.size) { moves[it].coerceIn(0, 255).toByte() }
        return "{\"game\":\"$NODE_LINK\",\"day\":$day,\"level\":$level,\"moves\":\"${Base64.getEncoder().encodeToString(bytes)}\"}"
    }

    fun hopBody(day: Int, from: Long, packed: String): String =
        "{\"game\":\"$HOP\",\"day\":$day,\"from\":$from,\"packed\":\"$packed\"}"

    fun claim(
        key: EgoKey, body: String, nonce: Long, fee: Long, version: Int = 3,
        timestamp: Long = System.currentTimeMillis() / 1000,
    ): SignedTransaction =
        Transactions.sign(key, poolAddress(), 0, nonce, fee, memo(body), TX_TYPE, timestamp, maxOf(3, version)).copy(callArgs = body)

    fun hopSeed(net: EgoChain, address: String, blockHash: String): ULong {
        val d = sha256("ego/blockhop/v1/${net.key}/$address/$blockHash".toByteArray())
        var v = 0uL
        for (i in 0 until 8) v = v or ((d[i].toULong() and 0xffuL) shl (8 * i))
        return v
    }

    fun run(height: Long, seed: ULong): String = "chain:$height:$seed"

    fun heightOfRun(run: String): Long? {
        val parts = run.split(":")
        if (parts.size != 3 || parts[0] != "chain") return null
        return parts[1].toLongOrNull()
    }

    fun spareUsable(spare: String, lastRun: String?, ageMs: Long): Boolean =
        follows(spare, lastRun) && ageMs in 0 until (if (heightOfRun(spare) != null) 120_000L else 3_600_000L)

    fun follows(run: String, lastRun: String?): Boolean {
        if (lastRun == null) return true
        val from = heightOfRun(run)
        val last = heightOfRun(lastRun)
        return if (from != null && last != null) from > last else run != lastRun
    }

    suspend fun nextRun(
        lastRun: String?,
        tries: Int = 15,
        pause: suspend () -> Unit,
        fetch: suspend () -> NodeLink.HopRun,
    ): NodeLink.HopRun? {
        repeat(tries) { i ->
            if (i > 0) pause()
            val run = fetch()
            if (follows(run.run, lastRun)) return run
        }
        return null
    }

    fun seedOfRun(run: String): ULong? {
        val parts = run.split(":")
        if (parts.size != 3 || parts[0] != "chain") return null
        return parts[2].toULongOrNull()
    }

    fun hopRun(block: SeedBlock, net: EgoChain, address: String): NodeLink.HopRun {
        val seed = hopSeed(net, address, block.hash)
        return NodeLink.HopRun(run(block.height, seed), seed.toString(), true)
    }

    @Serializable
    data class SeedBlock(val height: Long, val hash: String, val ts: Long)

    @Serializable
    data class View(
        val on: Boolean,
        val day: Int,
        val pool: String,
        @SerialName("pool_uegoc") val poolUegoc: Long,
        @SerialName("min_payout_uegoc") val minPayoutUegoc: Long,
        val seed: SeedBlock? = null,
        @SerialName("day_info") val dayInfo: NodeLink.Day,
        @SerialName("top_info") val topInfo: NodeLink.Top,
        @SerialName("hop_top_info") val hopTopInfo: NodeLink.HopTop,
    )

    data class Outcome(val improved: Boolean, val payout: Long, val coins: String?, val me: NodeLink.Me)

    fun project(view: View, level: Int?, points: Int, stars: Int, taps: Int, balance: Long?): Outcome {
        val day = view.dayInfo
        val me = day.me ?: NodeLink.Me("", null, 0, 0, 0, 0, 0, day.capUegoc, emptyMap(), emptyList())
        val levels = me.levels.toMutableMap()
        var total = me.points
        var improved = true
        if (level != null) {
            val prior = levels[level.toString()]
            improved = prior?.let { points > it.points } ?: true
            if (improved) {
                total += points - (prior?.points ?: 0)
                levels[level.toString()] = NodeLink.Score(points, stars, taps)
            }
        } else {
            total += points
        }
        val owed = me.earned
        val perEgoc = maxOf(1, day.pointsPerEgoc ?: 100).toLong()
        val target = minOf(day.dailyCap, maxOf(0, total).toLong() * 1_000_000 / perEgoc)
        val left = minOf(day.leftUegoc ?: (if (day.noPot) view.poolUegoc else day.potUegoc), view.poolUegoc)
        val held = me.held != false
        val start = me.start
        val more = if (target > owed) target - owed else 0L
        val due = if (held) minOf(more + (me.waitingUegoc ?: 0L), left) else minOf(more, left, start?.leftUegoc ?: Long.MAX_VALUE)
        val rich = balance?.let { it >= day.minBalanceUegoc } ?: true
        val pays = due >= view.minPayoutUegoc && (if (held) rich else start != null)
        val waits = !pays && !held && start == null && rich
        val coins = when {
            pays -> null
            waits -> "holding"
            owed >= day.dailyCap -> "cap_reached"
            left < view.minPayoutUegoc -> if (!day.noPot) "pot_empty" else if (view.poolUegoc < view.minPayoutUegoc) "pool_empty" else "day_limit"
            !rich -> "low_balance"
            else -> null
        }
        val earned = owed + if (pays || waits) more else 0L
        val next = NodeLink.Me(
            me.address, me.rank, total, me.streak, me.bonusPct, earned, earned,
            if (day.dailyCap > earned) day.dailyCap - earned else 0L, levels, me.history,
            me.capUegoc, me.holdUntil, me.held, if (pays && held) 0L else me.waitingUegoc,
            if (pays && !held && start != null) start.copy(leftUegoc = start.leftUegoc - due) else start,
            me.reached,
        )
        return Outcome(improved, if (pays) due else 0L, coins, next)
    }

    fun solve(view: View, level: NodeLink.Level, moves: List<Int>, balance: Long?, status: String = "sent"): NodeLink.Solve {
        val stars = NodeLink.stars(moves.size, level.par)
        val points = NodeLink.points(level, stars, view.dayInfo.me?.bonusPct ?: 0)
        val o = project(view, level.id, points, stars, moves.size, balance)
        return NodeLink.Solve(
            true, moves.size, stars, points, o.improved, o.me,
            if (o.payout > 0) NodeLink.Granted(o.payout, status) else null, o.coins,
        )
    }

    fun hopResult(view: View, metres: Int, balance: Long?): NodeLink.HopResult {
        val o = project(view, null, metres, 0, 0, balance)
        return NodeLink.HopResult(
            metres, metres, true, if (o.payout > 0) NodeLink.Granted(o.payout, "sent") else null,
            o.coins, view.hopTopInfo.me, o.me,
        )
    }
}

suspend fun GatewayClient.gameView(address: String): GameChain.View =
    call("game.view", buildJsonObject { put("address", address) })
