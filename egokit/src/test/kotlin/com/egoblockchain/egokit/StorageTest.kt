package com.egoblockchain.egokit

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import java.io.File
import java.util.UUID

class StorageTest {
    private val me = "egot1me"
    private val cent = 10_000L

    @Before
    fun testnet() {
        EgoNetwork.current = EgoChain.TESTNET
    }

    private fun item(to: String, amount: Long, memo: String, at: Long, type: String, confirmed: Boolean = true, from: String = me, height: Long = 10) =
        HistoryItem("0x$at", from, to, amount, at, memo, type, if (confirmed) height else null)

    private fun egusd(memo: String, at: Long, confirmed: Boolean = true, from: String = me) =
        item(EgoStorage.feeSink, 0, memo, at, "credits_pay", confirmed, from)

    private fun plan(id: String) = EgoStorage.plans.first { it.id == id }

    @Test
    fun planMemosMatchEgoDesktop() {
        val pro = plan("pro")
        assertEquals("credits_pay:199:plan:Pro:monthly", EgoStorage.planMemo(pro, EgoStorage.Billing.MONTHLY))
        assertEquals("credits_pay:1990:plan:Pro:annual", EgoStorage.planMemo(pro, EgoStorage.Billing.ANNUAL))
        assertEquals("Ego Storage Pro – monthly ($1.99)", EgoStorage.memo(pro, EgoStorage.Billing.MONTHLY))
    }

    @Test
    fun ultraAndMegaCountOnlyFromTheirBlock() {
        fun paid(memo: String, height: Long) = EgoStorage.subscription(
            listOf(item(EgoStorage.feeSink, 0, memo, 1000, "credits_pay", height = height)), me, cent,
        )
        val at = EgoStorage.BIG_PLANS_FROM_HEIGHT
        assertNull(paid("credits_pay:799:plan:Ultra:monthly", at - 1))
        assertNull(paid("credits_pay:3999:plan:Mega:monthly", at - 1))
        assertEquals(2048L, paid("credits_pay:799:plan:Ultra:monthly", at)?.plan?.gb)
        assertEquals(10240L, paid("credits_pay:39990:plan:Mega:annual", at)?.plan?.gb)
        assertNull(paid("credits_pay:3998:plan:Mega:monthly", at))
        assertEquals("pro", paid("credits_pay:199:plan:Pro:monthly", at - 1)?.plan?.id)

        assertEquals(listOf("free", "basic", "pro", "max"), EgoStorage.openPlans(null as Set<String>?).map { it.id })
        assertEquals(4, EgoStorage.openPlans(setOf("Basic", "Pro", "Max")).size)
        assertEquals(listOf("ultra", "mega"), EgoStorage.openPlans(setOf("Basic", "Pro", "Max", "Ultra", "Mega")).map { it.id }.takeLast(2))
        assertEquals("credits_pay:39990:plan:Mega:annual", EgoStorage.planMemo(plan("mega"), EgoStorage.Billing.ANNUAL))
    }

    @Test
    fun smallPlansCostLessFromTheCutAndOnlyKnownGatewayPricesCount() {
        val basic = plan("basic")
        val cut = EgoStorage.priced(basic, EgoStorage.PRICE_CUT_FROM_HEIGHT)
        assertEquals("credits_pay:59:plan:Basic:monthly", EgoStorage.planMemo(cut, EgoStorage.Billing.MONTHLY))
        assertEquals("credits_pay:590:plan:Basic:annual", EgoStorage.planMemo(cut, EgoStorage.Billing.ANNUAL))
        assertEquals(79L, EgoStorage.priced(basic, 10).credits(EgoStorage.Billing.MONTHLY))
        assertEquals(3999L, EgoStorage.priced(plan("mega"), EgoStorage.PRICE_CUT_FROM_HEIGHT).credits(EgoStorage.Billing.MONTHLY))

        val listing = EgoStorage.listing(listOf(
            EgoStorage.ListedRow("Basic", "monthly", 0.59), EgoStorage.ListedRow("Basic", "annual", 5.90),
            EgoStorage.ListedRow("Pro", "monthly", 0.01), EgoStorage.ListedRow("Pro", "annual", 0.10),
            EgoStorage.ListedRow("Max", "monthly", 3.99), EgoStorage.ListedRow("Max", "annual", 39.90),
        ))
        val open = EgoStorage.openPlans(listing)
        assertEquals(59L, open.first { it.id == "basic" }.credits(EgoStorage.Billing.MONTHLY))
        assertEquals(199L, open.first { it.id == "pro" }.credits(EgoStorage.Billing.MONTHLY))
        assertEquals(3990L, open.first { it.id == "max" }.credits(EgoStorage.Billing.ANNUAL))
        assertEquals(79L, EgoStorage.openPlans(null as EgoStorage.Listing?).first { it.id == "basic" }.credits(EgoStorage.Billing.MONTHLY))

        val old = EgoStorage.subscription(listOf(egusd("credits_pay:79:plan:Basic:monthly", 0)), me, null)!!
        assertEquals(59L, EgoStorage.current(old.plan, open).credits(EgoStorage.Billing.MONTHLY))
        assertNull(old.renewalShortfall(59, open))
        assertEquals(20L, old.renewalShortfall(59))
        assertNull(EgoStorage.subscription(listOf(egusd("credits_pay:59:plan:Basic:monthly", 0)), me, null))
    }

