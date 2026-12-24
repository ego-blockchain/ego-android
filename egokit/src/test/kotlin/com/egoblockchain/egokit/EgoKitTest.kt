package com.egoblockchain.egokit

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.int
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assert.assertThrows
import org.junit.Before
import org.junit.Test

class EgoKitTest {
    private val vectors: JsonObject = Json.parseToJsonElement(
        EgoKitTest::class.java.getResourceAsStream("/vectors.json")!!.bufferedReader().readText(),
    ).jsonObject

    private fun JsonObject.s(name: String) = this[name]!!.jsonPrimitive.content

    private val keys get() = vectors["keys"]!!.jsonArray.map { it.jsonObject }

    @Before
    fun testnet() {
        EgoNetwork.current = EgoChain.TESTNET
    }

    @Test
    fun blake2sMatchesTheReference() {
        assertEquals("508c5e8c327c14e2e1a72ba34eeb452f37458b209ed63a294d999b4c86675982", Hex.encode(Blake2s.hash("abc")))
        for (v in vectors["blake2s"]!!.jsonArray.map { it.jsonObject }) {
            assertEquals(v.s("digest"), Hex.encode(Blake2s.hash(Hex.decode(v.s("input"))!!)))
        }
    }

    @Test
    fun wordlistIsTheDesktopList() {
        val info = vectors["wordlist"]!!.jsonObject
        assertEquals(info["count"]!!.jsonPrimitive.int, Wordlist.words.size)
        assertEquals(info.s("blake2s"), Hex.encode(Blake2s.hash(Wordlist.words.joinToString("\n"))))
        val duplicates = Wordlist.words.filterIndexed { i, w -> Wordlist.words.indexOf(w) != i }
        assertEquals(info["duplicates"]!!.jsonArray.map { it.jsonPrimitive.content }, duplicates)
    }

    @Test
    fun keysAddressesAndPhrasesMatchTheExtension() {
        val message = "ego vector".toByteArray()
        for (v in keys) {
            val key = EgoKey(Hex.decode(v.s("seed"))!!)
            assertEquals(v.s("publicKey"), Hex.encode(key.publicKey))
            assertEquals(v.s("address"), key.address)
            assertTrue(EgoAddress.isValid(key.address))
            assertEquals(v.s("mnemonic"), key.phrase.joinToString(" "))
            assertEquals(v.s("seed"), Mnemonic.seed(v.s("mnemonic"))?.let { Hex.encode(it) })
            assertTrue(EgoKey.verify(Hex.decode(v.s("signature"))!!, message, key.publicKey))
            assertEquals(v.s("signature"), Hex.encode(key.sign(message)))
        }
    }

    @Test
    fun aPhraseWithATypoIsRejected() {
        val words = keys[1].s("mnemonic").split(" ")
        assertNull(Mnemonic.seed(words.take(23)))
        assertNull(Mnemonic.seed(words.toMutableList().also { it[3] = "notaword" }))
        val swapped = words.toMutableList().also { val t = it[0]; it[0] = it[1]; it[1] = t }
        if (swapped != words) assertNull(Mnemonic.seed(swapped))
    }

    @Test
    fun signingBytesAndHashesMatchTheNode() {
        for (v in vectors["tx"]!!.jsonArray.map { it.jsonObject }) {
            val bytes = Transactions.signingBytesV2(
                v.s("from"), v.s("to"), v.s("amount").toULong().toLong(), v.s("nonce").toLong(),
                v.s("timestamp").toLong(), v["chainId"]!!.jsonPrimitive.int, v.s("memo"),
            )
            assertEquals(v.s("signingBytes"), Hex.encode(bytes))
            assertEquals(v.s("hash"), "0x" + Hex.encode(Blake2s.hash(bytes)))
        }
    }

    @Test
    fun version3SignsTheFeeAndMatchesTheNode() {
        val bytes = Transactions.signingBytesV3(
            "egot1sender", "egot1recipient", 2_500_000, 7, 1_800_000_000, 1, 1_000, 0, "transfer", "lunch",
        )
        assertEquals(
            "65676f2f74782f76333a013a65676f743173656e6465723a65676f7431726563697069656e743aa0252600000000003a07000000000000003a00d2496b000000003ae8030000000000003a00000000000000003a080000007472616e736665723a050000006c756e6368",
            Hex.encode(bytes),
        )
    }

    @Test
    fun nonceInfoDefaultsToVersion2FromOlderNodes() {
        val old = egoJson.decodeFromString(NonceInfo.serializer(), """{"last_confirmed":3,"next":4,"fee_uegoc":1000,"chain_id":1}""")
        assertEquals(2, old.txVersion)
        val new = egoJson.decodeFromString(NonceInfo.serializer(), """{"last_confirmed":3,"next":4,"fee_uegoc":1000,"chain_id":1,"tx_version":3}""")
        assertEquals(3, new.txVersion)
    }

    @Test
    fun signedMessagesCarryThePrefix() {
        val m = vectors["message"]!!.jsonObject
        assertEquals(m.s("bytes"), Hex.encode(SignedMessage.bytes(m.s("text").toByteArray())))
    }

    @Test
    fun amountsParseAndFormatLikeThePhone() {
        assertEquals(1_500_000L, Amount.parse("1.5"))
        assertEquals(1_500_000L, Amount.parse("1,5"))
        assertEquals(500_000L, Amount.parse(".5"))
        assertNull(Amount.parse("1.1234567"))
        assertNull(Amount.parse("abc"))
        assertNull(Amount.parse(""))
        assertEquals("1,234,567.89", Amount.format(1_234_567_890_000))
        assertEquals("0.000001", Amount.format(1))
        assertEquals("12", Amount.format(12_000_000))
    }

    @Test
    fun addressesAreCheckedForTheirNetwork() {
        val a = keys[0].s("address")
        assertTrue(EgoAddress.isValid(a, EgoChain.TESTNET))
        assertFalse(EgoAddress.isValid(a, EgoChain.MAINNET))
        assertFalse(EgoAddress.isValid(a.dropLast(1) + if (a.last() == 'q') "p" else "q"))
    }

    @Test
    fun aTransactionSavedWithoutDilithiumStillLoads() {
        val old = """{"hash":"0xab","from":"egot1me","to":"egot1you","amount":5,"memo":null,"timestamp":1800000000,"signature":"cd","status":"Pending","nonce":1,"public_key_ed25519":"ef","fee_uegoc":1000,"tx_type":"transfer","tx_version":3,"chain_id":1}"""
        val tx = egoJson.decodeFromString(SignedTransaction.serializer(), old)
        assertEquals("", tx.dilithiumPubkey)
        val json = egoJson.encodeToString(SignedTransaction.serializer(), tx)
        assertFalse(json.contains("dilithium_pubkey"))
        assertTrue(json.contains("\"memo\":null"))
    }

    @Test
    fun badTransfersAreRefusedBeforeSigning() {
        val key = EgoKey(Hex.decode(keys[1].s("seed"))!!)
        assertThrows(TransactionError::class.java) { Transactions.transfer(key, "egot1notreal", 1, 1, 1) }
        assertThrows(TransactionError::class.java) { Transactions.transfer(key, keys[2].s("address"), 0, 1, 1) }
        assertThrows(TransactionError::class.java) { Transactions.transfer(key, keys[2].s("address"), 1, 1, 1, "x".repeat(257)) }
    }
}
