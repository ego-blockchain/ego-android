package com.egoblockchain.egokit

import kotlinx.serialization.KSerializer
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.SerializationException
import kotlinx.serialization.descriptors.SerialDescriptor
import kotlinx.serialization.descriptors.buildClassSerialDescriptor
import kotlinx.serialization.encoding.Decoder
import kotlinx.serialization.encoding.Encoder
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonDecoder
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonEncoder
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.longOrNull
import kotlinx.serialization.json.put
import java.text.NumberFormat
import java.util.Locale

@Serializable
enum class MarketSide {
    @SerialName("sell") SELL,
    @SerialName("buy") BUY;

    val raw: String get() = if (this == SELL) "sell" else "buy"
}

@Serializable(with = MarketPriceSerializer::class)
sealed class MarketPrice {
    data class Fixed(val micro: Long) : MarketPrice()
    data class MarginBps(val bps: Int) : MarketPrice()

    fun unitMicro(fiat: String, egocUsd: Double): Long? = when (this) {
        is Fixed -> micro
        is MarginBps -> {
            if (fiat != "USD") {
                null
            } else {
                val m = egocUsd * 1_000_000 * (1 + bps.toDouble() / 10_000)
                if (!m.isFinite() || m < 1 || m >= Long.MAX_VALUE.toDouble()) null else Math.round(m)
            }
        }
    }

    val marginLabel: String?
        get() {
            if (this !is MarginBps) return null
            if (bps == 0) return "Market price"
            val pct = bps.toDouble() / 100
            val text = String.format(Locale.ROOT, "%.2f", pct).replace(Regex("\\.?0+$"), "")
            return "Market ${if (pct > 0) "+" else ""}$text%"
        }

    val json: JsonElement
        get() = when (this) {
            is Fixed -> buildJsonObject { put("fixed", micro) }
            is MarginBps -> buildJsonObject { put("margin_bps", bps) }
        }
}

object MarketPriceSerializer : KSerializer<MarketPrice> {
    override val descriptor: SerialDescriptor = buildClassSerialDescriptor("com.egoblockchain.egokit.MarketPrice")

    override fun deserialize(decoder: Decoder): MarketPrice {
        val o = (decoder as JsonDecoder).decodeJsonElement().jsonObject
        (o["fixed"] as? JsonPrimitive)?.longOrNull?.let { return MarketPrice.Fixed(it) }
        (o["margin_bps"] as? JsonPrimitive)?.intOrNull?.let { return MarketPrice.MarginBps(it) }
        throw SerializationException("unknown price")
    }

    override fun serialize(encoder: Encoder, value: MarketPrice) {
        (encoder as JsonEncoder).encodeJsonElement(value.json)
    }
}

@Serializable
data class MarketOffer(
    val id: String,
    val maker: String,
    val side: MarketSide,
    val asset: String,
    val fiat: String,
    val price: MarketPrice,
    @SerialName("min_micro") val minMicro: Long,
    @SerialName("max_micro") val maxMicro: Long,
    val methods: List<String> = emptyList(),
    val country: String? = null,
    val terms: String = "",
    @SerialName("payment_window_secs") val paymentWindowSecs: Long,
    @SerialName("created_at") val createdAt: Long,
    @SerialName("expires_at") val expiresAt: Long,
) {
    fun unitPriceMicro(egocUsd: Double): Long? {
        if (price is MarketPrice.MarginBps && asset != "EGOC") return null
        return price.unitMicro(fiat, egocUsd)
    }
}

@Serializable
data class MakerProfile(
    val completed: Long = 0,
    val partners: Long = 0,
    val positive: Long = 0,
    val neutral: Long = 0,
    val negative: Long = 0,
    @SerialName("volume_uegoc") val volumeUegoc: Long = 0,
    @SerialName("disputes_lost") val disputesLost: Long = 0,
    @SerialName("first_trade_at") val firstTradeAt: Long? = null,
) {
    val positivePercent: Int?
        get() {
            val rated = positive + neutral + negative
            if (rated <= 0) return null
            return Math.round(positive.toDouble() / rated.toDouble() * 100).toInt()
        }

    val summary: String
        get() {
            if (completed <= 0) return "New trader"
            val parts = mutableListOf("$completed trade${if (completed == 1L) "" else "s"}")
            positivePercent?.let { parts.add("$it% positive") }
            if (partners > 1) parts.add("$partners partners")
            return parts.joinToString(" · ")
        }

    val goodShare: Double?
        get() {
            val rated = positive + negative
            return if (rated > 0) positive.toDouble() / rated.toDouble() else null
        }
}

