package com.egoblockchain.egokit

import java.io.File
import java.util.Base64
import kotlin.math.roundToInt
import kotlin.math.sqrt
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class BlockHopTest {
    @Test
    fun aFallSaysHowItHappened() {
        assertEquals(BlockHop.Fall.LINE, BlockHop.fallOf(y = 88.0, floor = 100.0, landed = 150.0))
        assertEquals(BlockHop.Fall.MISSED_INTO_LINE, BlockHop.fallOf(y = 88.0, floor = 100.0, landed = 160.0))
        assertEquals(BlockHop.Fall.MISSED, BlockHop.fallOf(y = 88.0, floor = 0.0, landed = 410.0))
    }

    @Test
    fun aSpareRunIsUsedOnlyWhileFreshAndNeverTwice() {
        assertTrue(GameChain.spareUsable("ab12", "cd34", 3_599_000))
        assertFalse(GameChain.spareUsable("ab12", "cd34", 3_600_000))
        assertTrue(GameChain.spareUsable("chain:9:5", "chain:8:4", 119_000))
        assertFalse(GameChain.spareUsable("chain:9:5", "chain:8:4", 120_000))
        assertFalse(GameChain.spareUsable("chain:9:5", "chain:9:5", 1_000))
    }

    @Test
    fun aChainRunStartsFromALaterBlockThanTheLastOne() {
        assertTrue(GameChain.follows("chain:9:5", null))
        assertFalse(GameChain.follows("chain:9:5", "chain:9:5"))
        assertFalse(GameChain.follows("chain:8:4", "chain:9:5"))
        assertTrue(GameChain.follows("chain:10:7", "chain:9:5"))
        assertTrue(GameChain.follows("chain:9:5", "ab12"))
        assertFalse(GameChain.follows("ab12", "ab12"))
        assertFalse(GameChain.spareUsable("chain:8:4", "chain:9:5", 1_000))
    }

    @Test
    fun theNextRunWaitsForANewBlockAndGivesUpWithoutOne() = kotlinx.coroutines.runBlocking {
        val heights = ArrayDeque(listOf(9L, 9L, 10L))
        var pauses = 0
        val run = GameChain.nextRun("chain:9:5", pause = { pauses += 1 }) {
            NodeLink.HopRun(GameChain.run(heights.removeFirst(), 7uL), "7", true)
        }
        assertEquals("chain:10:7", run?.run)
        assertEquals(2, pauses)
        var asked = 0
        val none = GameChain.nextRun("chain:9:5", pause = {}) {
            asked += 1
            NodeLink.HopRun("chain:9:5", "5", true)
        }
        assertNull(none)
        assertEquals(15, asked)
    }

    private fun world(seed: ULong, top: Double = 20_000.0): BlockHop = BlockHop(seed).also { it.generate(top) }

    companion object {
        fun bot(g: BlockHop): Int? =
            g.blocks.filter { it.fading == null && it.y > g.landed - BlockHop.BALL_RADIUS + 1 && it.spikes == null }
                .minByOrNull { it.y }?.let { Math.round(it.x).toInt() }

        fun botRun(seed: ULong, limit: Int = 120 * 90): Pair<BlockHop, HopInputs> {
            val g = BlockHop(seed)
            val inputs = HopInputs()
            while (g.alive && g.ticks < limit) {
                val t = bot(g)
                inputs.add(t)
                g.tick(t)
            }
            return g to inputs
        }
    }

    @Test
    fun theSameSeedBuildsTheSameClimb() {
        assertEquals(world(7u).blocks, world(7u).blocks)
        assertEquals(world(7u).bars, world(7u).bars)
        assertNotEquals(world(7u).blocks, world(8u).blocks)
    }

    @Test
    fun everyBlockCanBeReachedFromTheOneBelow() {
        val jump = BlockHop.BOUNCE_SPEED * BlockHop.BOUNCE_SPEED / (2 * BlockHop.GRAVITY)
        for (seed in 1uL..20uL) {
            val ys = world(seed).blocks.map { it.y }
            for ((a, b) in ys.zipWithNext()) assertTrue(b - a < jump - 30, "seed $seed")
        }
    }

    @Test
    fun blocksStayInsideTheWorld() {
        for (seed in 1uL..20uL) {
            for (b in world(seed).blocks) {
                assertTrue(b.left >= 0)
                assertTrue(b.right <= BlockHop.WIDTH)
            }
        }
    }

    @Test
    fun spikesLeaveHalfOfTheBlockSafe() {
        var spiked = 0
        for (seed in 1uL..20uL) {
            for (b in world(seed).blocks) {
                val s = b.spikes ?: continue
                spiked += 1
                assertTrue(s.upper - s.lower <= b.w * 0.5)
                assertTrue(s.lower == 0.0 || s.upper == b.w)
            }
        }
        assertTrue(spiked > 0)
    }

    @Test
    fun barsNeverCoverTheWayBetweenTheirBlocks() {
        var bars = 0
        for (seed in 1uL..20uL) {
            val g = world(seed)
            val blocks = g.blocks.sortedBy { it.y }
            for (bar in g.bars) {
                bars += 1
                val low = blocks.lastOrNull { it.y < bar.y }
                val high = blocks.firstOrNull { it.y > bar.y }
                assertNotNull(low)
                assertNotNull(high)
                assertNotEquals(BlockHop.Kind.MOVING, low.kind)
                assertNotEquals(BlockHop.Kind.MOVING, high.kind)
                for (b in listOf(low, high)) {
                    assertTrue(bar.x1 <= b.left - BlockHop.BALL_RADIUS * 2 || bar.x0 >= b.right + BlockHop.BALL_RADIUS * 2, "seed $seed")
                }
                assertTrue(bar.x0 >= 0)
                assertTrue(bar.x1 <= BlockHop.WIDTH)
            }
        }
        assertTrue(bars > 0)
    }

    @Test
    fun starsTurnUpOnTheWay() {
        for (seed in 1uL..10uL) {
            val g = world(seed)
            assertFalse(g.stars.isEmpty(), "seed $seed")
            val ys = g.stars.map { it.y }.sorted()
            for ((a, b) in ys.zipWithNext()) assertTrue(b - a > 600)
        }
    }

    @Test
    fun theBallBouncesOnTheFirstBlock() {
        val g = BlockHop(1u)
        var bounces = 0
        repeat(240) { bounces += g.tick(null).count { it == BlockHop.Event.Bounce } }
        assertTrue(g.alive)
        assertTrue(bounces > 0)
    }

    @Test
    fun standingStillLetsTheRedLineTakeTheBall() {
        val g = BlockHop(1u)
        repeat(120 * 30) { if (g.alive) g.tick(0) }
        assertFalse(g.alive)
    }

    @Test
    fun theScoreCountsOnlyBlocksLandedOn() {
        val g = BlockHop(1u)
        repeat(40) { g.tick(0) }
        assertTrue(g.best > 40 + BlockHop.BALL_RADIUS + 100)
        assertEquals(0, g.metres)
    }

    @Test
    fun theBotClimbsAndOldBlocksFade() {
        val g = BlockHop(3u)
        var sawFading = false
        repeat(120 * 10) {
            if (!g.alive) return@repeat
            g.tick(bot(g))
            for (b in g.blocks) {
                if (b.y >= g.landed - BlockHop.BALL_RADIUS - 1) continue
                assertNotNull(b.fading, "a block below the ball still holds")
                assertTrue(g.ticks - b.fading!! <= BlockHop.FADE_TICKS + 1)
                sawFading = true
            }
        }
        assertTrue(g.metres > 0)
        assertTrue(sawFading)
    }

    @Test
    fun fallingFarBelowTheLastBlockEndsTheRun() {
        val g = BlockHop(3u)
        repeat(120 * 4) { if (g.alive) g.tick(bot(g)) }
        g.blocks = ArrayList()
        g.stars = ArrayList()
        repeat(120) { if (g.alive) g.tick(null) }
        assertEquals(BlockHop.Death.FELL, g.death)
    }

    private fun spikedDrop(shielded: Boolean): Pair<BlockHop, List<BlockHop.Event>> {
        val g = BlockHop(1u)
        g.blocks = arrayListOf(BlockHop.Block(900, 180.0, 100.0, 100.0, BlockHop.Kind.PLAIN, 0.0, BlockHop.Spikes(0.0, 100.0)))
        g.bars = ArrayList()
        g.stars = ArrayList()
        g.x = 180.0
        g.y = 160.0
        g.vy = 0.0
        if (shielded) g.shield(BlockHop.SHIELD_TICKS)
        val events = ArrayList<BlockHop.Event>()
        repeat(60) { events += g.tick(null) }
        return g to events
    }

    @Test
    fun spikesSmashTheBall() {
        val (g, events) = spikedDrop(false)
        assertEquals(BlockHop.Death.SPIKES, g.death)
        assertTrue(events.contains(BlockHop.Event.Died(BlockHop.Death.SPIKES)))
    }

    @Test
    fun aShieldedBallBouncesOffSpikes() {
        val (g, events) = spikedDrop(true)
        assertTrue(g.alive)
        assertTrue(events.contains(BlockHop.Event.ShieldHit))
        assertTrue(events.contains(BlockHop.Event.Bounce))
    }

    private fun barDrop(shielded: Boolean): Pair<BlockHop, List<BlockHop.Event>> {
        val g = BlockHop(1u)
        g.blocks = ArrayList()
        g.bars = arrayListOf(BlockHop.Bar(901, 150.0, 210.0, 130.0))
        g.stars = ArrayList()
        g.x = 180.0
        g.y = 160.0
        g.vy = 0.0
        if (shielded) g.shield(BlockHop.SHIELD_TICKS)
        val events = ArrayList<BlockHop.Event>()
        repeat(24) { events += g.tick(null) }
        return g to events
    }

    @Test
    fun aBarSmashesTheBall() {
        assertEquals(BlockHop.Death.BAR, barDrop(false).first.death)
    }

    @Test
    fun aShieldedBallBreaksTheBar() {
        val (g, events) = barDrop(true)
        assertNotEquals(BlockHop.Death.BAR, g.death)
        assertTrue(events.contains(BlockHop.Event.ShieldHit))
    }

    @Test
    fun catchingAStarShields() {
        val g = BlockHop(1u)
        g.stars = arrayListOf(BlockHop.Star(902, g.x, g.y + 40))
        val events = ArrayList<BlockHop.Event>()
        repeat(20) { events += g.tick(null) }
        assertTrue(events.contains(BlockHop.Event.Star))
        assertTrue(g.shielded)
        assertTrue(g.stars.isEmpty())
    }

    @Test
    fun theShieldRunsOut() {
        val g = BlockHop(1u)
        g.shield(120)
        assertTrue(g.shielded)
        repeat(121) { g.tick(180) }
        assertFalse(g.shielded)
    }

    @Test
    fun theRedLineRisesFasterHigherUp() {
        assertTrue(BlockHop.riseSpeed(0.0) < BlockHop.riseSpeed(3_000.0))
        assertEquals(BlockHop.MAX_RISE, BlockHop.riseSpeed(1_000_000.0))
    }

    @Test
    fun theClimbHasNoTop() {
        val a = BlockHop.GRAVITY
        val v = BlockHop.BOUNCE_SPEED
        val gap = ((72 + 34.0) + (112 + 48.0)) / 2
        val time = (v + sqrt(v * v - 2 * a * gap)) / a
        assertTrue(gap / time > BlockHop.MAX_RISE * 1.3)
    }

    @Test
    fun inputsAreKeptAsRuns() {
        val inputs = HopInputs()
        for (t in listOf(null, null, 10, 10, 10, null, 360)) inputs.add(t)
        assertEquals(listOf(listOf(-1, 2), listOf(10, 3), listOf(-1, 1), listOf(360, 1)), inputs.runs)
        assertEquals(7, inputs.ticks)
    }

    @Test
    fun inputsPackIntoBytesAndBack() {
        val inputs = HopInputs()
        for (t in listOf(null, null, 10, 10, 10, null, 360)) inputs.add(t)
        repeat(300) { inputs.add(200) }
        val want = byteArrayOf(0, 0, 2, 11, 0, 3, 0, 0, 1, 105, 1, 1, 201.toByte(), 0, 172.toByte(), 2)
        assertEquals(Base64.getEncoder().encodeToString(want), inputs.packed)
        assertEquals(inputs.runs, HopInputs.unpack(inputs.packed))
        assertNull(HopInputs.unpack("not base64!"))
    }

    @Test
    fun aReplayOfTheInputsGivesTheSameRun() {
        val (played, inputs) = botRun(99u)
        val again = HopInputs.replay(99u, inputs.runs)
        assertEquals(played.metres, again.metres)
        assertEquals(played.ticks, again.ticks)
        assertEquals(played.death, again.death)
        assertEquals(played.x, again.x)
        assertEquals(played.y, again.y)
    }

    @Test
    fun theSharedVectorMatchesTheGameServer() {
        val (g, inputs) = botRun(0x00C0FFEE12345678uL)
        assertEquals(2345, g.ticks)
        assertEquals(110, g.metres)
        assertEquals(BlockHop.Death.BAR, g.death)
        assertEquals(268.64132963455387, g.x)
        assertEquals(3564.884980050212, g.y)
        assertEquals(3377.926646716879, g.landed)
        assertEquals(3003.2482460668166, g.floor)
        assertEquals(135, inputs.runs.size)
    }

    @Test
    fun splitMix64MatchesThePublishedOutputs() {
        val r = SplitMix64(0u)
        assertEquals(0xE220A8397B1DCDAFuL, r.next())
        assertEquals(0x6E789E6AA1B965F4uL, r.next())
    }
}

