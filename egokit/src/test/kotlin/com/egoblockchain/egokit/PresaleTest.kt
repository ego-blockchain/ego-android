package com.egoblockchain.egokit

import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Test
import java.io.File
import java.nio.file.Files

class PresaleTest {
    private fun needsCore() {
        if (System.getProperty("ego.requireNative") == "true") assertTrue("libego_wallet_core was not loaded", WalletCore.available)
        assumeTrue(WalletCore.available)
    }

    private fun folder(): File = Files.createTempDirectory("presale").toFile()

    private fun iouFile(dir: File, coin: String, deposit: String): File {
        val json = buildJsonObject {
            put("ego_presale", true)
            put("id", "test")
            put("issued_at", 0)
            put("allocation", buildJsonObject { put("egoc_amount", 100); put("usd_value", 1) })
            put("payment", buildJsonObject { put("coin", coin); put("deposit_address", deposit); put("amount", 0.01) })
        }
        return File(dir, "${java.util.UUID.randomUUID()}.json").apply { writeText(json.toString()) }
    }

    @Test
    fun ownTreasuryKeepsItsPayAddress() {
        val iou = PresaleIOU.read(iouFile(folder(), "ETH", "0xD4f2B1fA44668B806290A4c3CB758ABb7EF35C64"))
        assertNotNull(iou)
        assertEquals("0xD4f2B1fA44668B806290A4c3CB758ABb7EF35C64", iou!!.depositAddress)
        assertEquals(100.0, iou.egocAmount, 0.0)
        assertEquals("0.01 ETH", iou.payment)
    }

    @Test
    fun swappedAddressGetsNoPayButton() {
        assertNull(PresaleIOU.read(iouFile(folder(), "ETH", "0x000000000000000000000000000000000000dEaD"))!!.depositAddress)
        assertNull(PresaleIOU.read(iouFile(folder(), "BTC", "0xD4f2B1fA44668B806290A4c3CB758ABb7EF35C64"))!!.depositAddress)
    }

    @Test
    fun otherFilesAreNotIOUs() {
        val dir = folder()
        File(dir, "x.json").writeText("{\"id\":\"a\"}")
        File(dir, "y.json").writeText("not json")
        assertTrue(PresaleIOU.all(dir).isEmpty())
    }

    @Test
    fun theMainnetAddressUsesChainZeroAndTheEgoPrefix() {
        val key = EgoKey(ByteArray(32) { 7 })
        val mainnet = Presale.mainnetAddress(key.publicKey)
        assertTrue(mainnet.startsWith("ego1"))
        assertNotEquals(mainnet.drop(4), key.address(EgoChain.TESTNET).drop(5))
        assertEquals(EgoAddress.address(key.publicKey, 1, "egot"), key.address(EgoChain.TESTNET))
    }

    @Test
    fun configNeedsAPrice() {
        assertThrows(Presale.Failure::class.java) { Presale.parseConfig(buildJsonObject { put("price_usd", 0) }) }
        val c = Presale.parseConfig(buildJsonObject {
            put("price_usd", 0.05)
            put("launch_usd", 0.1)
            put("discount_pct", 50)
            put("tier_label", "Seed")
            put("tiers", buildJsonArray {
                add(buildJsonObject { put("label", "Seed"); put("price", 0.05); put("cap", 10_000_000) })
                add(buildJsonObject { put("label", "Bad"); put("price", 0) })
            })
        })
        assertEquals(0.05, c.priceUsd, 0.0)
        assertEquals(50, c.discountPercent)
        assertEquals(listOf(Presale.Tier("Seed", 0.05, 10_000_000.0)), c.tiers)
    }

    @Test
    fun cryptoIouRoundTrips() {
        needsCore()
        val key = EgoKey(ByteArray(32) { 7 })
        val request = Presale.cryptoRequest(Presale.mainnetAddress(key.publicKey), key.address(EgoChain.TESTNET), "ETH", 0.5, 3000.0, 0.05, "pw", now = 1_800_000_000)
        val dir = folder()
        val iou = PresaleIOU.save(dir, Presale.makeIOU(request))
        assertEquals("0xD4f2B1fA44668B806290A4c3CB758ABb7EF35C64", iou.depositAddress)
        assertEquals("ETH", iou.payCoin)
        assertEquals(30_000.0, iou.egocAmount, 0.01)
        assertEquals(listOf(iou.id), PresaleIOU.all(dir).map { it.id })
        val record: JsonObject = Presale.open(iou.file.readText(), "pw")
        assertTrue(record.isNotEmpty())
        assertThrows(Presale.Failure::class.java) { Presale.open(iou.file.readText(), "wrong") }
        assertThrows(Presale.Failure::class.java) { Presale.makeIOU(Presale.cryptoRequest("a", "b", "ETH", 0.5, 3000.0, 0.05, "")) }
    }
}
