package com.egoblockchain.egokit

import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Before
import org.junit.Test
import java.io.File

class BuyTest {
    private val seven = ByteArray(32) { 7 }

    @Before
    fun testnet() {
        EgoNetwork.current = EgoChain.TESTNET
    }

    @After
    fun back() {
        EgoNetwork.current = EgoChain.TESTNET
    }

    private fun needsCore() {
        if (System.getProperty("ego.requireNative") == "true") assertTrue("libego_wallet_core was not loaded", WalletCore.available)
        assumeTrue(WalletCore.available)
    }

    private class Sale {
        val key = EgoKey(ByteArray(32) { 9 })
        val dilithium = Dilithium.publicKey(key.seed)
        val address = EgoAddress.hybrid(key.publicKey, Blake3.hash(dilithium), 0, "ego")

        fun voucher(to: String, amount: Long, id: String = "ab".repeat(32)): Buy.Voucher {
            val message = Buy.voucherMessage(0, address, id, to, amount)
            return Buy.Voucher(
                id, to, amount, Hex.encode(key.publicKey), Hex.encode(dilithium),
                Hex.encode(key.sign(message)), Hex.encode(Dilithium.sign(key.seed, message).signature),
            )
        }
    }

    @Test
    fun vouchersAreCheckedLikeTheNodeChecksThem() {
        needsCore()
        val sale = Sale()
        val me = EgoKey(seven).address(EgoChain.MAINNET)
        val purchase = Buy.Purchase("p1", "card", me, 50.0, 1_000_000, 1, "pending")
        assertNull(Buy.problem(sale.voucher(me, 1_000_000), purchase, sale.address))
        assertNotNull(Buy.problem(sale.voucher(me, 2_000_000), purchase, sale.address))
        assertNotNull(Buy.problem(sale.voucher("ego1someoneelse", 1), purchase, sale.address))
        assertNotNull(Buy.problem(sale.voucher(me, 1, "AB"), purchase, sale.address))
        assertNotNull(Buy.problem(sale.voucher(me, 1), purchase, Buy.SALE_WALLET))
        val forged = sale.voucher(me, 1_000_000).copy(amount = 999_999)
        assertNotNull(Buy.problem(forged, purchase, sale.address))
    }

    @Test
    fun aClaimIsAZeroFeeV3TransactionToTheSaleWallet() {
        needsCore()
        val sale = Sale()
        val key = EgoKey(seven)
        val voucher = sale.voucher(key.address(EgoChain.MAINNET), 1_000_000)
        assertThrows(Buy.Failure::class.java) { Buy.claim(key, voucher, 1) }
        EgoNetwork.current = EgoChain.MAINNET
        val tx = Buy.claim(key, voucher, 4, 1_800_000_000)
        assertEquals(key.address, tx.from)
        assertEquals(Buy.SALE_WALLET, tx.to)
        assertEquals(0L, tx.amount)
        assertEquals(0L, tx.feeUegoc)
        assertEquals(Buy.TX_TYPE, tx.txType)
        assertEquals(3, tx.txVersion)
        assertEquals(0, tx.chainId)
        assertFalse(tx.dilithiumSignature.isEmpty())
        assertEquals(voucher, egoJson.decodeFromString(Buy.Voucher.serializer(), tx.callArgs))
        assertTrue(tx.callArgs.startsWith("{\"amount\":1000000,\"dilithium_pubkey\":"))
    }

    @Test
    fun purchasesAreKeptAcrossLaunches() {
        val file = File.createTempFile("buys", ".json").also { it.delete() }
        try {
            val book = BuyBook(file)
            val first = Buy.Purchase("a", "card", "ego1me", 10.0, 5, 1, "pending")
            book.save(first)
            book.save(Buy.Purchase("b", "crypto", "ego1me", 20.0, 9, 2, "pending"))
            book.save(first.copy(status = "received"))
            val again = BuyBook(file).all()
            assertEquals(listOf("b", "a"), again.map { it.paymentId })
            assertTrue(again[1].received)
        } finally {
            file.delete()
        }
    }
}