class NodeLinkTest {
    private val level = NodeLink.Level(
        1, 5, 5, 12,
        listOf(2, 6, 13, 1, 8, 3, 9, 13, 5, 11, 1, 14, 11, 6, 4, 12, 7, 12, 9, 6, 12, 1, 1, 1, 3),
        37,
    )
    private val moves = listOf(0, 2, 2, 2, 3, 3, 3, 4, 4, 4, 7, 7, 8, 9, 9, 9, 10, 13, 14, 14, 15, 15, 15, 16, 16, 16, 18, 19, 20, 20, 21, 21, 21, 23, 24, 24, 24)

    @Test
    fun theServersSolutionConnectsEveryComputerHereToo() {
        assertFalse(NodeLink.solved(level.tiles, 5, 5, 12))
        assertEquals(11, NodeLink.distances(level.tiles, 5, 5, 12).count { it >= 0 })
        assertEquals(level.par, moves.size)
        assertTrue(NodeLink.replay(level, moves))
        assertFalse(NodeLink.replay(level, moves.dropLast(1)))
        assertFalse(NodeLink.replay(level, moves + 25))
        assertTrue(NodeLink.replay(level, moves + listOf(0, 0, 0, 0)))
    }

    @Test
    fun tilesTurnClockwise() {
        assertEquals(2, NodeLink.rotate(1))
        assertEquals(1, NodeLink.rotate(8))
        assertEquals(10, NodeLink.rotate(5))
        assertEquals(3, NodeLink.turned(3, 4))
        assertEquals(6, NodeLink.turned(3, 5))
        assertEquals(9, NodeLink.turned(3, -1))
    }

