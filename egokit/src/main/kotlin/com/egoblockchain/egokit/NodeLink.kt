package com.egoblockchain.egokit

import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.Transient
import kotlinx.serialization.builtins.ListSerializer
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import kotlinx.serialization.KSerializer
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import java.io.File
import java.net.URLEncoder
import java.security.MessageDigest

object Service {
    const val BASE = "https://pay.egoblockchain.com"

    open class Failure(message: String) : Exception(message)

    class Offline(message: String) : Failure(message)

    fun query(vararg pairs: Pair<String, String>): String =
        pairs.joinToString("&") { (k, v) -> URLEncoder.encode(k, "UTF-8") + "=" + URLEncoder.encode(v, "UTF-8") }

    suspend fun request(method: String, path: String, body: JsonElement? = null, offline: String = "No connection to the game server."): ByteArray {
        val builder = Request.Builder().url(BASE + path)
        if (body != null) {
            builder.method(method, body.toString().toRequestBody("application/json".toMediaType()))
        } else {
            builder.method(method, null)
        }
        return try {
            Http.shared.newCall(builder.build()).await().use { it.body?.bytes() ?: ByteArray(0) }
        } catch (e: Exception) {
            throw Offline(offline)
        }
    }

    fun <T> decode(data: ByteArray, serializer: KSerializer<T>, bad: String = "The game server sent an answer the app doesn't understand."): T {
        val text = data.decodeToString()
        val obj = runCatching { egoJson.parseToJsonElement(text) as? JsonObject }.getOrNull()
        val error = obj?.get("error")
        if (error is JsonPrimitive && error.isString) throw Failure(error.content)
        return runCatching { egoJson.decodeFromString(serializer, text) }.getOrElse { throw Failure(bad) }
    }
}

internal fun sha256(data: ByteArray): ByteArray = MessageDigest.getInstance("SHA-256").digest(data)

object NodeLink {
    const val LEVEL_RULES = "nodelink/v2"
    const val MAX_LEVELS = 5000
    const val LEVELS_AHEAD = 5

    @Serializable
    data class Level(val id: Int, val w: Int, val h: Int, val hub: Int, val tiles: List<Int>, val par: Int)

    @Serializable
    data class Score(val points: Int, val stars: Int, val taps: Int)

    @Serializable
    data class Payout(
        val day: Int,
        val level: Int? = null,
        val game: String? = null,
        val points: Int,
        val uegoc: Long,
        val status: String,
        val hash: String? = null,
    ) {
        val id: String get() = "$day-${game ?: ""}-${level ?: -1}-$points-$uegoc-${hash ?: status}"
        val isHop: Boolean get() = game == "hop"
    }

    @Serializable
    data class Granted(val uegoc: Long, val status: String)

    @Serializable
    data class Start(@SerialName("cap_uegoc") val capUegoc: Long, @SerialName("left_uegoc") val leftUegoc: Long)

    @Serializable
    data class Me(
        val address: String,
        val rank: Int? = null,
        val points: Int,
        val streak: Int,
        @SerialName("bonus_pct") val bonusPct: Int,
        @SerialName("est_uegoc") val estUegoc: Long,
        @SerialName("earned_uegoc") val earnedUegoc: Long? = null,
        @SerialName("cap_left_uegoc") val capLeftUegoc: Long? = null,
        val levels: Map<String, Score> = emptyMap(),
        val history: List<Payout> = emptyList(),
        @SerialName("cap_uegoc") val capUegoc: Long? = null,
        @SerialName("hold_until") val holdUntil: Long? = null,
        val held: Boolean? = null,
        @SerialName("waiting_uegoc") val waitingUegoc: Long? = null,
        val start: Start? = null,
        val reached: Int? = null,
    ) {
        val earned: Long get() = earnedUegoc ?: estUegoc
    }

