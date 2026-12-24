package com.egoblockchain.egokit

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Test

class ExternalCoinsTest {
    private fun needsCore() {
        if (System.getProperty("ego.requireNative") == "true") assertTrue("libego_wallet_core was not loaded", WalletCore.available)
        assumeTrue(WalletCore.available)
    }

    @Test
    fun bigUnitsMatchTheIphone() {
        assertEquals("255", BigUnits.decimalFromHex("0xff"))
        assertEquals("0", BigUnits.decimalFromHex("0x"))
        assertEquals("1000000000000000000", BigUnits.decimalFromHex("0xde0b6b3a7640000"))
        assertNull(BigUnits.decimalFromHex("0xzz"))
        assertEquals("1.00", BigUnits.format("1000000000000000000", 18, 6))
        assertEquals("0.000123", BigUnits.format("123", 6, 6))
        assertEquals("0.00", BigUnits.format("0", 8, 6))
        assertEquals("12.3456", BigUnits.format("1234560000", 8, 4))
        assertEquals("1000", BigUnits.add("999", "1"))
        assertEquals(1, BigUnits.compare("0100", "99"))
        assertEquals(0, BigUnits.compare("007", "7"))
        assertEquals(-1, BigUnits.compare("12", "13"))
    }

    @Test
    fun addressesAreCheckedPerNetwork() {
        val eth = ExternalAsset("ETH", "Ethereum", "ETH", "0x" + "a".repeat(40), "", "", null, 18)
        assertTrue(ExternalSend.isValidAddress("0x" + "B".repeat(40), eth))
        assertFalse(ExternalSend.isValidAddress("0x" + "g".repeat(40), eth))
        val trx = eth.copy(asset = "TRX", chain = "TRX")
        assertTrue(ExternalSend.isValidAddress("TSZnnQGN8idN6vEU66NX1ek1AtwmHbYLRx", trx))
        assertFalse(ExternalSend.isValidAddress("0xD4f2B1fA44668B806290A4c3CB758ABb7EF35C64", trx))
    }

    @Test
    fun tokensSitOnTheEthereumAddress() {
        val list = ExternalWallet.assets(listOf(ExternalWallet.Derived("Ethereum", "ETH", "0xabc", "EOA", "https://etherscan.io/address/")))
        assertEquals(listOf("ETH", "USDT", "USDC"), list.map { it.asset })
        assertEquals("0xabc", list[1].address)
        assertEquals(6, list[2].decimals)
        assertEquals("USDT on Ethereum", list[1].networkLabel)
    }

    @Test
    fun aTokenSendNeedsTheFeeInTheNativeCoin() {
        val usdt = ExternalAsset("USDT", "USDT", "ETH", "0xabc", "ERC-20", "", "0xdead", 6)
        val p = PreparedTransfer(usdt, "0xdef", "raw", "hash", "5000000", "21000000000000", 18, "ETH")
        ExternalSend.checkFunds(p, ExternalBalance("5000000", 6), ExternalBalance("21000000000000", 18))
        assertThrows(ExternalSendError::class.java) { ExternalSend.checkFunds(p, ExternalBalance("4999999", 6), null) }
        assertThrows(ExternalSendError::class.java) { ExternalSend.checkFunds(p, null, ExternalBalance("1", 18)) }
    }

    @Test
    fun theCoreDerivesEveryChain() {
        needsCore()
        val assets = ExternalWallet.assets(ByteArray(32) { 1 })
        assertTrue(assets.map { it.asset }.containsAll(listOf("BTC", "ETH", "SOL", "TRX", "USDT")))
        assertTrue(assets.first { it.asset == "ETH" }.address.startsWith("0x"))
    }
}