    @Test
    fun newestValidPlanSetsTheQuota() {
        val history = listOf(
            egusd("credits_pay:79:plan:Basic:monthly", 1_000),
            egusd("credits_pay:4990:plan:Max:annual", 2_000),
            egusd("credits_pay:199:plan:Pro:monthly", 3_000, from = "egot1someoneelse"),
            item(EgoStorage.poolAddress, 5_000_000, "photo.jpg | 3 blocks", 4_000, "store_data"),
        )
        val sub = EgoStorage.subscription(history, me, cent)!!
        assertEquals("max", sub.plan.id)
        assertEquals(EgoStorage.Billing.ANNUAL, sub.billing)
        assertEquals(1024L * 1_000_000_000, EgoStorage.quotaBytes(sub, 2_100))
    }

    @Test
    fun underpaidOrMislabelledPlansDontCount() {
        val history = listOf(
            egusd("credits_pay:1:plan:Max:monthly", 1),
            egusd("credits_pay:999:plan:Gold:monthly", 2),
            item(EgoStorage.poolAddress, 1, "Ego Storage Max – monthly ($4.99)", 3, "transfer"),
            item(EgoStorage.poolAddress, 999_000_000, "please give me Max", 4, "transfer"),
        )
        assertNull(EgoStorage.subscription(history, me, cent))
    }

    @Test
    fun egocPlansCountWhenTheyPaidAtLeastHalf() {
        val enough = item(EgoStorage.poolAddress, 100_000_000, "Ego Storage Pro – monthly ($1.99)", 5, "transfer")
        val short = item(EgoStorage.poolAddress, 99_000_000, "Ego Storage Pro – monthly ($1.99)", 5, "transfer")
        assertEquals("pro", EgoStorage.subscription(listOf(enough), me, cent)?.plan?.id)
        assertNull(EgoStorage.subscription(listOf(short), me, cent))
        assertNull(EgoStorage.subscription(listOf(enough), me, null))
    }

    @Test
    fun lapsedPlanKeepsSpaceThroughGraceThenFallsToFree() {
        val sub = EgoStorage.subscription(listOf(egusd("credits_pay:199:plan:Pro:monthly", 0)), me, null)!!
        val month = EgoStorage.Billing.MONTHLY.seconds
        assertTrue(sub.active(month - 1))
        assertTrue(sub.inGrace(month + 10))
        assertEquals(200L * 1_000_000_000, EgoStorage.quotaBytes(sub, month + 10))
        assertEquals(EgoStorage.FREE_BYTES, EgoStorage.quotaBytes(sub, month + EgoStorage.GRACE_SECONDS + 1))
    }

    @Test
    fun renewalWarningCoversTheLastTenDaysOfAPaidPlan() {
        val sub = EgoStorage.subscription(listOf(egusd("credits_pay:199:plan:Pro:monthly", 0)), me, null)!!
        val end = sub.expiresAt
        assertFalse(sub.renewsSoon(end - 10 * 86_400 - 1))
        assertTrue(sub.renewsSoon(end - 10 * 86_400))
        assertTrue(sub.renewsSoon(end - 1))
        assertFalse(sub.renewsSoon(end))
        assertEquals(49L, sub.renewalShortfall(150))
        assertNull(sub.renewalShortfall(199))

        val unconfirmed = EgoStorage.subscription(listOf(egusd("credits_pay:199:plan:Pro:monthly", 0, confirmed = false)), me, null)!!
        assertFalse(unconfirmed.renewsSoon(end - 1))
    }

    @Test
    fun unconfirmedPaymentDoesNotRaiseTheQuotaYet() {
        val sub = EgoStorage.subscription(listOf(egusd("credits_pay:199:plan:Pro:monthly", 0, confirmed = false)), me, null)!!
        assertFalse(sub.confirmed)
        assertEquals(EgoStorage.FREE_BYTES, EgoStorage.quotaBytes(sub, 10))
        assertEquals(EgoStorage.FREE_BYTES, EgoStorage.quotaBytes(null, 10))
    }

