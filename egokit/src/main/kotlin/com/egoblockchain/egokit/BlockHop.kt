package com.egoblockchain.egokit

import java.util.Base64
import kotlin.math.abs
import kotlin.math.floor

class BlockHop(seed: ULong) {
    companion object {
        const val TICK_RATE = 120
        const val DT = 1.0 / 120.0
        const val WIDTH = 360.0
        const val BALL_RADIUS = 11.0
        const val GRAVITY = 1_900.0
        const val BOUNCE_SPEED = 940.0
        const val MAX_SPEED_X = 470.0
        const val BLOCK_HEIGHT = 12.0
        const val BAR_HEIGHT = 6.0
        const val GRACE_TICKS = 180
        const val MAX_LAG = 620.0
        const val FALL_DEPTH = 320.0
        const val UNITS_PER_METRE = 30.0
        const val FADE_TICKS = 54
        const val SHIELD_TICKS = 720
        const val STAR_RADIUS = 13.0
        const val MAX_RISE = 110.0
        private const val DRIFT = 0.9591894571091382
        private const val FOLLOW = 10.0 / 120.0

        fun fallOf(y: Double, floor: Double, landed: Double): Fall {
            val missed = y < landed - BALL_RADIUS - 60
            return when {
                y >= floor - BALL_RADIUS -> Fall.MISSED
                missed -> Fall.MISSED_INTO_LINE
                else -> Fall.LINE
            }
        }

        fun metres(climbed: Double): Int = if (climbed <= 0) 0 else floor(climbed / UNITS_PER_METRE).toInt()

        fun difficulty(height: Double): Double = minOf(1.0, maxOf(0.0, height) / 6_000)

        fun riseSpeed(height: Double): Double = minOf(MAX_RISE, 40 + maxOf(0.0, height) * 0.01)
    }

    enum class Kind { PLAIN, MOVING, CRUMBLING }

    data class Spikes(val lower: Double, val upper: Double)

    data class Block(
        val id: Int,
        var x: Double,
        val y: Double,
        val w: Double,
        val kind: Kind,
        var vx: Double,
        val spikes: Spikes?,
        var fading: Int? = null,
    ) {
        val left: Double get() = x - w / 2
        val right: Double get() = x + w / 2
    }

    data class Bar(val id: Int, val x0: Double, val x1: Double, val y: Double, var fading: Int? = null)

    data class Star(val id: Int, val x: Double, val y: Double)

    enum class Death { FELL, SPIKES, BAR }

    sealed class Event {
        data object Bounce : Event()
        data object Crumble : Event()
        data object Star : Event()
        data object ShieldHit : Event()
        data class Died(val death: Death) : Event()
    }

    var x: Double
        internal set
    var y: Double
        internal set
    var vx = 0.0
        internal set
    var vy = BOUNCE_SPEED
        internal set
    var blocks = ArrayList<Block>()
        internal set
    var bars = ArrayList<Bar>()
        internal set
    var stars = ArrayList<Star>()
        internal set
    var floor = -80.0
        private set
    var best: Double
        private set
    var landed: Double
        private set
    var ticks = 0
        private set
    var shieldUntil = 0
        private set
    var death: Death? = null
        private set

    val alive: Boolean get() = death == null
    val shielded: Boolean get() = ticks < shieldUntil
    val shieldLeft: Double get() = maxOf(0, shieldUntil - ticks).toDouble() / TICK_RATE
    val time: Double get() = ticks.toDouble() / TICK_RATE

    private val start: Double
    private val rng = SplitMix64(seed)
    private var frontier: Double
    private var nextId = 0
    private var lastBlock: Block?
    private var lastStar = Double.NEGATIVE_INFINITY

    init {
        val first = Block(0, WIDTH / 2, 40.0, 150.0, Kind.PLAIN, 0.0, null)
        nextId = 1
        blocks.add(first)
        lastBlock = first
        frontier = first.y
        x = first.x
        y = first.y + BALL_RADIUS
        start = y
        best = y
        landed = y
        generate(best + 1_500)
    }

    val metres: Int get() = metres(landed - start)

    enum class Fall { LINE, MISSED_INTO_LINE, MISSED }

    val fall: Fall get() = fallOf(y, floor, landed)

