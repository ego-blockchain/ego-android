package com.egoblockchain.egokit

import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Test

class ShieldedTest {
    private fun needsCore() {
        if (System.getProperty("ego.requireNative") == "true") assertTrue("libego_wallet_core was not loaded", WalletCore.available)
        assumeTrue(WalletCore.available)
    }

    @Test
    fun amountsSplitIntoNotesAsOnEgoDesktop() {
        val (notes, rest) = Shielded.denominate(12_500_000)
        assertEquals(listOf(10_000_000L, 1_000_000L, 1_000_000L), notes)
        assertEquals(500_000L, rest)
        assertEquals(emptyList<Long>(), Shielded.denominate(999_999).first)
    }

    @Test
    fun aWithdrawalIsSentFromThePoolWithItsProofs() {
        EgoNetwork.current = EgoChain.TESTNET
        val w = Shielded.Withdrawal("0xab", """{"spends":[]}""", "egot1someone", 10_000_000, 1_000)
        val tx = Shielded.transaction(w, now = 1_800_000_000)
        assertEquals(Shielded.poolAddress, tx.str("from"))
        assertEquals("unshield", tx.str("tx_type"))
        assertEquals("", tx.str("signature"))
        assertEquals("Pending", tx.str("status"))
        assertEquals("""{"spends":[]}""", tx.str("call_args"))
        assertEquals(JsonNull, tx["memo"])
        assertEquals("10000000", (tx["amount"] as JsonPrimitive).content)
    }

    @Test
    fun notesDifferByIndexAndPlansUseThePhoneDomain() {
        needsCore()
        EgoNetwork.current = EgoChain.TESTNET
        val seed = ByteArray(32) { 5 }
        val batch = Shielded.call("notes", seed, buildJsonObject { put("domain", Shielded.PHONE_DOMAIN); put("from", 0); put("count", 2) }) as JsonArray
        assertEquals(2, batch.size)
        assertNotEquals((batch[0] as JsonObject).str("commitment"), (batch[1] as JsonObject).str("commitment"))
        val plan = Shielded.planDeposit(seed, 11_000_000, emptyList())
        assertEquals(listOf(10_000_000L, 1_000_000L), plan.notes.map { it.value })
        assertEquals(listOf(0L, 1L), plan.notes.map { it.index })
        val after = Shielded.planDeposit(seed, 1_000_000, listOf(Shielded.Note(Shielded.PHONE_DOMAIN, 4, "c", "n", 0, 1_000_000, false)))
        assertEquals(5L, after.notes.single().index)
    }
}
