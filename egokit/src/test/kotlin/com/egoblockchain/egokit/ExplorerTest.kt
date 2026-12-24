package com.egoblockchain.egokit

import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

class ExplorerTest {
    private val owner = "egot1yruwq2gw9jq7gzn6dedlpf5ce4tw4tekxyn2mqgg"
    private val cid = "egocid14b64d9ef9cb1a5a7dd619bc4400576dfda77d4db8ba4370a3b4d1e0175b0974d"
    private val goodSig = "d642c1c723afbb38da5e9ae6c7d90a0cf344b16b2aecf2348bd122fa8f82391a980b78180874cad2b4fb3e450518c67d8f9d0fabd67d3ca2874290e9dc2da00e"
    private val pubkey = "6e7a1cdd29b0b78fd13af4c5598feff4ef2a97166e3ca6f2e4fbfccd80505bf1"

    @Before
    fun testnet() {
        EgoNetwork.current = EgoChain.TESTNET
    }

    private fun manifest(signature: String = goodSig) = EoManifest(
        owner, "myshop", "myshop.eo", listOf(EoSiteFile("/index.html", cid, "text/html", 14)), 1_800_000_000, pubkey, signature,
    )

    @Test
    fun theDesktopVectorsMatch() {
        assertEquals(cid, EoSites.cid("<h1>hello</h1>".toByteArray()))
        assertEquals(owner, EgoAddress.of(Hex.decode(pubkey)!!, EgoChain.TESTNET))
        val expected = "ego/site-manifest/v1\n$owner\nmyshop\nmyshop.eo\n1800000000\n/index.html\t$cid\ttext/html\t14\n"
        assertEquals(expected, String(EoSites.signingBytes(manifest())))
        assertTrue(EoSites.verify(manifest(), "myshop", owner))
    }

    @Test
    fun aForgedOrMisplacedFileListIsRefused() {
        assertFalse(EoSites.verify(manifest(), "othershop", owner))
        assertFalse(EoSites.verify(manifest(), "myshop", "egot1someoneelse"))
        assertFalse(EoSites.verify(manifest("0".repeat(128)), "myshop", owner))
        val swapped = manifest().copy(files = listOf(EoSiteFile("/index.html", "egocid1" + "a".repeat(64), "text/html", 14)))
        assertFalse(EoSites.verify(swapped, "myshop", owner))
    }

    @Test
    fun namesAreCheckedLikeTheDesktop() {
        assertEquals("myshop", EoSites.name(" MyShop.eo "))
        assertEquals("my-shop", EoSites.name("my-shop"))
        assertNull(EoSites.name("ab"))
        assertNull(EoSites.name("-shop"))
        assertNull(EoSites.name("a.b.eo"))
        assertNull(EoSites.name("shöp"))
    }

    @Test
    fun pathsFindTheirFiles() {
        val files = listOf("/index.html", "/about.html", "/docs/index.html", "/css/style.css").map { EoSiteFile(it, cid, "", 1) }
        val m = EoManifest(owner, "myshop", "myshop.eo", files, 1, "", "")
        assertEquals("/index.html", EoSites.lookup(m, "/")?.path)
        assertEquals("/about.html", EoSites.lookup(m, "/about.html?x=1")?.path)
        assertEquals("/docs/index.html", EoSites.lookup(m, "/docs/")?.path)
        assertEquals("/docs/index.html", EoSites.lookup(m, "/docs")?.path)
        assertEquals("/index.html", EoSites.lookup(m, "/shop/cart")?.path)
        assertNull(EoSites.lookup(m, "/missing.png"))
        assertEquals("text/css", EoSites.mime(files[3]))
    }