    @Test
    fun planPaymentIsEgusdToTheFeeSink() {
        val key = EgoKey(ByteArray(32) { 3 })
        val tx = Transactions.storagePlan(key, EgoStorage.plans[1], EgoStorage.Billing.MONTHLY, nonce = 4, fee = 1_000)
        assertEquals(EgoStorage.feeSink, tx.to)
        assertEquals(0L, tx.amount)
        assertEquals("credits_pay:79:plan:Basic:monthly", tx.memo)
        assertEquals("credits_pay", tx.txType)
        assertThrows(TransactionError::class.java) {
            Transactions.storagePlan(key, EgoStorage.plans[0], EgoStorage.Billing.MONTHLY, nonce = 4, fee = 1)
        }
    }

    @Test
    fun filesRoundTripAcrossBlocks() {
        val plain = ByteArray(EgoStorage.BLOCK_SIZE * 2 + 777) { (it * 31).toByte() }
        val file = FileCrypto.encrypt(plain)
        assertEquals(3, file.blocks.size)
        assertTrue(file.cid.startsWith("egomfd1"))
        assertEquals("", file.manifest.fileName)
        val store = file.blocks.associate { it.cid to it.sealed }
        assertTrue(plain.contentEquals(FileCrypto.decrypt(file.manifest, file.key) { store[it] }))
        assertNotEquals(file.cid, FileCrypto.encrypt(plain).cid)
    }

    @Test
    fun tamperedOrMissingBlocksAreCaught() {
        val file = FileCrypto.encrypt("hello ego storage".toByteArray())
        val tampered = file.blocks[0].sealed.copyOf()
        tampered[0] = (tampered[0].toInt() xor 1).toByte()
        val e = assertThrows(StorageError::class.java) { FileCrypto.decrypt(file.manifest, file.key) { tampered } }
        assertEquals(StorageError.corrupt.message, e.message)
        assertThrows(StorageError::class.java) { FileCrypto.decrypt(file.manifest, file.key) { null } }
        assertThrows(StorageError::class.java) { FileCrypto.decrypt(file.manifest, ByteArray(32) { 9 }) { file.blocks[0].sealed } }
    }

    @Test
    fun shareLinksUseEgoDesktopsFormat() {
        val link = EgoShareLink("egomfd1abc", ByteArray(32) { 0xab.toByte() }, "Beach 🌊.jpg", me)
        assertTrue(link.text.startsWith("egoshare1:egomfd1abc:abab"))
        assertEquals(link, EgoShareLink.parse(link.text))
        assertNull(EgoShareLink.parse("egoshare2:x"))
    }

    @Test
    fun storageRequestsSignWhatTheGatewayChecks() {
        assertEquals(
            "ego/storage-block/v1\negot1me\negoblk1aa\n42",
            String(StorageRequest.signingBytes(StorageRequest.BLOCK_DOMAIN, "egot1me", "egoblk1aa", 42)),
        )
        val key = EgoKey(ByteArray(32) { 2 })
        val bytes = StorageRequest.signingBytes(StorageRequest.DELETE_DOMAIN, key.address, "egomfd1bb", 7)
        assertTrue(EgoKey.verify(key.sign(bytes), bytes, key.publicKey))
    }

    @Test
    fun manifestBytesAreStableSoTheGatewayGetsTheSameId() {
        val file = FileCrypto.encrypt(ByteArray(1000) { 1 })
        val reopened = egoJson.decodeFromString(StorageManifest.serializer(), String(file.manifest.data))
        assertTrue(reopened.data.contentEquals(file.manifest.data))
        assertEquals(file.cid, reopened.cid)
        val text = String(file.manifest.data)
        assertTrue(text, text.startsWith("{\"blocks\":[{\"block_cid\":\"egoblk1"))
        assertTrue(text, text.endsWith("\"file_name\":\"\",\"total_size\":1000}"))
    }

    @Test
    fun libraryIsSealedWithTheWalletSeed() {
        val file = File(System.getProperty("java.io.tmpdir"), "library-${UUID.randomUUID()}")
        try {
            val seed = ByteArray(32) { 5 }
            val library = FileLibrary(file, seed)
            library.add(LibraryFile.of(FileCrypto.encrypt("a".toByteArray()), "clip.MOV"))
            library.add(LibraryFile.of(FileCrypto.encrypt("bb".toByteArray()), "notes.pdf"))
            assertEquals(listOf("notes.pdf", "clip.MOV"), FileLibrary(file, seed).files.map { it.name })
            assertEquals(listOf(LibraryFile.Kind.DOCUMENT, LibraryFile.Kind.VIDEO), FileLibrary(file, seed).files.map { it.kind })
            assertEquals(3L, FileLibrary(file, seed).usedBytes)
            assertTrue(FileLibrary(file, ByteArray(32) { 6 }).files.isEmpty())
            assertFalse(String(file.readBytes(), Charsets.ISO_8859_1).contains("notes"))
        } finally {
            file.delete()
        }
    }