data class PaymentMethod(val id: String, val label: String)

object PaymentMethods {
    val all = listOf(
        PaymentMethod("bank_transfer", "Bank transfer"),
        PaymentMethod("sepa", "SEPA"),
        PaymentMethod("sepa_instant", "SEPA Instant"),
        PaymentMethod("wise", "Wise"),
        PaymentMethod("revolut", "Revolut"),
        PaymentMethod("paypal", "PayPal"),
        PaymentMethod("zelle", "Zelle"),
        PaymentMethod("venmo", "Venmo"),
        PaymentMethod("cash_app", "Cash App"),
        PaymentMethod("interac", "Interac e-Transfer"),
        PaymentMethod("pix", "Pix"),
        PaymentMethod("upi", "UPI"),
        PaymentMethod("mpesa", "M-Pesa"),
        PaymentMethod("alipay", "Alipay"),
        PaymentMethod("cash_in_person", "Cash in person"),
    )

    fun label(id: String): String {
        all.firstOrNull { it.id == id }?.let { return it.label }
        return id.split('_', '-').filter { it.isNotEmpty() }.joinToString(" ") { it.take(1).uppercase() + it.drop(1) }
    }
}

fun paymentWindowLabel(seconds: Long): String {
    val minutes = Math.round(seconds.toDouble() / 60)
    if (minutes >= 60 && minutes % 60 == 0L) return "${minutes / 60} h"
    return "$minutes min"
}

@Serializable
data class OfferListing(
    val offer: MarketOffer,
    val open: Boolean,
    @SerialName("maker_profile") val makerProfile: MakerProfile = MakerProfile(),
) {
    val id: String get() = offer.id
}

@Serializable
data class OfferPage(val offers: List<OfferListing> = emptyList(), val next: String? = null)

data class FiatCurrency(val code: String, val name: String)

object Fiat {
    val all = listOf(
        FiatCurrency("USD", "US dollar"),
        FiatCurrency("EUR", "Euro"),
        FiatCurrency("GBP", "British pound"),
        FiatCurrency("CHF", "Swiss franc"),
        FiatCurrency("CAD", "Canadian dollar"),
        FiatCurrency("AUD", "Australian dollar"),
        FiatCurrency("JPY", "Japanese yen"),
        FiatCurrency("INR", "Indian rupee"),
        FiatCurrency("BRL", "Brazilian real"),
        FiatCurrency("MXN", "Mexican peso"),
        FiatCurrency("TRY", "Turkish lira"),
        FiatCurrency("NGN", "Nigerian naira"),
        FiatCurrency("KES", "Kenyan shilling"),
        FiatCurrency("ZAR", "South African rand"),
        FiatCurrency("AED", "UAE dirham"),
        FiatCurrency("PLN", "Polish zloty"),
        FiatCurrency("SEK", "Swedish krona"),
        FiatCurrency("ALL", "Albanian lek"),
    )

    fun decimals(code: String): Int = if (code.uppercase() in setOf("JPY", "KRW", "VND", "IDR", "CLP", "HUF", "ISK")) 0 else 2

    internal fun number(value: Double, min: Int, max: Int, locale: Locale = Locale.getDefault()): String {
        val f = NumberFormat.getNumberInstance(locale)
        f.minimumFractionDigits = min
        f.maximumFractionDigits = max
        return f.format(value)
    }

    fun format(micro: Long, code: String, locale: Locale = Locale.getDefault()): String {
        val d = decimals(code)
        return "${number(micro / 1_000_000.0, d, d, locale)} $code"
    }

    fun formatUnitPrice(micro: Long, code: String, locale: Locale = Locale.getDefault()): String {
        val value = micro / 1_000_000.0
        val digits = if (value >= 100) 2 else if (value >= 1) 4 else if (value >= 0.01) 5 else 6
        return "${number(value, digits, digits, locale)} $code"
    }
}

data class MarketAsset(val id: String, val symbol: String, val chain: String, val digits: Int) {
    enum class Group(val title: String) { EGO("Ego"), STABLECOINS("Stablecoins"), COINS("Coins") }

    val group: Group
        get() = when {
            id == "EGOC" -> Group.EGO
            symbol == "USDT" || symbol == "USDC" -> Group.STABLECOINS
            else -> Group.COINS
        }