    @Test
    fun starsAndPointsMatchTheServer() {
        assertEquals(3, NodeLink.stars(15, 10))
        assertEquals(2, NodeLink.stars(16, 10))
        assertEquals(2, NodeLink.stars(20, 10))
        assertEquals(1, NodeLink.stars(21, 10))
        assertEquals(3, NodeLink.stars(6, 2))
        assertEquals(2, NodeLink.stars(7, 2))
        assertEquals(1, NodeLink.stars(11, 2))
        assertEquals(149, NodeLink.starLimits(99).first)
        assertEquals(198, NodeLink.starLimits(99).second)
        assertEquals(375, NodeLink.points(level, 3, 0))
        assertEquals(390, NodeLink.points(level, 2, 30))
        assertEquals(375, NodeLink.points(level, 1, 50))
    }

    @Test
    fun theDayAnswerDecodes() {
        val json = """{"net":"testnet","open":true,"opens_at":0,"day":20000,"ends_at":1728086400,"game_wallet":"egot1x","pot_uegoc":1000000000,"cap_uegoc":50000000,"min_balance_uegoc":100000000,"players":3,"total_points":900,"levels":[{"id":1,"w":5,"h":5,"hub":12,"tiles":[2,6,13,1,8,3,9,13,5,11,1,14,11,6,4,12,7,12,9,6,12,1,1,1,3],"par":37}],"me":{"address":"egot1a","points":375,"streak":2,"bonus_pct":20,"est_uegoc":416666666,"levels":{"1":{"points":375,"stars":3,"taps":37}},"history":[{"day":19999,"points":500,"uegoc":12000000,"status":"paid","hash":"0xab"},{"day":19998,"points":80,"uegoc":0,"status":"low_balance","hash":null}]}}"""
        val day = egoJson.decodeFromString(NodeLink.Day.serializer(), json)
        assertEquals(level, day.levels.first())
        assertEquals(3, day.me?.levels?.get("1")?.stars)
        assertEquals(20, day.me?.bonusPct)
        assertEquals("low_balance", day.me?.history?.last()?.status)
        assertNull(day.me?.history?.last()?.hash)
        assertEquals(1_000_000_000L, day.potUegoc)
        assertFalse(day.instant)
        assertEquals(416_666_666L, day.me?.earned)
    }

