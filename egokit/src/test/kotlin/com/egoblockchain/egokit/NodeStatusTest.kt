package com.egoblockchain.egokit

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class NodeStatusTest {
    private val now = 1_800_000_000L

    private fun seen(ago: Long?, running: Long = 86_400, listening: Boolean = true) =
        NodeSighting(address = "a", now = now, lastSeen = ago?.let { now - it }, watchingSince = now - running, listening = listening)

    @Test
    fun aGatewayAnswerDecodes() {
        val s = egoJson.decodeFromString(
            NodeSighting.serializer(),
            """{"address":"a","now":1800000000,"this_node":false,"last_seen":1799999970,"version":"0.3.723","watching_since":1799990000,"listening":true,
            "last_checkin":null,"blocks_24h":3,"blocks_7d":20,"last_block_height":500,"last_block_at":1799999000}""",
        )
        assertEquals(30L, s.quietFor)
        assertEquals(20L, s.blocks7d)
        assertNull(s.lastCheckin)
        assertTrue(s.canTellOffline)
    }

    @Test
    fun oneGatewayThatHeardItIsEnoughForOnline() {
        val s = NodeWatch.summary(listOf(seen(7_200), seen(null), seen(20)))!!
        assertEquals(NodeWatch.Verdict.ONLINE, s.verdict)
        assertTrue(s.online)
        assertEquals(20L, s.quietFor)
    }

    @Test
    fun offlineNeedsTwoGatewaysThatWereListening() {
        assertEquals(NodeWatch.Verdict.UNKNOWN, NodeWatch.summary(listOf(seen(7_200)))!!.verdict)
        assertEquals(NodeWatch.Verdict.UNKNOWN, NodeWatch.summary(listOf(seen(7_200), seen(null, running = 60)))!!.verdict)
        assertEquals(NodeWatch.Verdict.UNKNOWN, NodeWatch.summary(listOf(seen(7_200), seen(7_200, listening = false)))!!.verdict)
        assertEquals(NodeWatch.Verdict.OFFLINE, NodeWatch.summary(listOf(seen(7_200), seen(null)))!!.verdict)
        assertNull(NodeWatch.summary(emptyList()))
    }

    @Test
    fun aFreshBlockCountsAsASignOfLife() {
        val s = NodeWatch.summary(listOf(seen(null).copy(blocks24h = 1, blocks7d = 1, lastBlockHeight = 9, lastBlockAt = now - 40), seen(null)))!!
        assertEquals(NodeWatch.Verdict.ONLINE, s.verdict)
        assertEquals(9L, s.lastBlockHeight)
        assertEquals(40L, s.lastBlockAgo)
    }

    @Test
    fun blocksComeFromTheGatewayThatIsFurthestAhead() {
        val behind = seen(10).copy(blocks24h = 9, blocks7d = 9, lastBlockHeight = 100, lastBlockAt = now - 900)
        val ahead = seen(10).copy(blocks24h = 4, blocks7d = 12, lastBlockHeight = 200, lastBlockAt = now - 60)
        assertEquals(12L, NodeWatch.summary(listOf(behind, ahead))!!.blocks7d)
    }

    @Test
    fun eachOutageAlertsOnceAndOnlyAfterItWasOnline() {
        val on = NodeWatch.summary(listOf(seen(30)))!!
        val off = NodeWatch.summary(listOf(seen(7_200), seen(7_200)))!!
        val never = NodeWatch.note(NodeWatch.Book(), off, now)
        assertFalse(never.second)
        val (online, quiet) = NodeWatch.note(never.first, on, now)
        assertFalse(quiet)
        assertEquals(now - 30, online.lastOnline)
        val first = NodeWatch.note(online, off, now + 7_200)
        assertTrue(first.second)
        assertFalse(NodeWatch.note(first.first, off, now + 9_000).second)
        val again = NodeWatch.note(first.first, on, now + 10_000).first
        assertTrue(NodeWatch.note(again, off, now + 20_000).second)
    }
}