    @Test
    fun typedAddressesBecomeSitesOrSearches() {
        assertEquals(ExplorerTarget.Eo("myshop", "/"), EoSites.target("myshop.eo"))
        assertEquals(ExplorerTarget.Eo("myshop", "/about.html"), EoSites.target("MyShop.eo/about.html"))
        assertEquals(ExplorerTarget.Eo("myshop", "/a"), EoSites.target("http://myshop.eo/a"))
        assertEquals(ExplorerTarget.Web("https://google.com"), EoSites.target("google.com"))
        assertEquals(ExplorerTarget.Web("https://example.org/x"), EoSites.target("http://example.org/x"))
        assertEquals(ExplorerTarget.Web("https://www.google.com/search?q=ego%20blockchain"), EoSites.target("ego blockchain"))
        assertNull(EoSites.target("  "))
        assertEquals("myshop.eo", EoSites.display(EoSites.url("myshop")))
        assertEquals("myshop.eo/about.html", EoSites.display(EoSites.url("myshop", "/about.html")))
        assertEquals("https://google.com", EoSites.display("https://google.com/"))
        assertEquals("eo://myshop/a%20b", EoSites.url("myshop", "/a b"))
        assertEquals("myshop.eo/about?x=1", EoSites.display(EoSites.url("myshop", "/about?x=1")))
        assertEquals("myshop.eo/about?x=1", EoSites.display(EoSites.webUrl("myshop", "/about?x=1")))
        assertEquals("https://myshop.eo/a%20b", EoSites.webUrl("myshop", "/a b"))
        assertEquals("myshop", EoSites.siteOf("https://myshop.eo/x"))
        assertNull(EoSites.siteOf("https://google.com/"))
        val odd = EoSites.target("myshop.eo/a|b") as ExplorerTarget.Eo
        assertEquals("https://myshop.eo/a%7Cb", EoSites.webUrl(odd.name, odd.path))
    }

    private val notary = "bb5be9c7f0d1569d602bd759b289b2a9b83b1258"
    private val sender = "egot1yzskw067qn4f8zwyh4vzxljxtv79mph8nyd3tc5p"
    private val first = "sha256:5b2c1ec38435b11383b53f001c7addc676395e228a1ac345a5f9cccaca593e16"
    private val second = "sha256:e125f63ca6034bacf8281214c1627a7d1b6ae6e0cf94a02066f0143a738520ae"
    private val vectorArgs = "7368613235363a35623263316563333834333562313133383362353366303031633761646463363736333935653232386131616333343561356639636363616361353933653136207368613235363a65313235663633636136303334626163663832383132313463313632376137643162366165366530636639346130323036366630313433613733383532306165"

    @Test
    fun theNotarizeCallAcceptedOnChainRebuildsExactly() {
        val args = ContractCalls.text("$first $second")
        assertEquals(vectorArgs, args.hex)
        val memo = ContractCalls.memo("notarize", args.hex)
        assertEquals("call:notarize:677933e22ab7737c", memo)
        val bytes = Transactions.signingBytesV3(sender, notary, 0, 349, 1_796_688_904, 1, 600_000, 0, "call", memo)
        assertEquals("0xf194d30910e96596bf2551b938235b9cef37bde8fc1c3c5d0a55a5e3a99d3c9a", "0x" + Hex.encode(Blake2s.hash(bytes)))
    }

    @Test
    fun noArgumentsHashTheEmptyText() {
        assertEquals("call:ping:af1349b9f5f9a1a6", ContractCalls.memo("ping", ""))
        assertEquals(ContractArgs.empty, ContractCalls.decode(null, null))
        assertEquals(ContractArgs.empty, ContractCalls.decode("none", JsonPrimitive("ignored")))
    }

    @Test
    fun textIsItsUtf8BytesAndShowsQuoted() {
        val hello = ContractCalls.decode("text", JsonPrimitive("hello"))
        assertEquals("68656c6c6f", hello.hex)
        assertEquals("\"hello\"", hello.shown)
        assertEquals("hello", hello.text)
        assertEquals("call:say:3341faaba98acf8a", ContractCalls.memo("say", hello.hex))
        assertEquals("c3a9", ContractCalls.text("é").hex)
        assertEquals("\"" + "a".repeat(300) + "…\"", ContractCalls.text("a".repeat(301)).shown)
        assertEquals("\"" + "a".repeat(300) + "\"", ContractCalls.text("a".repeat(300)).shown)
        ContractCalls.text("a".repeat(16 * 1024))
        assertThrows(ContractCallError::class.java) { ContractCalls.text("a".repeat(16 * 1024 + 1)) }
    }

