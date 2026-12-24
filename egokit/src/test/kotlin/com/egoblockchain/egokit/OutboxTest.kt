package com.egoblockchain.egokit

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.nio.file.Files

class OutboxTest {
    private fun file(): File = File(Files.createTempDirectory("outbox").toFile(), "outbox.json")

    @Test
    fun paymentsSurviveARestartInOrder() {
        val f = file()
        val box = Outbox(f)
        box.add(QueuedPayment(kind = QueuedPayment.Kind.EGOC, from = "a", to = "b", amount = 5))
        box.add(QueuedPayment(kind = QueuedPayment.Kind.EGUSD, from = "a", to = "c", amount = 250))
        box.add(QueuedPayment(kind = QueuedPayment.Kind.EGOC, from = "z", to = "b", amount = 9))
        val again = Outbox(f)
        assertEquals(listOf("b", "c"), again.items("a").map { it.to })
        assertEquals(QueuedPayment.Kind.EGUSD, again.items("a")[1].kind)
        assertTrue(f.readText().contains("\"egusd\""))
    }

    @Test
    fun heldAmountsCountOnlyWaitingPaymentsAndEgocFees() {
        val key = EgoKey(ByteArray(32) { 3 })
        EgoNetwork.current = EgoChain.TESTNET
        val signed = Transactions.transfer(key, EgoKey(ByteArray(32) { 4 }).address(EgoChain.TESTNET), 5_000_000, 1, 1_000, "")
        val box = Outbox(file())
        box.add(QueuedPayment(kind = QueuedPayment.Kind.EGOC, from = "a", to = "b", amount = 5_000_000, signed = signed))
        box.add(QueuedPayment(kind = QueuedPayment.Kind.EGOC, from = "a", to = "b", amount = 7, rejected = "no"))
        box.add(QueuedPayment(kind = QueuedPayment.Kind.EGUSD, from = "a", to = "b", amount = 300))
        assertEquals(5_001_000L, box.committed(QueuedPayment.Kind.EGOC, "a"))
        assertEquals(300L, box.committed(QueuedPayment.Kind.EGUSD, "a"))
        assertEquals(0L, box.committed(QueuedPayment.Kind.EGOC, "other"))
    }

    @Test
    fun updateRemoveAndClear() {
        val f = file()
        val box = Outbox(f)
        val one = QueuedPayment(kind = QueuedPayment.Kind.EGOC, from = "a", to = "b", amount = 1)
        val two = QueuedPayment(kind = QueuedPayment.Kind.EGOC, from = "a", to = "c", amount = 2)
        box.add(one)
        box.add(two)
        box.update(one.copy(rejected = "refused"))
        assertFalse(Outbox(f).items("a").first().waiting)
        box.remove(two.id)
        assertEquals(1, Outbox(f).items("a").size)
        box.removeAll("a")
        assertFalse(f.exists())
    }
}