    @Test
    fun addressesAreShortenedForTheRanking() {
        assertEquals("egot1y...q7sl8", NodeLink.short("egot1ypxxgvy0y5g8gynm3y2tkegzggs64rcts5dq7sl8"))
        assertEquals("egot1abc", NodeLink.short("egot1abc"))
        val top = egoJson.decodeFromString(
            NodeLink.Top.serializer(),
            """{"day":20809,"top":[{"address":"egot1ypxxgvy0y5g8gynm3y2tkegzggs64rcts5dq7sl8","points":3436,"uegoc":34360000},{"address":"egot1b","points":10}],"yesterday":[]}""",
        )
        assertEquals(34_360_000L, top.top.first().uegoc)
        assertNull(top.top.last().uegoc)
    }

    @Test
    fun coinsPaidPerLevelDecode() {
        val dayJson = """{"net":"testnet","mode":"instant","open":true,"opens_at":0,"day":20000,"ends_at":1728086400,"game_wallet":"egot1x","pot_uegoc":1000000000,"left_uegoc":990400000,"cap_uegoc":50000000,"points_per_egoc":100,"min_balance_uegoc":100000000,"players":1,"total_points":960,"levels":[],"me":{"address":"egot1a","points":960,"streak":0,"bonus_pct":0,"est_uegoc":9600000,"earned_uegoc":9600000,"cap_left_uegoc":40400000,"levels":{},"history":[{"day":20000,"level":3,"points":360,"uegoc":3600000,"status":"sent","hash":"0xcd"},{"day":20000,"level":0,"points":240,"uegoc":2400000,"status":"paid","hash":"0xab"}]}}"""
        val day = egoJson.decodeFromString(NodeLink.Day.serializer(), dayJson)
        assertTrue(day.instant)
        assertEquals(990_400_000L, day.leftUegoc)
        assertEquals(100, day.pointsPerEgoc)
        assertEquals(9_600_000L, day.me?.earned)
        assertEquals(40_400_000L, day.me?.capLeftUegoc)
        assertEquals(50_000_000L, day.dailyCap)
        assertNull(day.holdUntil)
        assertEquals(1_728_050_000L, day.copy(me = day.me?.copy(holdUntil = 1_728_050_000L)).holdUntil)
        assertEquals(30_000_000L, day.copy(me = day.me?.copy(capUegoc = 30_000_000L)).dailyCap)
        assertNull(day.me?.rank)
        assertEquals(3, day.me?.history?.first()?.level)
        assertNotEquals(day.me?.history?.first()?.id, day.me?.history?.last()?.id)
        val solveJson = """{"solved":true,"taps":30,"par":23,"stars":3,"points":240,"improved":true,"payout":{"uegoc":2400000,"status":"queued"},"coins":null,"me":{"address":"egot1a","points":240,"streak":0,"bonus_pct":0,"est_uegoc":2400000,"earned_uegoc":2400000,"cap_left_uegoc":47600000,"levels":{},"history":[]}}"""
        val solve = egoJson.decodeFromString(NodeLink.Solve.serializer(), solveJson)
        assertEquals(NodeLink.Granted(2_400_000, "queued"), solve.payout)
        assertNull(solve.coins)
        val capped = egoJson.decodeFromString(
            NodeLink.Solve.serializer(),
            solveJson.replace(""""payout":{"uegoc":2400000,"status":"queued"},"coins":null""", """"payout":null,"coins":"cap_reached""""),
        )
        assertNull(capped.payout)
        assertEquals("cap_reached", capped.coins)
    }

    @Test
    fun aServerErrorIsShownAsItsMessage() {
        val e = runCatching { Service.decode("""{"error":"That day is over. Today has new levels."}""".toByteArray(), NodeLink.Top.serializer()) }.exceptionOrNull()
        assertEquals("That day is over. Today has new levels.", e?.message)
    }

    @Test
    fun unsentSolvesAreKeptOnThePhone() {
        val file = File.createTempFile("nodelink", ".json").also { it.delete() }
        val book = NodeLinkPending(file)
        book.add(NodeLinkPending.Item("testnet", 20000, 1, moves))
        assertEquals(moves, NodeLinkPending(file).all().first().moves)
        book.remove(NodeLinkPending.Item("testnet", 20000, 1, moves))
        assertTrue(NodeLinkPending(file).all().isEmpty())
    }

    @Test
    fun aWinIsKeptUntilTheServerAnswers() {
        val file = File.createTempFile("pending", ".json")
        val book = NodeLinkPending(file)
        val first = NodeLinkPending.Item("testnet", 20000, 8, listOf(1, 2), "egot1a")
        val better = NodeLinkPending.Item("testnet", 20000, 8, listOf(1), "egot1a")
        val other = NodeLinkPending.Item("testnet", 20000, 8, listOf(1, 2), "egot1b")
        book.add(first)
        book.add(other)
        book.add(better)
        assertEquals(listOf(other, better), NodeLinkPending(file).all())
        book.remove(first)
        assertEquals(listOf(other, better), book.all())
        book.remove(better)
        assertEquals(listOf(other), book.all())
        assertTrue(NodeLinkPending.keeps(Service.Offline("No connection")))
        assertTrue(NodeLinkPending.keeps(Service.Failure("Too fast, wait a minute")))
        assertTrue(!NodeLinkPending.keeps(Service.Failure("That day is over. Today has new levels.")))
        file.writeText("""[{"net":"testnet","day":20000,"level":3,"moves":[4]}]""")
        assertEquals(3, book.all().first().level)
        assertNull(book.all().first().address)
        file.delete()
    }

    private fun digest(net: String, day: Int, count: Int): String {
        val text = StringBuilder()
        for (i in 0 until count) {
            val l = NodeLink.level(net, day, i)
            text.append((listOf(l.w, l.h, l.hub, l.par) + l.tiles).joinToString(",")).append("\n")
        }
        return Hex.encode(sha256(text.toString().toByteArray()))
    }

    @Test
    fun levelsBuiltHereMatchTheGameServers() {
        assertEquals(NodeLink.Level(0, 4, 4, 10, listOf(1, 2, 9, 4, 6, 5, 7, 10, 12, 5, 7, 14, 4, 4, 5, 9), 26), NodeLink.level("testnet", 20810, 0))
        assertEquals("dc90839e1e4a3bb64de6eda97e3e418a6aba69837a634ac79cf95e7b577c91fe", digest("testnet", 20810, 30))
        assertEquals("24226bd60ff040f87405b8f56a847c5f96aa23a4b3ef6ef51c6a5d2bfdc4ce03", digest("mainnet", 20820, 30))
    }

    @Test
    fun theNextDayGoesOnFromTheLastLevel() {
        val me = NodeLink.Me(
            "egot1a", 1, 10, 1, 0, 0,
            levels = mapOf("1" to NodeLink.Score(1, 1, 1), "hop" to NodeLink.Score(9, 0, 0)),
            history = listOf(NodeLink.Payout(1, null, "hop", 9, 1, "paid"), NodeLink.Payout(1, 6, "nodelink", 9, 1, "paid")),
        )
        assertEquals(7, NodeLink.reached(me, 0))
        assertEquals(12, NodeLink.reached(me, 12))
        assertEquals(20, NodeLink.reached(me.copy(reached = 20), 12))
        assertEquals(4, NodeLink.reached(null, 4))
        assertEquals(0, NodeLink.reached(null, 0))
        assertEquals(NodeLink.MAX_LEVELS - 1, NodeLink.reached(null, 9_000))
    }

    @Test
    fun aLiteDayBuildsItsBoardsHere() {
        val lite = """{"net":"testnet","mode":"instant","open":true,"opens_at":0,"day":20810,"ends_at":1798070400,"game_wallet":"egot1x","pot_uegoc":1000000000,"cap_uegoc":50000000,"min_balance_uegoc":100000000,"players":0,"total_points":0,"level_rules":"nodelink/v2","level_count":12,"me":null}"""
        val day = egoJson.decodeFromString(NodeLink.Day.serializer(), lite)
        assertEquals(12, day.levels.size)
        assertEquals(26, day.levels[0].par)
        assertEquals(NodeLink.level("testnet", 20810, 11), day.levels[11])
        assertFalse(day.needsBoards)
        val far = day.reaching(40)
        assertEquals(45, far.levels.size)
        assertEquals(day.levels, far.levels.take(12))
        assertEquals(NodeLink.level("testnet", 20810, 44), far.levels[44])
        assertEquals(12, day.reaching(3).levels.size)
        assertEquals(46, day.reaching(41, far).levels.size)
        assertEquals(NodeLink.MAX_LEVELS, day.reaching(9_000).levels.size)
        val unknown = egoJson.decodeFromString(NodeLink.Day.serializer(), lite.replace("nodelink/v2", "nodelink/v3"))
        assertTrue(unknown.levels.isEmpty())
        assertTrue(unknown.needsBoards)
    }
}

class GameChainTest {
    private val pool = "egot1gamepool" + "0".repeat(32)
    private val ecosystem = "egot1ecosystem" + "0".repeat(31)