    val label: String get() = if (group == Group.EGO) symbol else "$symbol on $chain"
}

object MarketAssets {
    val all = listOf(
        MarketAsset("EGOC", "EGOC", "Ego", 2),
        MarketAsset("USDT-TRC20", "USDT", "Tron · TRC-20", 2),
        MarketAsset("USDT-ERC20", "USDT", "Ethereum · ERC-20", 2),
        MarketAsset("USDT-BEP20", "USDT", "BNB Chain · BEP-20", 2),
        MarketAsset("USDT-POLYGON", "USDT", "Polygon", 2),
        MarketAsset("USDC-ERC20", "USDC", "Ethereum · ERC-20", 2),
        MarketAsset("USDC-BEP20", "USDC", "BNB Chain · BEP-20", 2),
        MarketAsset("USDC-POLYGON", "USDC", "Polygon", 2),
        MarketAsset("ETH", "ETH", "Ethereum", 6),
        MarketAsset("BNB", "BNB", "BNB Chain", 6),
        MarketAsset("TRX", "TRX", "Tron", 2),
        MarketAsset("POL", "POL", "Polygon", 4),
        MarketAsset("USDC-SPL", "USDC", "Solana", 2),
        MarketAsset("USDT-SPL", "USDT", "Solana", 2),
        MarketAsset("SOL", "SOL", "Solana", 4),
        MarketAsset("ADA", "ADA", "Cardano", 2),
        MarketAsset("BTC", "BTC", "Bitcoin", 6),
        MarketAsset("DOGE", "DOGE", "Dogecoin", 2),
        MarketAsset("XRP", "XRP", "XRP Ledger", 2),
    )

    fun ordered(ready: List<String>?): List<MarketAsset> {
        if (ready == null) return all
        return all.filter { it.id in ready } + all.filter { it.id !in ready }
    }

    fun meta(id: String): MarketAsset = all.firstOrNull { it.id == id } ?: MarketAsset(id, id, id, 2)

    fun number(micro: Long, asset: String, locale: Locale = Locale.getDefault()): String {
        val digits = meta(asset).digits
        return Fiat.number(micro / 1_000_000.0, minOf(digits, 2), digits, locale)
    }

    fun amount(micro: Long, asset: String, locale: Locale = Locale.getDefault()): String = "${number(micro, asset, locale)} ${meta(asset).symbol}"
}

@Serializable
data class MarketParams(
    val active: Boolean = false,
    @SerialName("escrow_held_uegoc") val escrowHeldUegoc: Long = 0,
    @SerialName("active_trades") val activeTrades: Long = 0,
    @SerialName("ready_assets") val readyAssets: List<String>? = null,
) {
    fun isComingSoon(asset: String): Boolean {
        val ready = readyAssets ?: return false
        return asset !in ready
    }
}

object CanonicalJson {
    fun sorted(e: JsonElement): JsonElement = when (e) {
        is JsonObject -> JsonObject(e.entries.sortedBy { it.key }.associate { it.key to sorted(it.value) })
        is JsonArray -> JsonArray(e.map { sorted(it) })
        else -> e
    }

    fun encode(e: JsonElement): String = sorted(e).toString()
}

object MarketOps {
    val escrowAddress: String get() = EgoNetwork.system("marketescrow000000000000000000000000000")
    private const val BODY_DOMAIN = "ego/market/body/v1:"

    const val POST_OFFER = "market_offer"
    const val CLOSE_OFFER = "market_offer_close"
    private val opTypes = setOf(POST_OFFER, CLOSE_OFFER)

    const val MIN_TRADE_UEGOC: Long = 1_000_000
    const val MAX_TRADE_UEGOC: Long = 10_000_000_000_000
    const val MAX_METHODS = 8
    const val MAX_TERMS_BYTES = 1_000
    val paymentWindows: LongRange = 15L * 60..24L * 3_600
    const val MAX_MARGIN_BPS = 5_000
    const val MAX_PRICE_MICRO: Long = 1_000_000_000_000
    const val MAX_OPEN_OFFERS = 20

    fun memo(txType: String, callArgs: String): String? {
        if (txType !in opTypes) return null
        val op = txType.removePrefix("market_")
        return "market:$op:" + Hex.encode(Blake2s.hash((BODY_DOMAIN + callArgs).toByteArray(Charsets.UTF_8)))
    }