    @Serializable
    data class Day(
        val net: String,
        val open: Boolean,
        val day: Int,
        @SerialName("ends_at") val endsAt: Long,
        @SerialName("pot_uegoc") val potUegoc: Long,
        @SerialName("cap_uegoc") val capUegoc: Long,
        @SerialName("min_balance_uegoc") val minBalanceUegoc: Long,
        val players: Int,
        @SerialName("total_points") val totalPoints: Int,
        @SerialName("levels") val givenLevels: List<Level>? = null,
        val me: Me? = null,
        val mode: String? = null,
        @SerialName("left_uegoc") val leftUegoc: Long? = null,
        @SerialName("points_per_egoc") val pointsPerEgoc: Int? = null,
        @SerialName("level_rules") val levelRules: String? = null,
        @SerialName("level_count") val levelCount: Int? = null,
        @SerialName("paid_uegoc") val paidUegoc: Long? = null,
        @SerialName("ceiling_uegoc") val ceilingUegoc: Long? = null,
    ) {
        @Transient
        val levels: List<Level> = givenLevels
            ?: if (levelRules == LEVEL_RULES) levels(net, day, levelCount ?: 10) else emptyList()

        val instant: Boolean get() = mode == "instant"
        val noPot: Boolean get() = potUegoc == 0L
        val holdUntil: Long? get() = me?.holdUntil
        val dailyCap: Long get() = me?.capUegoc ?: capUegoc
        val needsBoards: Boolean get() = levels.isEmpty() && (levelCount ?: 0) > 0

        fun reaching(level: Int, last: Day? = null): Day {
            val need = minOf(level + LEVELS_AHEAD, MAX_LEVELS)
            if (levelRules != LEVEL_RULES || levels.size >= need) return this
            val same = last != null && last.net == net && last.day == day && last.levelRules == levelRules && last.levels.size > levels.size
            val have = if (same) last!!.levels else levels
            return copy(givenLevels = have + (have.size until need).map { level(net, day, it) })
        }

        companion object {
            fun starting(net: EgoChain, now: Long): Day {
                val day = now / 86_400
                return Day(
                    net = net.key, open = true, day = day.toInt(), endsAt = (day + 1) * 86_400,
                    potUegoc = 0, capUegoc = 50_000_000, minBalanceUegoc = 100_000_000, players = 0, totalPoints = 0,
                    pointsPerEgoc = 100, levelRules = LEVEL_RULES, levelCount = LEVELS_AHEAD,
                )
            }
        }
    }

    @Serializable
    data class Solve(
        val solved: Boolean,
        val taps: Int,
        val stars: Int,
        val points: Int,
        val improved: Boolean,
        val me: Me,
        val payout: Granted? = null,
        val coins: String? = null,
    )

    @Serializable
    data class Ranked(val address: String, val points: Int, val uegoc: Long? = null)

    @Serializable
    data class Top(val day: Int, val top: List<Ranked>)

    @Serializable
    data class HopRun(val run: String, val seed: String, val paying: Boolean? = null) {
        val seedValue: ULong? get() = seed.toULongOrNull()
    }

    @Serializable
    data class HopPlace(val rank: Int, val metres: Int)

    @Serializable
    data class HopRanks(val today: HopPlace? = null, val ever: HopPlace? = null)

    @Serializable
    data class HopResult(
        val metres: Int,
        val points: Int,
        val paying: Boolean? = null,
        val payout: Granted? = null,
        val coins: String? = null,
        val rank: HopRanks? = null,
        val me: Me,
    )

    @Serializable
    data class HopRanked(val address: String, val metres: Int, val runs: Int? = null)

    @Serializable
    data class HopTop(
        val day: Int,
        val today: List<HopRanked>,
        val ever: List<HopRanked>,
        val me: HopRanks? = null,
        @SerialName("players_today") val playersToday: Int? = null,
        @SerialName("players_ever") val playersEver: Int? = null,
    )

    fun short(address: String): String = if (address.length > 14) "${address.take(6)}...${address.takeLast(5)}" else address

    private val dirBit = intArrayOf(1, 2, 4, 8)
    private val dirDx = intArrayOf(0, 1, 0, -1)
    private val dirDy = intArrayOf(-1, 0, 1, 0)
    private val dirBack = intArrayOf(4, 8, 1, 2)

    fun rotate(m: Int): Int = ((m shl 1) or (m shr 3)) and 15

    fun turned(m: Int, turns: Int): Int {
        var x = m
        repeat(((turns % 4) + 4) % 4) { x = rotate(x) }
        return x
    }

    fun degree(m: Int): Int = (m and 1) + ((m shr 1) and 1) + ((m shr 2) and 1) + ((m shr 3) and 1)

    fun bit(d: Int) = dirBit[d]

    fun back(d: Int) = dirBack[d]

    fun neighbor(i: Int, d: Int, w: Int, h: Int): Int? {
        val x = i % w + dirDx[d]
        val y = i / w + dirDy[d]
        return if (x in 0 until w && y in 0 until h) y * w + x else null
    }

