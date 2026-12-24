package com.egoblockchain.egokit

import kotlinx.serialization.json.jsonPrimitive
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

class AlertsTest {
    private val shared = Hex.encode(ByteArray(32) { it.toByte() })

    @Before
    fun testnet() {
        EgoNetwork.current = EgoChain.TESTNET
    }

    @Test
    fun previewsOpenOnlyWithTheContactsKey() {
        val sealed = ChatAlerts.seal("Hello there", shared)!!
        val key = ChatAlerts.previewKeyHex(shared)!!
        assertEquals("Hello there", ChatAlerts.open(sealed, key))
        assertNull(ChatAlerts.open(sealed, Hex.encode(ByteArray(32) { 9 })))
        assertNull(ChatAlerts.previewKeyHex("abcd"))
        val long = ChatAlerts.open(ChatAlerts.seal("x".repeat(150), shared)!!, key)!!
        assertEquals(ChatAlerts.PREVIEW_CHARS + 1, long.length)
        assertTrue(long.endsWith("…"))
    }

    @Test
    fun notifyIsSignedByTheSender() {
        val key = EgoKey(ByteArray(32) { 5 })
        val body = PushRelay.notifyBody(key, "egot1friend", "m1", "message", "abc", 1_000)
        val sig = Hex.decode(body["sig"]!!.jsonPrimitive.content)!!
        val bytes = PushRelay.notifyBytes(key.address, "egot1friend", "m1", "message", 1_000, "abc")
        assertEquals("ego/push-notify/v1\n${key.address}\negot1friend\nm1\nmessage\n1000\nabc", bytes.decodeToString())
        assertTrue(EgoKey.verify(sig, bytes, key.publicKey))
        assertEquals("https://rpc.egoblockchain.com", PushRelay.server(EgoChain.TESTNET))
        assertEquals("https://rpc-mainnet.egoblockchain.com", PushRelay.server(EgoChain.MAINNET))
    }

    @Test
    fun readerGrantIsSignedByTheWallet() {
        val key = EgoKey(ByteArray(32) { 6 })
        val readerSeed = ByteArray(32) { 7 }
        val reader = MailAlerts.readerPublic(readerSeed)
        val grant = MailAlerts.ReaderGrant.make(reader, key, 1_000)
        assertEquals(1_000 + 90 * 86_400L, grant.until)
        assertTrue(EgoKey.verify(Hex.decode(grant.grant)!!, MailAlerts.readerBytes(key.address, grant.reader, grant.until), key.publicKey))
        val peek = MailAlerts.peekBytes(key.address, grant.reader, 5, 7)
        assertTrue(EgoKey.verify(MailAlerts.signAsReader(readerSeed, peek), peek, reader))
        assertTrue(grant.needsRenewal(1_000 + 31 * 86_400L))
        assertTrue(!grant.needsRenewal(1_000 + 29 * 86_400L))
    }

    @Test
    fun mailCountsEachOnce() {
        val seen = mutableSetOf("mail/old")
        val found = listOf(
            MailAlerts.Peeked("old", 1, "chat"),
            MailAlerts.Peeked("a", 2, "chat"),
            MailAlerts.Peeked("b", 3, "request"),
            MailAlerts.Peeked("c", 4, "chat"),
        )
        val counts = MailAlerts.count(found, seen) { it == "c" }
        assertEquals(1, counts.chats)
        assertEquals(1, counts.requests)
        assertEquals(MailAlerts.Counts(0, 0), MailAlerts.count(found, seen) { false })
    }

    @Test
    fun paymentsAlertOnceAfterTheFirstLook() {
        val me = "egot1qmeqqqqqqqqqqqqqqqqqqqqqqqqqqqqqqqqqqqqqqq"
        val friend = "egot1qfriendqqqqqqqqqqqqqqqqqqqqqqqqqqqqqqqqqq"
        fun tx(hash: String, from: String, to: String, ts: Long, type: String = "transfer", memo: String? = null, amount: Long = 2_500_000) =
            HistoryItem(hash, from, to, amount, ts, memo, type, 1, null)
        val (first, none) = PaymentAlerts.note(listOf(tx("old", friend, me, 10_000)), me, PaymentAlerts.Book()) { it }
        assertTrue(none.isEmpty())
        assertEquals(10_000L, first.since)
        val items = listOf(
            tx("old", friend, me, 10_000),
            tx("in", friend, me, 10_100),
            tx("out", me, friend, 10_200),
            tx("pay", friend, me, 10_300, "credits_pay", "credits_pay:250", 0),
            tx("reward", Activity.nodePool, me, 10_400, "uptime_reward"),
            tx("ancient", friend, me, 1_000),
        )
        val (book, alerts) = PaymentAlerts.note(items, me, first) { if (it == friend) "Dana" else it }
        assertEquals(listOf("tx/in", "tx/out", "tx/pay"), alerts.map { it.id })
        assertEquals("Received 2.5 EGOC", alerts[0].title)
        assertEquals("From Dana", alerts[0].body)
        assertEquals("Sent 2.5 EGOC", alerts[1].title)
        assertEquals("Received $2.50 EGUSD", alerts[2].title)
        assertEquals(10_400L, book.since)
        assertTrue(PaymentAlerts.note(items, me, book) { it }.second.isEmpty())
        assertNotNull(book.seen.firstOrNull { it == "in" })
    }
}
