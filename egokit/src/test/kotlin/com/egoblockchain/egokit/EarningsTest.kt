package com.egoblockchain.egokit

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class EarningsTest {
    @Test
    fun theRequestSignsDomainAddressAndTime() {
        assertEquals("ego/node-earnings/v1\negot1abc\n1800000000", NodeEarningsRequest.signingBytes("egot1abc", 1_800_000_000).decodeToString())
    }

    @Test
    fun nodeEarningsDecodeLikeEgoDesktopSendsThem() {
        val text = """
            {"address":"egot1abc","earnings":{"daily_rewards":12000000,"epoch_rewards":84000000,"total_earned":5000000,
            "drs_multiplier":1.5,"reward_breakdown":{"storage_rewards":1,"consensus_rewards":2,"coverage_rewards":3,"retrieval_rewards":4},
            "pending_rewards":7,"session_started":1799990000,"coverage_online":true,"reward_suspended_until":null},
            "storage_allocated_bytes":50000000000,"drs_score":0.82,"is_validator":true,"compute_enabled":false,"compute":null,"now":1800000000,"extra":1}
        """.trimIndent()
        val n = egoJson.decodeFromString(NodeEarnings.serializer(), text)
        assertEquals(12_000_000L, n.earnings.dailyRewards)
        assertEquals(4L, n.earnings.rewardBreakdown.retrievalRewards)
        assertTrue(n.isValidator)
        assertFalse(n.computeEnabled)
        assertNull(n.compute)
        assertNull(n.earnings.rewardSuspendedUntil)
        assertEquals(1_800_000_000L, n.now)
    }

    @Test
    fun rewardsWithoutAPaymentHaveNoLastTime() {
        val r = egoJson.decodeFromString(RewardsSummary.serializer(), """{"total_uegoc":0,"last_24h_uegoc":0,"last_7d_uegoc":0,"count":0}""")
        assertNull(r.lastAt)
        assertEquals(0L, r.count)
    }
}