    @Test
    fun theMemoAndTheClimbSeedMatchTheNode() {
        EgoNetwork.current = EgoChain.TESTNET
        assertEquals("""{"game":"nodelink","day":20810,"level":0,"moves":"AAEC"}""", GameChain.nodeLinkBody(20810, 0, listOf(0, 1, 2)))
        assertEquals("game:5293af50afb69064cfe7d88a65a9d2a0", GameChain.memo("""{"game":"nodelink","day":20810,"level":0,"moves":"AAEC"}"""))
        val hash = "0".repeat(62) + "32"
        assertEquals(532_408_564_017_047_189uL, GameChain.hopSeed(EgoChain.TESTNET, "egot1ivy", hash))
        assertEquals("""{"game":"hop","day":20810,"from":50,"packed":"AAAC"}""", GameChain.hopBody(20810, 50, "AAAC"))
        assertEquals(pool, GameChain.poolAddress(EgoChain.TESTNET))
        val run = GameChain.hopRun(GameChain.SeedBlock(50, hash, 0), EgoChain.TESTNET, "egot1ivy")
        assertEquals(532_408_564_017_047_189uL, run.seedValue)
        assertEquals(50L, GameChain.heightOfRun(run.run))
        assertEquals(532_408_564_017_047_189uL, GameChain.seedOfRun(run.run))
        assertNull(GameChain.heightOfRun("a1b2c3"))
    }