    fun distances(tiles: List<Int>, w: Int, h: Int, hub: Int): IntArray {
        val dist = IntArray(tiles.size) { -1 }
        if (hub < 0 || hub >= tiles.size) return dist
        dist[hub] = 0
        val queue = ArrayList<Int>()
        queue.add(hub)
        var q = 0
        while (q < queue.size) {
            val i = queue[q++]
            for (d in 0 until 4) {
                if (tiles[i] and dirBit[d] == 0) continue
                val j = neighbor(i, d, w, h) ?: continue
                if (dist[j] >= 0 || tiles[j] and dirBack[d] == 0) continue
                dist[j] = dist[i] + 1
                queue.add(j)
            }
        }
        return dist
    }

    fun solved(tiles: List<Int>, w: Int, h: Int, hub: Int): Boolean {
        for (i in tiles.indices) {
            for (d in 0 until 4) {
                if (tiles[i] and dirBit[d] == 0) continue
                val j = neighbor(i, d, w, h) ?: return false
                if (tiles[j] and dirBack[d] == 0) return false
            }
        }
        return distances(tiles, w, h, hub).all { it >= 0 }
    }

    fun replay(level: Level, moves: List<Int>): Boolean {
        val tiles = level.tiles.toMutableList()
        for (i in moves) {
            if (i !in tiles.indices) return false
            tiles[i] = rotate(tiles[i])
        }
        return solved(tiles, level.w, level.h, level.hub)
    }

    fun starLimits(par: Int): Pair<Int, Int> = (par + maxOf(4, (par + 1) / 2)) to (par + maxOf(8, par))

    fun stars(taps: Int, par: Int): Int {
        val (three, two) = starLimits(par)
        return when {
            taps <= three -> 3
            taps <= two -> 2
            else -> 1
        }
    }

    fun points(level: Level, stars: Int, bonusPct: Int): Int {
        val factor = doubleArrayOf(0.0, 1.0, 1.2, 1.5)[stars.coerceIn(0, 3)]
        return Math.round(10 * level.tiles.size.toDouble() * factor * (100 + bonusPct).toDouble() / 100).toInt()
    }

    private val sizes = listOf(4 to 4, 5 to 5, 5 to 5, 5 to 6, 6 to 6, 6 to 7, 6 to 8, 7 to 8, 7 to 8, 7 to 9)
    private val moreSizes = listOf(6 to 8, 7 to 8, 6 to 7, 7 to 9, 7 to 8, 6 to 8, 7 to 9)

    fun size(i: Int): Pair<Int, Int> = if (i < sizes.size) sizes[i] else moreSizes[(i - sizes.size) % moreSizes.size]

    private class LevelRand(private val label: String) {
        private var counter = 0
        private var block = ByteArray(0)
        private var at = 0

        fun below(n: Int): Int {
            if (at + 4 > block.size) {
                block = sha256("$label/$counter".toByteArray())
                counter += 1
                at = 0
            }
            val v = (block[at].toLong() and 0xff) or
                ((block[at + 1].toLong() and 0xff) shl 8) or
                ((block[at + 2].toLong() and 0xff) shl 16) or
                ((block[at + 3].toLong() and 0xff) shl 24)
            at += 4
            return (v % n).toInt()
        }
    }

    private fun tapsBetween(from: Int, to: Int): Int {
        var m = from
        for (k in 0 until 4) {
            if (m == to) return k
            m = rotate(m)
        }
        return 0
    }

    fun level(net: String, day: Int, index: Int): Level {
        val (w, h) = size(index)
        val rand = LevelRand("ego/nodelink/v2/$net/$day/$index")
        val n = w * h
        val hub = (h / 2) * w + w / 2
        val answer = IntArray(n)
        val inTree = BooleanArray(n)
        inTree[hub] = true
        var frontier = ArrayList<Pair<Int, Int>>()
        for (d in 0 until 4) {
            val t = neighbor(hub, d, w, h)
            if (t != null && !inTree[t]) frontier.add(hub to d)
        }
        for (step in 1 until n) {
            frontier = ArrayList(frontier.filter { (c, d) ->
                val t = neighbor(c, d, w, h) ?: return@filter false
                !inTree[t]
            })
            val low = frontier.filter { degree(answer[it.first]) < 3 }
            val pool = if (low.isEmpty()) frontier else low
            val (c, d) = pool[rand.below(pool.size)]
            val t = neighbor(c, d, w, h) ?: continue
            answer[c] = answer[c] or dirBit[d]
            answer[t] = answer[t] or dirBack[d]
            inTree[t] = true
            for (e in 0 until 4) {
                val u = neighbor(t, e, w, h)
                if (u != null && !inTree[u]) frontier.add(t to e)
            }
        }
        var tiles: List<Int>
        do {
            tiles = answer.map { m ->
                var x = m
                repeat(rand.below(4)) { x = rotate(x) }
                x
            }
        } while (solved(tiles, w, h, hub))
        var par = 0
        for (k in tiles.indices) par += tapsBetween(tiles[k], answer[k])
        return Level(index, w, h, hub, tiles, par)
    }