    @Test
    fun numbersAreEightBytesLittleEndianEach() {
        val two = ContractCalls.decode("u64", JsonArray(listOf(JsonPrimitive("1"), JsonPrimitive("2"))))
        assertEquals("01000000000000000200000000000000", two.hex)
        assertEquals("1, 2", two.shown)
        assertEquals("call:add:239b8b53a00ffb25", ContractCalls.memo("add", two.hex))
        assertEquals("2a00000000000000", ContractCalls.decode("u64", JsonArray(listOf(JsonPrimitive(42)))).hex)
        assertEquals("ffffffffffffffff", ContractCalls.numbers(listOf("18446744073709551615")).hex)
        assertEquals("7", ContractCalls.numbers(listOf(" 7 ")).shown)
        assertEquals("", ContractCalls.numbers(emptyList()).hex)
        for (bad in listOf("-1", "-0", "1.5", "1e+21", "18446744073709551616", "", "x")) {
            assertThrows(bad, ContractCallError::class.java) { ContractCalls.numbers(listOf(bad)) }
        }
        ContractCalls.numbers(List(64) { "1" })
        assertThrows(ContractCallError::class.java) { ContractCalls.numbers(List(65) { "1" }) }
        assertThrows(ContractCallError::class.java) { ContractCalls.decode("u64", JsonPrimitive("5")) }
    }

    @Test
    fun hexIsLowercasedWithoutItsPrefix() {
        val h = ContractCalls.decode("hex", JsonPrimitive("0xABcd"))
        assertEquals("abcd", h.hex)
        assertEquals("hex abcd", h.shown)
        assertEquals("ab", ContractCalls.hex("0x0xab").hex)
        assertEquals("", ContractCalls.hex("").hex)
        assertEquals("hex " + "ab".repeat(32) + "…", ContractCalls.hex("ab".repeat(33)).shown)
        ContractCalls.hex("0".repeat(32 * 1024))
        for (bad in listOf("abc", "zz", "0Xab", "0".repeat(32 * 1024 + 2))) {
            assertThrows(ContractCallError::class.java) { ContractCalls.hex(bad) }
        }
        assertThrows(ContractCallError::class.java) { ContractCalls.decode("bytes", JsonPrimitive("ab")) }
    }

    @Test
    fun fingerprintsGetTheirOwnRows() {
        val both = ContractCalls.view("$first $second")
        assertEquals(listOf(first, second), both.fingerprints)
        assertEquals("", both.rest)
        val mixed = ContractCalls.view("scan of $first  page 2")
        assertEquals(listOf(first), mixed.fingerprints)
        assertEquals("scan of page 2", mixed.rest)
        assertEquals(emptyList<String>(), ContractCalls.view("sha256:abc").fingerprints)
        assertEquals(emptyList<String>(), ContractCalls.view(first.uppercase()).fingerprints)
    }