    @Test
    fun aClaimIsSignedToTheGamePoolWithItsBody() {
        if (!WalletCore.available) return
        EgoNetwork.current = EgoChain.TESTNET
        val key = EgoKey(ByteArray(32) { 7 })
        val body = GameChain.nodeLinkBody(20810, 3, listOf(1, 2))
        val tx = GameChain.claim(key, body, 5, 1_000, 2)
        assertEquals("game_claim", tx.txType)
        assertEquals(3, tx.txVersion)
        assertEquals(0L, tx.amount)
        assertEquals(GameChain.poolAddress(), tx.to)
        assertEquals(body, tx.callArgs)
        assertEquals(GameChain.memo(body), tx.memo)
        assertFalse(tx.dilithiumSignature.isEmpty())
    }

    private val viewJSON: String
        get() = """
        {"on":true,"net":"testnet","day":20810,"pool":"$ecosystem","pool_uegoc":900000000,"min_payout_uegoc":100000,
         "seed":{"height":10,"hash":"0a","ts":1798000000},
         "day_info":{"net":"testnet","mode":"chain","open":true,"opens_at":0,"day":20810,"ends_at":1798070400,
           "game_wallet":"$ecosystem","pot_uegoc":0,"left_uegoc":900000000,"paid_uegoc":0,"ceiling_uegoc":100000000000,"cap_uegoc":50000000,
           "points_per_egoc":100,"min_balance_uegoc":100000000,"players":0,"total_points":0,"unlimited":true,
           "level_rules":"nodelink/v2","level_count":10,
           "me":{"address":"egot1kim","rank":null,"points":0,"streak":0,"bonus_pct":0,"est_uegoc":0,"earned_uegoc":0,
                 "cap_left_uegoc":50000000,"levels":{},"history":[]}},
         "top_info":{"day":20810,"top":[],"yesterday":[]},
         "hop_top_info":{"day":20810,"players_today":0,"players_ever":0,"today":[],"ever":[],"me":{"today":null,"ever":null}}}
        """.trimIndent()