    fun levels(net: String, day: Int, count: Int): List<Level> = (0 until count.coerceIn(0, MAX_LEVELS)).map { level(net, day, it) }

    fun reached(me: Me?, stored: Int): Int {
        val today = me?.levels?.keys?.mapNotNull { it.toIntOrNull() } ?: emptyList()
        val paid = me?.history?.filter { !it.isHop }?.mapNotNull { it.level } ?: emptyList()
        val next = ((today + paid).maxOrNull() ?: -1) + 1
        return maxOf(stored, next, me?.reached ?: 0).coerceIn(0, MAX_LEVELS - 1)
    }

    suspend fun day(net: EgoChain, address: String): Day {
        val lite = dayAnswer(net, address, true)
        if (!lite.needsBoards) return lite
        return dayAnswer(net, address, false)
    }

    private suspend fun dayAnswer(net: EgoChain, address: String, lite: Boolean): Day {
        val q = Service.query("net" to net.key, "address" to address, "lite" to if (lite) "1" else "0")
        return Service.decode(Service.request("GET", "/game/day?$q"), Day.serializer())
    }

    suspend fun solve(net: EgoChain, address: String, day: Int, level: Int, moves: List<Int>): Solve {
        val body = buildJsonObject {
            put("net", net.key)
            put("address", address)
            put("day", day)
            put("level", level)
            put("moves", JsonArray(moves.map { JsonPrimitive(it) }))
        }
        return Service.decode(Service.request("POST", "/game/solve", body), Solve.serializer())
    }

    suspend fun hopTop(net: EgoChain, address: String): HopTop {
        val q = Service.query("net" to net.key, "address" to address)
        return Service.decode(Service.request("GET", "/game/hop/top?$q"), HopTop.serializer())
    }

    suspend fun hopStart(net: EgoChain, address: String): HopRun {
        val body = buildJsonObject {
            put("net", net.key)
            put("address", address)
        }
        return Service.decode(Service.request("POST", "/game/hop/start", body), HopRun.serializer())
    }

    suspend fun hopFinish(net: EgoChain, address: String, run: String, inputs: HopInputs): HopResult {
        val body = buildJsonObject {
            put("net", net.key)
            put("address", address)
            put("run", run)
            put("packed", inputs.packed)
        }
        return Service.decode(Service.request("POST", "/game/hop/finish", body), HopResult.serializer())
    }

    suspend fun top(net: EgoChain): Top = Service.decode(Service.request("GET", "/game/top?net=${net.key}"), Top.serializer())
}

class NodeLinkPending(private val file: File) {
    @Serializable
    data class Item(val net: String, val day: Int, val level: Int, val moves: List<Int>, val address: String? = null) {
        internal fun sameWin(o: Item) = net == o.net && day == o.day && level == o.level && address == o.address
    }

    companion object {
        fun keeps(error: Exception): Boolean {
            if (error is Service.Offline || error !is Service.Failure) return true
            val why = error.message ?: return false
            return why.startsWith("Too fast") || why.startsWith("The game server sent")
        }
    }

    private val serializer = ListSerializer(Item.serializer())

    @Synchronized
    fun all(): List<Item> = read()

    @Synchronized
    fun add(item: Item) = write((read().filterNot { it.sameWin(item) } + item).takeLast(200))

    @Synchronized
    fun remove(item: Item) = write(read().filter { it != item })

    private fun read(): List<Item> = runCatching { egoJson.decodeFromString(serializer, file.readText()) }.getOrDefault(emptyList())

    private fun write(items: List<Item>) {
        runCatching {
            file.parentFile?.mkdirs()
            val tmp = File(file.path + ".tmp")
            tmp.writeSyncedText(egoJson.encodeToString(serializer, items))
            if (!tmp.renameTo(file)) {
                file.delete()
                tmp.renameTo(file)
            }
        }
    }
}