    fun tick(target: Int?): List<Event> {
        if (!alive) return emptyList()
        val r = BALL_RADIUS
        val dt = DT
        val events = ArrayList<Event>()

        for (b in blocks) {
            if (b.kind != Kind.MOVING) continue
            b.x = b.x + b.vx * dt
            if (b.x - b.w / 2 < 0) {
                b.x = b.w / 2
                b.vx = abs(b.vx)
            }
            if (b.x + b.w / 2 > WIDTH) {
                b.x = WIDTH - b.w / 2
                b.vx = -abs(b.vx)
            }
        }

        if (target != null) {
            val t = maxOf(0, minOf(WIDTH.toInt(), target)).toDouble()
            val wanted = maxOf(-MAX_SPEED_X, minOf(MAX_SPEED_X, (t - x) * 6))
            vx = vx + (wanted - vx) * FOLLOW
        } else {
            vx = vx * DRIFT
        }
        x = x + vx * dt
        if (x < r) {
            x = r
            vx = 0.0
        }
        if (x > WIDTH - r) {
            x = WIDTH - r
            vx = 0.0
        }

        val before = y - r
        vy = vy - GRAVITY * dt
        y = y + vy * dt
        val after = y - r

        if (vy < 0) {
            val i = blocks.indexOfFirst { it.fading == null && before >= it.y && after <= it.y && abs(x - it.x) <= it.w / 2 + r * 0.5 }
            if (i >= 0) {
                val b = blocks[i]
                var smashed = false
                val spikes = b.spikes
                if (spikes != null) {
                    val at = x - (b.x - b.w / 2)
                    if (at >= spikes.lower - r * 0.4 && at <= spikes.upper + r * 0.4) {
                        if (shielded) events.add(Event.ShieldHit) else smashed = true
                    }
                }
                if (smashed) {
                    death = Death.SPIKES
                    events.add(Event.Died(Death.SPIKES))
                    ticks += 1
                    return events
                }
                y = b.y + r
                vy = BOUNCE_SPEED
                landed = maxOf(landed, y)
                events.add(Event.Bounce)
                if (b.kind == Kind.CRUMBLING) {
                    b.fading = ticks
                    events.add(Event.Crumble)
                }
                for (o in blocks) if (o.y < b.y - 1 && o.fading == null) o.fading = ticks
                for (o in bars) if (o.y < b.y && o.fading == null) o.fading = ticks
            }
        }

        for (bar in bars) {
            if (bar.fading != null || !hits(bar)) continue
            if (shielded) {
                bar.fading = ticks
                events.add(Event.ShieldHit)
            } else {
                death = Death.BAR
                events.add(Event.Died(Death.BAR))
                ticks += 1
                return events
            }
        }

        val si = stars.indexOfFirst { s ->
            val dx = s.x - x
            val dy = s.y - y
            dx * dx + dy * dy < (r + STAR_RADIUS) * (r + STAR_RADIUS)
        }
        if (si >= 0) {
            stars.removeAt(si)
            shieldUntil = maxOf(shieldUntil, ticks) + SHIELD_TICKS
            events.add(Event.Star)
        }

        best = maxOf(best, y)
        if (ticks >= GRACE_TICKS) {
            floor = floor + riseSpeed(best - start) * dt
        }
        floor = maxOf(floor, best - MAX_LAG)

        val gone = ticks - FADE_TICKS
        blocks.removeAll { it.y < floor - 20 || (it.fading?.let { f -> f < gone } ?: false) }
        bars.removeAll { it.y < floor - 20 || (it.fading?.let { f -> f < gone } ?: false) }
        stars.removeAll { it.y < floor - 20 }

        if (y < floor - r || y < landed - FALL_DEPTH) {
            death = Death.FELL
            events.add(Event.Died(Death.FELL))
            ticks += 1
            return events
        }
        generate(best + 1_500)
        ticks += 1
        return events
    }

    internal fun shield(n: Int) {
        shieldUntil = maxOf(shieldUntil, ticks) + n
    }

    private fun hits(bar: Bar): Boolean {
        val r = BALL_RADIUS
        val nx = maxOf(bar.x0, minOf(bar.x1, x))
        val ny = maxOf(bar.y - BAR_HEIGHT / 2, minOf(bar.y + BAR_HEIGHT / 2, y))
        val dx = x - nx
        val dy = y - ny
        return dx * dx + dy * dy < r * r * 0.8
    }

    internal fun generate(top: Double) {
        while (frontier < top) {
            val below = lastBlock
            val height = frontier - start
            val d = difficulty(height)
            val gap = rng.double(72 + 34 * d, 112 + 48 * d)
            val y = frontier + gap
            val w = maxOf(52.0, rng.double(66 - 14 * d, 108 - 26 * d))
            val x = rng.double(w / 2 + 4, WIDTH - w / 2 - 4)
            var kind = Kind.PLAIN
            val roll = rng.double(0.0, 1.0)
            if (height > 300 && roll < 0.08 + 0.27 * d) {
                kind = Kind.MOVING
            } else if (height > 1_200 && roll < 0.20 + 0.32 * d) {
                kind = Kind.CRUMBLING
            }
            var spikes: Spikes? = null
            if (height > 500 && w >= 70 && kind != Kind.CRUMBLING) {
                if (rng.double(0.0, 1.0) < 0.12 + 0.26 * d) {
                    val length = w * rng.double(0.3, 0.48)
                    spikes = if (rng.double(0.0, 1.0) < 0.5) Spikes(0.0, length) else Spikes(w - length, w)
                }
            }
            val sign = if (rng.double(0.0, 1.0) < 0.5) -1.0 else 1.0
            val speed = (40 + 90 * d) * sign
            val block = Block(nextId, x, y, w, kind, if (kind == Kind.MOVING) speed else 0.0, spikes)
            nextId += 1
            if (below != null && height > 900) {
                if (rng.double(0.0, 1.0) < 0.10 + 0.22 * d) {
                    addBar(below, block, gap)
                }
            }
            blocks.add(block)
            lastBlock = block
            frontier = y
            if (height > 400 && height - lastStar > 700) {
                if (rng.double(0.0, 1.0) < 0.09) {
                    stars.add(Star(nextId, x, y + 75))
                    nextId += 1
                    lastStar = height
                }
            }
        }
    }