    @Test
    fun aContractCallGoesToTheContractItRunsOn() {
        val key = EgoKey(ByteArray(32) { 7 })
        val tx = Transactions.contractCall(key, notary, "notarize", vectorArgs, nonce = 5, timestamp = 1_800_000_000)
        assertEquals(notary, tx.to)
        assertEquals(notary, tx.contractAddr)
        assertEquals("notarize", tx.entrypoint)
        assertEquals(vectorArgs, tx.callArgs)
        assertEquals(0L, tx.amount)
        assertEquals(600_000L, tx.feeUegoc)
        assertEquals("call", tx.txType)
        assertEquals(3, tx.txVersion)
        assertEquals("call:notarize:677933e22ab7737c", tx.memo)
        val bytes = Transactions.signingBytesV3(key.address, notary, 0, 5, 1_800_000_000, EgoNetwork.chainId, 600_000, 0, "call", "call:notarize:677933e22ab7737c")
        assertEquals("0x" + Hex.encode(Blake2s.hash(bytes)), tx.hash)
        val json = egoJson.parseToJsonElement(egoJson.encodeToString(SignedTransaction.serializer(), tx)).jsonObject
        assertEquals(notary, json["contract_addr"]?.jsonPrimitive?.content)
        assertEquals("notarize", json["entrypoint"]?.jsonPrimitive?.content)
        assertEquals(vectorArgs, json["call_args"]?.jsonPrimitive?.content)
        assertEquals("call", json["tx_type"]?.jsonPrimitive?.content)
    }

    @Test
    fun badCallsAreRefusedBeforeSigning() {
        val key = EgoKey(ByteArray(32) { 7 })
        fun call(contract: String, fn: String, args: String) = Transactions.contractCall(key, contract, fn, args, nonce = 1)
        assertEquals(ContractCallError.badContract, assertThrows(ContractCallError::class.java) { call("not-a-contract", "notarize", "") })
        assertEquals(ContractCallError.badContract, assertThrows(ContractCallError::class.java) { call(notary.uppercase(), "notarize", "") })
        assertEquals(ContractCallError.badFunction, assertThrows(ContractCallError::class.java) { call(notary, "no-dash", "") })
        assertEquals(ContractCallError.badFunction, assertThrows(ContractCallError::class.java) { call(notary, "", "") })
        assertEquals(ContractCallError.badFunction, assertThrows(ContractCallError::class.java) { call(notary, "f".repeat(65), "") })
        assertThrows(ContractCallError::class.java) { call(notary, "notarize", "ABCD") }
        assertThrows(ContractCallError::class.java) { call(notary, "notarize", "abc") }
    }

    @Test
    fun transactionsWithoutContractFieldsStayTheSame() {
        val key = EgoKey(ByteArray(32) { 7 })
        val you = EgoKey(ByteArray(32) { 8 }).address
        val tx = Transactions.transfer(key, you, 5, 1, 1_000, timestamp = 1_800_000_000, version = 3)
        val json = egoJson.parseToJsonElement(egoJson.encodeToString(SignedTransaction.serializer(), tx)).jsonObject
        assertNull(json["contract_addr"])
        assertNull(json["entrypoint"])
    }

    @Test
    fun readsTakeTheFirstEightBytesLittleEndian() {
        assertEquals(42L, ContractCalls.value("2a00000000000000ff"))
        assertEquals(5L, ContractCalls.value("05"))
        assertEquals(0L, ContractCalls.value(""))
        val answer = egoJson.decodeFromString(ContractQueryResult.serializer(), "{\"success\":true,\"returnHex\":\"0300000000000000\",\"error\":null,\"ruUsed\":12}")
        assertEquals(3L, answer.value)
        assertEquals(12L, answer.ruUsed)
    }

    @Test
    fun theSiteNamesItsContractInEgoAppJson() {
        assertEquals(notary, ContractCalls.appContract("{\"contract\":\" BB5BE9C7F0D1569D602BD759B289B2A9B83B1258 \"}".toByteArray()))
        assertNull(ContractCalls.appContract("{\"contract\":\"nope\"}".toByteArray()))
        assertNull(ContractCalls.appContract("{}".toByteArray()))
        assertNull(ContractCalls.appContract("not json".toByteArray()))
    }

    @Test
    fun aSiteGetsTenRequestsAMinute() {
        val limit = SiteRateLimit(10, 60)
        val start = 1_800_000_000_000L
        for (i in 0 until 10) assertTrue(limit.allow("example", start + i * 1000L))
        assertFalse(limit.allow("example", start + 30_000))
        assertTrue(limit.allow("other", start + 30_000))
        assertTrue(limit.allow("example", start + 60_000))
        assertNotNull(limit)
    }
}
