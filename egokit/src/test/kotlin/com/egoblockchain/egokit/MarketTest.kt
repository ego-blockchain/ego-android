package com.egoblockchain.egokit

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

class MarketTest {
    @Before
    fun testnet() {
        EgoNetwork.current = EgoChain.TESTNET
    }

    private fun sell(max: Long = 5_000_000) = MarketOps.OfferBody(
        side = MarketSide.SELL, fiat = "USD", price = MarketPrice.Fixed(250_000), minMicro = 1_000_000, maxMicro = max,
        methods = listOf("bank_transfer"), paymentWindowSecs = 3_600,
    )

    @Test
    fun theBodyAndMemoMatchWhatTheChainHashes() {
        val args = CanonicalJson.encode(sell().json)
        assertEquals(
            """{"asset":"EGOC","fiat":"USD","max_micro":5000000,"methods":["bank_transfer"],"min_micro":1000000,"payment_window_secs":3600,"price":{"fixed":250000},"side":"sell","terms":""}""",
            args,
        )
        assertEquals("market:offer:76c5ee123879100190e08e51c2bc0449e0da43ace5b35fdaeb7003997289102f", MarketOps.memo(MarketOps.POST_OFFER, args))
        assertNull(MarketOps.memo("market_settle", args))
    }

    @Test
    fun aMarginPriceAndCountryEncodeAsTheChainReadsThem() {
        val b = sell().copy(price = MarketPrice.MarginBps(-150), country = "DE")
        val args = CanonicalJson.encode(b.json)
        assertTrue(args.contains(""""price":{"margin_bps":-150}"""))
        assertTrue(args.contains(""""country":"DE""""))
        assertEquals("""{"offer_id":"0xab"}""", CanonicalJson.encode(MarketOps.offerRef("0xab")))
    }

    @Test
    fun theOperationGoesToTheEscrowAndMovesNoCoins() {
        val key = EgoKey(ByteArray(32) { 7 })
        val tx = MarketOps.operation(key, MarketOps.POST_OFFER, sell().json, 4, 2_000)
        assertEquals(MarketOps.escrowAddress, tx.to)
        assertEquals(0L, tx.amount)
        assertEquals("market_offer", tx.txType)
        assertEquals(MarketOps.memo(MarketOps.POST_OFFER, tx.callArgs), tx.memo)
    }

    @Test
    fun problemsAreCaughtBeforePosting() {
        assertNull(MarketOps.problem(sell(), 10_000_000))
        assertNotNull(MarketOps.problem(sell(max = 20_000_000), 10_000_000))
        assertEquals("Pick at least one payment method.", MarketOps.problem(sell().copy(methods = emptyList()), null))
        assertNotNull(MarketOps.problem(sell().copy(minMicro = 500_000), null))
        assertNotNull(MarketOps.problem(sell().copy(price = MarketPrice.MarginBps(100), fiat = "EUR"), null))
        assertNotNull(MarketOps.problem(sell().copy(paymentWindowSecs = 60), null))
        assertNull(MarketOps.problem(sell().copy(side = MarketSide.BUY, maxMicro = 50_000_000), 0))
        assertNotNull(MarketOps.problem(sell().copy(terms = "a\u0007b"), null))
        assertNull(MarketOps.problem(sell().copy(terms = "line one\nline two"), null))
    }

    @Test
    fun offersDecodeTheNodeFormat() {
        val json = """
        {"offers":[{"offer":{"id":"o1","maker":"egot1abc","side":"sell","asset":"EGOC","fiat":"USD","price":{"fixed":1250000},"min_micro":10000000,"max_micro":500000000,"methods":["wise","revolut"],"country":null,"terms":"Fast","payment_window_secs":1800,"created_height":10,"created_at":1800000000,"expires_at":1800600000,"closed_height":null,"maker_key":"aa"},"open":true,"maker_profile":{"completed":12,"partners":9,"positive":11,"neutral":1,"negative":0,"volume_uegoc":5000000,"disputes_lost":0,"first_trade_at":1790000000}},
        {"offer":{"id":"o2","maker":"egot1def","side":"sell","asset":"EGOC","fiat":"EUR","price":{"margin_bps":-150},"min_micro":1,"max_micro":2,"methods":[],"terms":"","payment_window_secs":900,"created_height":11,"created_at":1800000001,"expires_at":1800600001},"open":false,"maker_profile":{}}],"next":null}
        """.trimIndent()
        val page = egoJson.decodeFromString(OfferPage.serializer(), json)
        assertEquals(2, page.offers.size)
        assertEquals(MarketPrice.Fixed(1_250_000), page.offers[0].offer.price)
        assertEquals(92, page.offers[0].makerProfile.positivePercent)
        assertEquals(MarketPrice.MarginBps(-150), page.offers[1].offer.price)
        assertNull(page.offers[1].makerProfile.positivePercent)
        assertEquals(1_970_000L, MarketPrice.MarginBps(-150).unitMicro("USD", 2.0))
        assertNull(MarketPrice.MarginBps(-150).unitMicro("EUR", 2.0))
        assertEquals(8_080L, MarketPrice.MarginBps(100).unitMicro("USD", 0.008))
        assertEquals("Market -1.5%", MarketPrice.MarginBps(-150).marginLabel)
        assertEquals("Market +2%", MarketPrice.MarginBps(200).marginLabel)
        assertEquals("Market price", MarketPrice.MarginBps(0).marginLabel)
        assertEquals(1L, MarketPrice.Fixed(1).unitMicro("EUR", 0.0))
        assertNull(MarketPrice.MarginBps(10).unitMicro("USD", 0.0))
        assertNull(MarketPrice.MarginBps(10).unitMicro("USD", Double.NaN))
        assertEquals("12 trades · 92% positive · 9 partners", page.offers[0].makerProfile.summary)
        assertEquals("New trader", page.offers[1].makerProfile.summary)
        assertNull(page.next)
    }

    @Test
    fun labelsMatchTheDesktop() {
        assertEquals("SEPA Instant", PaymentMethods.label("sepa_instant"))
        assertEquals("Local Bank X", PaymentMethods.label("local_bank-x"))
        assertEquals("30 min", paymentWindowLabel(1_800))
        assertEquals("2 h", paymentWindowLabel(7_200))
        assertEquals("90 min", paymentWindowLabel(5_400))
        assertEquals(18, Fiat.all.size)
        assertEquals(18, Fiat.all.map { it.code }.toSet().size)
    }

    @Test
    fun theAssetListMatchesEgoDesktop() {
        assertEquals(19, MarketAssets.all.size)
        assertEquals("XRP on XRP Ledger", MarketAssets.meta("XRP").label)
        assertEquals(6, MarketAssets.meta("BTC").digits)
        assertEquals(listOf("EGOC", "ADA"), MarketAssets.ordered(listOf("EGOC", "ADA")).map { it.id }.take(2))
        assertEquals(19, MarketAssets.ordered(null).size)
        assertEquals("EGOC", MarketAssets.all.first().id)
        assertEquals("USDT on Tron · TRC-20", MarketAssets.meta("USDT-TRC20").label)
        assertEquals("EGOC", MarketAssets.meta("EGOC").label)
        assertEquals(MarketAsset.Group.COINS, MarketAssets.meta("ETH").group)
        assertEquals(MarketAsset.Group.STABLECOINS, MarketAssets.meta("USDC-SPL").group)
        assertEquals("1,234.50 EGOC", MarketAssets.amount(1_234_500_000, "EGOC", java.util.Locale.US))
        assertEquals("0.000001 BTC", MarketAssets.amount(1, "BTC", java.util.Locale.US))
        assertEquals("1.2500 USD", Fiat.formatUnitPrice(1_250_000, "USD", java.util.Locale.US))
        assertEquals("1,000 JPY", Fiat.format(1_000_000_000, "JPY", java.util.Locale.US))
    }

    @Test
    fun marketParamsDecodeWithMissingFields() {
        val p = egoJson.decodeFromString(MarketParams.serializer(), """{"active":true,"ready_assets":["EGOC"]}""")
        assertTrue(p.active)
        assertEquals(0L, p.escrowHeldUegoc)
        assertTrue(p.isComingSoon("BTC"))
        assertEquals(false, egoJson.decodeFromString(MarketParams.serializer(), "{}").isComingSoon("BTC"))
    }
}