    private fun addBar(low: Block, high: Block, gap: Double) {
        if (low.kind == Kind.MOVING || high.kind == Kind.MOVING) return
        val pad = BALL_RADIUS * 2 + 12
        var a = (low.x - low.w / 2 - pad) to (low.x + low.w / 2 + pad)
        var b = (high.x - high.w / 2 - pad) to (high.x + high.w / 2 + pad)
        if (b.first < a.first) {
            val t = a
            a = b
            b = t
        }
        val free = ArrayList<Pair<Double, Double>>()
        var cursor = 0.0
        for (span in listOf(a, b)) {
            if (span.first > cursor) free.add(cursor to span.first)
            cursor = maxOf(cursor, span.second)
        }
        if (cursor < WIDTH) free.add(cursor to WIDTH)
        var room: Pair<Double, Double>? = null
        for (f in free) {
            val cur = room
            if (cur == null || f.second - f.first > cur.second - cur.first) room = f
        }
        val chosen = room ?: return
        if (chosen.second - chosen.first < 70) return
        val length = minOf(chosen.second - chosen.first, rng.double(70.0, 150.0))
        val x0 = rng.double(chosen.first, chosen.second - length)
        bars.add(Bar(nextId, x0, x0 + length, low.y + gap * rng.double(0.4, 0.6)))
        nextId += 1
    }
}

class SplitMix64(seed: ULong) {
    private var state = seed

    fun next(): ULong {
        state += 0x9E3779B97F4A7C15uL
        var z = state
        z = (z xor (z shr 30)) * 0xBF58476D1CE4E5B9uL
        z = (z xor (z shr 27)) * 0x94D049BB133111EBuL
        return z xor (z shr 31)
    }

    fun double(low: Double, high: Double): Double {
        val unit = (next() shr 11).toDouble() / 9_007_199_254_740_992.0
        return low + (high - low) * unit
    }
}

class HopInputs {
    private val runList = ArrayList<IntArray>()
    var ticks = 0
        private set

    val runs: List<List<Int>> get() = runList.map { listOf(it[0], it[1]) }

    fun add(target: Int?) {
        val t = target ?: -1
        ticks += 1
        val last = runList.lastOrNull()
        if (last != null && last[0] == t) last[1] += 1 else runList.add(intArrayOf(t, 1))
    }

    val packed: String
        get() {
            val out = java.io.ByteArrayOutputStream()
            for (pair in runList) {
                val t = pair[0] + 1
                out.write(t and 0xff)
                out.write((t shr 8) and 0xff)
                var c = pair[1].toLong()
                while (c >= 0x80) {
                    out.write(((c and 0x7f) or 0x80).toInt())
                    c = c shr 7
                }
                out.write(c.toInt())
            }
            return Base64.getEncoder().encodeToString(out.toByteArray())
        }

    companion object {
        fun unpack(text: String): List<List<Int>>? {
            val b = runCatching { Base64.getDecoder().decode(text) }.getOrNull() ?: return null
            val out = ArrayList<List<Int>>()
            var i = 0
            while (i < b.size) {
                if (i + 2 >= b.size) return null
                val t = (b[i].toInt() and 0xff) or ((b[i + 1].toInt() and 0xff) shl 8)
                i += 2
                var c = 0
                var shift = 0
                while (true) {
                    if (i >= b.size || shift >= 35) return null
                    c = c or ((b[i].toInt() and 0x7f) shl shift)
                    i += 1
                    if (b[i - 1].toInt() and 0x80 == 0) break
                    shift += 7
                }
                out.add(listOf(t - 1, c))
            }
            return out
        }

        fun replay(seed: ULong, runs: List<List<Int>>): BlockHop {
            val g = BlockHop(seed)
            for (pair in runs) {
                if (pair.size != 2) continue
                repeat(maxOf(0, pair[1])) {
                    if (!g.alive) return g
                    g.tick(if (pair[0] < 0) null else pair[0])
                }
            }
            return g
        }
    }
}