    data class OfferBody(
        val side: MarketSide,
        val asset: String = "EGOC",
        val fiat: String,
        val price: MarketPrice,
        val minMicro: Long,
        val maxMicro: Long,
        val methods: List<String>,
        val country: String? = null,
        val terms: String = "",
        val paymentWindowSecs: Long,
    ) {
        val json: JsonElement
            get() = buildJsonObject {
                put("side", side.raw)
                put("asset", asset)
                put("fiat", fiat)
                put("price", price.json)
                put("min_micro", minMicro)
                put("max_micro", maxMicro)
                put("methods", JsonArray(methods.map { JsonPrimitive(it) }))
                if (country != null) put("country", country)
                put("terms", terms)
                put("payment_window_secs", paymentWindowSecs)
            }
    }

    fun offerRef(offerId: String): JsonElement = buildJsonObject { put("offer_id", offerId) }

    private fun upperAscii(s: String, n: Int) = s.length == n && s.all { it in 'A'..'Z' }

    fun problem(b: OfferBody, balance: Long?): String? {
        if (b.asset != "EGOC") return "Offers in other coins are posted from Ego Desktop for now."
        if (!upperAscii(b.fiat, 3)) return "Pick a currency."
        when (val p = b.price) {
            is MarketPrice.Fixed -> {
                if (p.micro == 0L) return "Set a price."
                if (p.micro > MAX_PRICE_MICRO) return "That price is too high."
            }
            is MarketPrice.MarginBps -> {
                if (kotlin.math.abs(p.bps) > MAX_MARGIN_BPS) return "The margin is limited to ±${MAX_MARGIN_BPS / 100}%."
                if (b.fiat != "USD") return "A price that follows the market works in USD only."
            }
        }
        if (b.minMicro < MIN_TRADE_UEGOC) return "The minimum is at least ${Amount.format(MIN_TRADE_UEGOC)} EGOC."
        if (b.maxMicro < b.minMicro) return "The maximum must be at least the minimum."
        if (b.maxMicro > MAX_TRADE_UEGOC) return "The maximum is at most ${Amount.format(MAX_TRADE_UEGOC)} EGOC."
        if (b.methods.isEmpty()) return "Pick at least one payment method."
        if (b.methods.size > MAX_METHODS) return "Pick at most $MAX_METHODS payment methods."
        if (b.methods.toSet().size != b.methods.size) return "A payment method is listed twice."
        val c = b.country
        if (c != null && !upperAscii(c, 2)) return "Country is a two-letter code like DE or US."
        if (b.terms.toByteArray(Charsets.UTF_8).size > MAX_TERMS_BYTES) return "Terms are at most $MAX_TERMS_BYTES characters."
        var i = 0
        while (i < b.terms.length) {
            val cp = b.terms.codePointAt(i)
            if (Character.getType(cp) == Character.CONTROL.toInt() && cp != '\n'.code) return "Terms can't contain special control characters."
            i += Character.charCount(cp)
        }
        if (b.paymentWindowSecs !in paymentWindows) return "The buyer gets 15 minutes to 24 hours to pay."
        if (b.side == MarketSide.SELL && balance != null && balance < b.maxMicro) {
            return "You hold ${Amount.format(balance)} EGOC, less than the most this offer sells (${Amount.format(b.maxMicro)} EGOC). Lower the maximum."
        }
        return null
    }

    fun operation(
        key: EgoKey, txType: String, body: JsonElement, nonce: Long, fee: Long,
        timestamp: Long = System.currentTimeMillis() / 1000, version: Int = 3,
    ): SignedTransaction {
        val callArgs = CanonicalJson.encode(body)
        val memo = memo(txType, callArgs) ?: throw TransactionError.badRecipient
        return Transactions.sign(key, escrowAddress, 0, nonce, fee, memo, txType, timestamp, version).copy(callArgs = callArgs)
    }
}

suspend fun GatewayClient.marketOffers(
    side: MarketSide,
    asset: String = "EGOC",
    fiat: String = "USD",
    method: String? = null,
    amountMicro: Long? = null,
    limit: Int = 50,
    cursor: String? = null,
): OfferPage = call("market.offers", buildJsonObject {
    put("asset", asset)
    put("fiat", fiat)
    put("side", side.raw)
    if (method != null) put("method", method)
    if (amountMicro != null) put("amount_micro", amountMicro)
    put("limit", limit)
    if (cursor != null) put("cursor", cursor)
}, OfferPage.serializer())

suspend fun GatewayClient.marketParams(): MarketParams = call("market.params", buildJsonObject { }, MarketParams.serializer())