    private fun view(text: String = viewJSON) = egoJson.decodeFromString(GameChain.View.serializer(), text)

    @Test
    fun theViewDecodesAndAWinIsWorkedOutLikeTheBlockMakers() {
        val v = view()
        assertTrue(v.on)
        assertEquals(10L, v.seed?.height)
        assertEquals(10, v.dayInfo.levels.size)
        val level = v.dayInfo.levels[0]
        assertEquals(26, level.par)
        val won = GameChain.solve(v, level, List(level.par) { 0 }, 500_000_000)
        assertEquals(3, won.stars)
        assertEquals(240, won.points)
        assertEquals(2_400_000L, won.payout?.uegoc)
        assertNull(won.coins)
        assertEquals(2_400_000L, won.me.earned)
        assertEquals(3, won.me.levels["0"]?.stars)
        val poor = GameChain.solve(v, level, List(level.par) { 0 }, 5_000_000)
        assertNull(poor.payout)
        assertEquals("low_balance", poor.coins)
        val climb = GameChain.hopResult(v, 91, 500_000_000)
        assertEquals(910_000L, climb.payout?.uegoc)
        assertEquals(91, climb.me.points)
    }

    private fun win(level: Int, at: Long, points: Int = 240, sentAt: Long = 0, day: Int = 20810) =
        GameWins.Win("testnet", "egot1kim", day, level, listOf(0, 1, 2), points, 3, at, sentAt)

    @Test
    fun savedWinsGoOutTogether() {
        val noon = 20810L * 86_400 + 43_200
        assertEquals(
            """{"game":"batch","day":20810,"wins":[{"level":0,"moves":"AAEC"},{"level":1,"moves":"AAEC"}]}""",
            GameWins.body(listOf(win(0, 1), win(1, 2))),
        )
        assertFalse(GameWins.due(emptyList(), true, noon))
        assertFalse(GameWins.due(listOf(win(0, noon)), true, noon + 5))
        assertTrue(GameWins.due(listOf(win(0, noon)), false, noon))
        assertTrue(GameWins.due(listOf(win(0, noon)), true, noon + 60))
        assertTrue(GameWins.due(List(20) { win(it, noon) }, true, noon + 1))
        assertTrue(GameWins.due(listOf(win(0, noon + 43_000)), true, noon + 43_000))
        assertFalse(GameWins.due(listOf(win(0, noon, sentAt = noon)), true, noon + 100))
        assertTrue(GameWins.due(listOf(win(0, noon, sentAt = noon)), true, noon + 600))
        assertEquals(20, GameWins.nextClaim(List(25) { win(it, noon) }, noon).size)
        val both = listOf(win(0, noon, day = 20809), win(1, noon))
        assertEquals(listOf(20809), GameWins.nextClaim(both, noon).map { it.day })
        assertEquals(listOf(0L, 7L), GameWins.mark(both, listOf(both[1]), 7).map { it.sentAt })
        assertEquals(listOf(240), GameWins.add(win(0, 1, points = 200), listOf(win(0, 1))).map { it.points })
        assertEquals(listOf(300), GameWins.add(win(0, 1, points = 300), listOf(win(0, 1))).map { it.points })
    }

