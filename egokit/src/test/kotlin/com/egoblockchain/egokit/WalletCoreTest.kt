package com.egoblockchain.egokit

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Before
import org.junit.Test

class WalletCoreTest {
    private val desktopKeyHash = "da70065386cada8dfecebdc1f42b450bdb0564fef379d2bf724e761f8731ed51"

    @Before
    fun needsTheCore() {
        EgoNetwork.current = EgoChain.TESTNET
        if (System.getProperty("ego.requireNative") == "true") {
            assertTrue("libego_wallet_core was not loaded", WalletCore.available)
        }
        assumeTrue(WalletCore.available)
    }

    @Test
    fun thePhoneMakesEgoDesktopsDilithiumKey() {
        val key = Dilithium.publicKey(ByteArray(32) { 11 })
        assertEquals(1312, key.size)
        assertEquals(desktopKeyHash, Blake3.hex(key))
    }

    @Test
    fun transactionsCarryADilithiumSignatureOverTheV3Bytes() {
        val seed = ByteArray(32) { 11 }
        val key = EgoKey(seed)
        val you = EgoKey(ByteArray(32) { 8 }).address
        val tx = Transactions.transfer(key, you, 5, 1, 1_000, timestamp = 1_800_000_000, version = 3)
        val bytes = Transactions.signingBytesV3(key.address, you, 5, 1, 1_800_000_000, EgoNetwork.chainId, 1_000, 0, "transfer", "")
        assertEquals(Hex.encode(Dilithium.publicKey(seed)), tx.dilithiumPubkey)
        assertEquals(Hex.encode(Dilithium.sign(seed, bytes).signature), tx.dilithiumSignature)
        assertEquals(2 * 2420, tx.dilithiumSignature.length)
        assertEquals("0x" + Hex.encode(Blake2s.hash(bytes)), tx.hash)
        assertTrue(EgoKey.verify(Hex.decode(tx.signature)!!, bytes, key.publicKey))
        val raised = Transactions.signingBytesV3(key.address, you, 5, 1, 1_800_000_000, EgoNetwork.chainId, 900_000, 0, "transfer", "")
        assertFalse(EgoKey.verify(Hex.decode(tx.signature)!!, raised, key.publicKey))
        val back = egoJson.decodeFromString(SignedTransaction.serializer(), egoJson.encodeToString(SignedTransaction.serializer(), tx))
        assertEquals(tx, back)
    }

    @Test
    fun mainnetAddressesAreHybrid() {
        val key = EgoKey(ByteArray(32) { 11 })
        val main = key.address(EgoChain.MAINNET)
        assertTrue(main.startsWith("ego1"))
        assertTrue(EgoAddress.isValid(main, EgoChain.MAINNET))
        assertEquals(main, EgoAddress.of(key.publicKey + key.pqHash!!, EgoChain.MAINNET))
    }

    @Test
    fun otherChainAddressesComeFromTheSameSeed() {
        val list = Json.parseToJsonElement(WalletCore.addresses(ByteArray(32) { 11 }))
        assertTrue(list.toString().contains("\"symbol\""))
        assertFalse(list is kotlinx.serialization.json.JsonObject && list.jsonObject.containsKey("error"))
    }
}
