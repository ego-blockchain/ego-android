package com.egoblockchain.egokit

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import java.io.File
import java.nio.file.Files

class ActivityTest {
    private val me = "egot1qmeqqqqqqqqqqqqqqqqqqqqqqqqqqqqqqqqqqqqqqq"
    private val friend = "egot1qfriendqqqqqqqqqqqqqqqqqqqqqqqqqqqqqqqqqq"

    private fun item(hash: String, from: String, to: String, amount: Long, ts: Long = 1, type: String? = "transfer", height: Long? = 10) =
        HistoryItem(hash, from, to, amount, ts, null, type, height, null)

    @Before
    fun testnet() {
        EgoNetwork.current = EgoChain.TESTNET
    }

    @Test
    fun directionsFollowTheDesktop() {
        assertEquals(ActivityDirection.SENT, item("a", me, friend, 5).direction(me))
        assertEquals(ActivityDirection.RECEIVED, item("b", friend, me, 5).direction(me))
        assertEquals(ActivityDirection.REWARD, item("c", Activity.nodePool, me, 5, type = null).direction(me))
        assertEquals(ActivityDirection.REWARD, item("d", "", me, 5, type = "uptime_reward").direction(me))
        assertEquals(ActivityDirection.RECEIVED, item("e", friend, me, 0, type = "credits_pay").direction(me))
        assertNull(item("f", me, EgoNetwork.system("staking0000000000000000000000000000000000"), 5).direction(me))
        assertNull(item("g", me, me, 5).direction(me))
    }

    @Test
    fun networkRecordsAreHidden() {
        assertTrue(item("a", "", friend, 0, type = "ready").isNetworkRecord)
        assertTrue(item("b", me, EgoNetwork.system("checkin00000000000000000000000000000000000"), 0, type = "checkin").isNetworkRecord)
        assertFalse(item("c", friend, me, 0, type = "credits_pay").isNetworkRecord)
        assertFalse(item("d", friend, me, 3).isNetworkRecord)
    }

    @Test
    fun onlyKeepsTheWantedKind() {
        val list = listOf(item("a", me, friend, 5), item("b", friend, me, 5), item("c", Activity.nodePool, me, 5, type = null))
        assertEquals(listOf("a"), Activity.only(list, "sent", me).map { it.hash })
        assertEquals(listOf("b"), Activity.only(list, "received", me).map { it.hash })
        assertEquals(listOf("c"), Activity.only(list, "rewards", me).map { it.hash })
        assertEquals(3, Activity.only(list, "all", me).size)
    }

    @Test
    fun unionDropsRepeatsNewestFirst() {
        val one = listOf(item("a", me, friend, 5, ts = 1), item("b", me, friend, 5, ts = 3))
        val two = listOf(item("b", me, friend, 5, ts = 3), item("c", me, friend, 5, ts = 2))
        assertEquals(listOf("b", "c", "a"), Activity.union(listOf(one, two), 10).map { it.hash })
        assertEquals(listOf("b", "c"), Activity.union(listOf(one, two), 2).map { it.hash })
    }

    @Test
    fun confirmationsNeedABlock() {
        val answers = listOf(item("x", me, friend, 5, height = 12), item("x", me, friend, 5, height = 11), item("x", me, friend, 5, height = null), null)
        assertEquals(2 to 11L, Activity.confirmations("x", answers))
        assertEquals(0 to null, Activity.confirmations("y", answers))
    }

    @Test
    fun memoNumbersAndTitles() {
        assertEquals(1_250L, Activity.memoNumber("credits_pay:1250:note", "credits_pay:"))
        assertNull(Activity.memoNumber("hello", "credits_pay:"))
        assertEquals("Share of network fees", Activity.rewardTitle("fee_distribution"))
        assertEquals("Block reward", Activity.rewardTitle("coinbase"))
        assertEquals("Reward", Activity.rewardTitle(null))
    }

    @Test
    fun kindListsSurviveARestart() {
        val f = File(Files.createTempDirectory("kinds").toFile(), "history-kinds.json")
        KindHistorySnapshot(me, mapOf("sent" to listOf(item("a", me, friend, 5)))).save(f)
        val back = KindHistorySnapshot.load(f)
        assertEquals(me, back?.address)
        assertEquals("a", back?.lists?.get("sent")?.single()?.hash)
        assertNull(KindHistorySnapshot.load(File(f.parentFile, "missing.json")))
    }
}