    @Test
    fun savedWinsCountOnScreenUntilTheChainHasThem() {
        val noon = 20810L * 86_400 + 43_200
        val v = view()
        val wins = listOf(win(0, noon), win(1, noon, points = 100))
        val shown = GameWins.layOver(v, wins, 500_000_000)
        assertEquals(340, shown.dayInfo.me?.points)
        assertEquals(3_400_000L, shown.dayInfo.me?.earned)
        assertEquals(wins, GameWins.prune(wins, v, noon))
        assertEquals(emptyList(), GameWins.prune(wins, shown, noon))
        assertEquals(1, GameWins.prune(listOf(win(0, noon, day = 20809)), v, 20810L * 86_400 + 60).size)
        assertEquals(emptyList(), GameWins.prune(listOf(win(0, noon, day = 20809)), v, noon))
        val file = File.createTempFile("wins", ".json").apply { delete() }
        GameWinStore(file).change { wins }
        assertEquals(wins, GameWinStore(file).of("testnet", "egot1kim"))
        assertEquals(emptyList(), GameWinStore(file).of("mainnet", "egot1kim"))
        file.delete()
    }

    @Test
    fun coinsOnTheChainWaitUntilTheWalletHasHeldLongEnough() {
        val waits = view(viewJSON.replace(""""levels":{},"history":[]""", """"levels":{},"history":[],"cap_uegoc":50000000,"start":null,"started":false,"held":false,"hold_until":null,"waiting_uegoc":0"""))
        val first = GameChain.hopResult(waits, 91, 500_000_000)
        assertNull(first.payout)
        assertEquals("holding", first.coins)
        assertEquals(910_000L, first.me.earned)
        assertEquals("low_balance", GameChain.hopResult(waits, 91, 0).coins)
        val held = view(viewJSON.replace(""""levels":{},"history":[]""", """"levels":{},"history":[],"cap_uegoc":50000000,"start":null,"started":false,"held":true,"hold_until":null,"waiting_uegoc":2000000"""))
        assertEquals(2_910_000L, GameChain.hopResult(held, 91, 500_000_000).payout?.uegoc)
        val started = view(viewJSON.replace(""""levels":{},"history":[]""", """"levels":{},"history":[],"cap_uegoc":30000000,"start":{"cap_uegoc":30000000,"left_uegoc":70000000},"started":true,"held":false,"hold_until":null,"waiting_uegoc":0"""))
        assertEquals(30_000_000L, GameChain.hopResult(started, 4_000, 30_000_000).payout?.uegoc)
    }

    @Test
    fun thereIsNoDailyPotOnlyTheEcosystemPool() {
        val v = view()
        assertTrue(v.dayInfo.noPot)
        assertEquals(0L, v.dayInfo.paidUegoc)
        assertEquals(ecosystem, v.pool)
        val level = v.dayInfo.levels[0]
        val empty = view(viewJSON.replace("900000000", "50000"))
        val won = GameChain.solve(empty, level, List(level.par) { 0 }, 500_000_000)
        assertNull(won.payout)
        assertEquals("pool_empty", won.coins)
    }

    @Test
    fun theBoardIsReadyBeforeAnyServerAnswers() {
        for (net in EgoChain.entries) {
            val d = NodeLink.Day.starting(net, 1_798_300_000)
            assertEquals(20_813, d.day)
            assertEquals(1_798_329_600L, d.endsAt)
            assertTrue(d.open)
            assertNull(d.me)
            val ready = d.reaching(23)
            assertEquals(23 + NodeLink.LEVELS_AHEAD, ready.levels.size)
            assertEquals(NodeLink.level(net.key, 20_813, 23), ready.levels[23])
        }
    }

    @Test
    fun theDailyLimitForAllPlayersStopsCoinsUntilTomorrow() {
        val v = view()
        assertEquals(100_000_000_000L, v.dayInfo.ceilingUegoc)
        val level = v.dayInfo.levels[0]
        val part = GameChain.solve(view(viewJSON.replace(""""left_uegoc":900000000""", """"left_uegoc":1000000""")), level, List(level.par) { 0 }, 500_000_000)
        assertEquals(1_000_000L, part.payout?.uegoc)
        val none = GameChain.solve(view(viewJSON.replace(""""left_uegoc":900000000""", """"left_uegoc":0""")), level, List(level.par) { 0 }, 500_000_000)
        assertNull(none.payout)
        assertEquals("day_limit", none.coins)
    }
}