    private val first = ByteArray(2500) { ((it * 7 + 3) % 256).toByte() }
    private val second = ByteArray(2500) { ((it * 13 + 1) % 256).toByte() }

    @Test
    fun theRecordMatchesWhatTheNodeWorksOut() {
        val r = StorageRecord.record("egomfd1test", listOf(first, second))
        assertEquals("99ab8af962f138bf5869373cff059a8683962ca2ed3b9b81876062c04ab31281", r.commD)
        assertEquals(5L, r.nRealLeaves)
        assertEquals(8L, r.nPaddedLeaves)
        assertEquals(5000L, r.bytes)
        val body = StorageRecord.body(r)
        assertEquals(
            "{\"bytes\":5000,\"cid\":\"egomfd1test\",\"comm_d\":\"99ab8af962f138bf5869373cff059a8683962ca2ed3b9b81876062c04ab31281\",\"n_padded_leaves\":8,\"n_real_leaves\":5}",
            body,
        )
        assertEquals("storage_file:0c29394d1bb6f1feb85d6194f9de3fc73edae25cf657d1cbe348afd6c97a5ce4", StorageRecord.memo(body, false))
    }

    @Test
    fun piecesRunAcrossBlockBoundaries() {
        val whole = first + second
        val split = StorageRecord.record("x", listOf(whole.copyOfRange(0, 1), whole.copyOfRange(1, 2048), whole.copyOfRange(2048, whole.size)))
        assertEquals(StorageRecord.record("x", listOf(whole)), split)
    }

    @Test
    fun onePieceIsItsOwnRoot() {
        val r = StorageRecord.record("x", listOf(ByteArray(10) { it.toByte() }))
        assertEquals("87fcf07cac5be3c91735b34e535c67286e4e7a63bf152d95f2cf4cd1a244758b", r.commD)
        assertEquals(1L, r.nRealLeaves)
        assertEquals(1L, r.nPaddedLeaves)
    }

    @Test
    fun aRemovalNamesOnlyTheFile() {
        val body = StorageRecord.body(StorageRecord.Record.removal("egomfd1gone"))
        assertEquals("{\"bytes\":0,\"cid\":\"egomfd1gone\",\"comm_d\":\"\",\"n_padded_leaves\":0,\"n_real_leaves\":0}", body)
        assertTrue(StorageRecord.memo(body, true).startsWith("storage_file:delete:"))
    }

    @Test
    fun mintingMatchesTheChainsFormula() {
        assertEquals(50L, EGUSD.credits(1_000_000, 500_000))
        assertEquals(0L, EGUSD.credits(19_999, 500_000))
        assertEquals(1L, EGUSD.credits(20_000, 500_000))
        assertEquals(Long.MAX_VALUE / 10_000, EGUSD.credits(Long.MAX_VALUE, 1_000_000))
    }

    @Test
    fun egusdTransactionsCarryTheMemosValidatorsExpect() {
        val key = EgoKey(ByteArray(32) { 7 })
        val other = EgoKey(ByteArray(32) { 8 }).address
        val mint = Transactions.creditsMint(key, 2_000_000, 412_345, nonce = 3, fee = 1_000, timestamp = 1_800_000_000)
        assertEquals(EGUSD.burnAddress, mint.to)
        assertEquals("credits_mint", mint.txType)
        assertEquals("credits_mint:412345", mint.memo)
        assertEquals(2_000_000L, mint.amount)

        val pay = Transactions.creditsPay(key, other, 1_250, nonce = 4, fee = 1_000, timestamp = 1_800_000_000)
        assertEquals(0L, pay.amount)
        assertEquals("credits_pay", pay.txType)
        assertEquals("credits_pay:1250", pay.memo)
        assertThrows(TransactionError::class.java) { Transactions.creditsPay(key, key.address, 1, nonce = 5, fee = 1_000) }
        assertThrows(TransactionError::class.java) { Transactions.creditsPay(key, other, 0, nonce = 5, fee = 1_000) }
    }

    @Test
    fun dollarsAreReadAndWrittenInCents() {
        assertEquals("$12.34", EGUSD.format(1_234))
        assertEquals("$0.05", EGUSD.format(5))
        assertEquals(1_234L, EGUSD.parse("12.34"))
        assertEquals(300L, EGUSD.parse("$3"))
        assertEquals(50L, EGUSD.parse("0.5"))
        assertEquals(5L, EGUSD.parse(".05"))
        for (bad in listOf("", "0", "1.234", "abc", "1.2.3", "-1")) assertNull(bad, EGUSD.parse(bad))
    }
}
