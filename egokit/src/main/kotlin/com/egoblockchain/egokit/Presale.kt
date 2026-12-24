package com.egoblockchain.egokit

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.doubleOrNull
import kotlinx.serialization.json.longOrNull
import kotlinx.serialization.json.put
import java.io.File
import java.net.URLEncoder
import java.util.UUID

object Presale {
    val coins = listOf("BTC", "ETH", "BNB", "SOL", "ADA", "TRX", "USDT")
    const val MINIMUM_CARD_USD = 10.0

    fun depositAddress(coin: String): String? = when (coin) {
        "BTC" -> "bc1qaqx0xf9sv0ktmtcxlzzh7t7kf59nwu8c0vlqhg"
        "ETH", "USDT", "USDC", "BNB" -> "0xD4f2B1fA44668B806290A4c3CB758ABb7EF35C64"
        "ADA" -> "addr1qyp35j52jw8tmg85wvll3p5krsgkpttxa65kxav4mc56g73fmcra587acj9n8zsqm8u55zvumpff3mrkt9865jswu4gql452dd"
        "SOL" -> "9PZzHQYohiR9fTKTJXUaRYKv6doM4NQPJZKcrVvTJbbW"
        "TRX" -> "TSZnnQGN8idN6vEU66NX1ek1AtwmHbYLRx"
        else -> null
    }

    fun networkName(coin: String): String = when (coin) {
        "BTC" -> "Bitcoin"
        "ETH", "USDT", "USDC" -> "Ethereum"
        "BNB" -> "BNB Smart Chain"
        "SOL" -> "Solana"
        "ADA" -> "Cardano"
        "TRX" -> "Tron"
        else -> coin
    }

    data class Tier(val label: String, val priceUsd: Double, val cap: Double)

    data class Config(
        val priceUsd: Double,
        val launchUsd: Double,
        val discountPercent: Int,
        val tierLabel: String,
        val tierIndex: Int,
        val tierCount: Int,
        val tiers: List<Tier> = emptyList(),
    )

    class Failure(message: String) : Exception(message) {
        companion object {
            val noPrice get() = Failure("The pre-sale price isn't available right now, so buying is paused. Try again shortly.")
        }
    }

    data class CardSession(val sessionId: String, val checkoutUrl: String, val egocAmount: Double, val usdAmount: Double)

    data class CardStatus(val paid: Boolean, val status: String, val amountCents: Long)

    private const val OFFLINE = "No connection to the pre-sale server."

    private fun JsonObject.num(name: String): Double? = (this[name] as? JsonPrimitive)?.takeIf { !it.isString }?.doubleOrNull

    private fun answer(data: ByteArray): JsonObject {
        val obj = runCatching { egoJson.parseToJsonElement(data.decodeToString()) as? JsonObject }.getOrNull()
            ?: throw Failure("The pre-sale server sent an answer the app doesn't understand.")
        obj.str("error")?.let { throw Failure(it) }
        return obj
    }

    fun parseConfig(json: JsonObject): Config {
        val price = json.num("price_usd") ?: 0.0
        if (!price.isFinite() || price <= 0) throw Failure.noPrice
        val tiers = (json["tiers"] as? JsonArray).orEmpty().mapNotNull { t ->
            val o = t as? JsonObject ?: return@mapNotNull null
            val label = o.str("label") ?: return@mapNotNull null
            val p = o.num("price") ?: return@mapNotNull null
            if (!p.isFinite() || p <= 0) null else Tier(label, p, o.num("cap") ?: 0.0)
        }
        return Config(
            priceUsd = price,
            launchUsd = json.num("launch_usd") ?: 0.0,
            discountPercent = (json.num("discount_pct") ?: 0.0).toInt(),
            tierLabel = json.str("tier_label") ?: "",
            tierIndex = (json.num("tier_index") ?: 0.0).toInt(),
            tierCount = (json.num("tier_count") ?: 1.0).toInt(),
            tiers = tiers,
        )
    }

    suspend fun config(): Config = parseConfig(answer(Service.request("GET", "/presale/config", offline = OFFLINE)))

    suspend fun coinPrices(): Map<String, Double> {
        val prices = mutableMapOf("USDT" to 1.0, "USDC" to 1.0)
        val pairs = listOf("BTC", "ETH", "BNB", "SOL", "ADA", "TRX")
        val symbols = URLEncoder.encode(pairs.joinToString(",", "[", "]") { "\"${it}USDT\"" }, "UTF-8")
        runCatching {
            val (code, body) = Http.get(Http.shared, "https://api.binance.com/api/v3/ticker/price?symbols=$symbols")
            if (code == 200) {
                (egoJson.parseToJsonElement(body.decodeToString()) as? JsonArray).orEmpty().forEach { item ->
                    val o = item as? JsonObject ?: return@forEach
                    val sym = o.str("symbol") ?: return@forEach
                    val p = o.str("price")?.toDoubleOrNull() ?: return@forEach
                    if (sym.endsWith("USDT")) prices[sym.dropLast(4)] = p
                }
            }
        }
        if (prices.size < pairs.size + 2) {
            val ids = mapOf("BTC" to "bitcoin", "ETH" to "ethereum", "BNB" to "binancecoin", "SOL" to "solana", "ADA" to "cardano", "TRX" to "tron")
            runCatching {
                val (code, body) = Http.get(Http.shared, "https://api.coingecko.com/api/v3/simple/price?ids=${ids.values.joinToString(",")}&vs_currencies=usd")
                if (code == 200) {
                    val json = egoJson.parseToJsonElement(body.decodeToString()) as? JsonObject
                    for ((sym, id) in ids) {
                        if (prices[sym] != null) continue
                        ((json?.get(id) as? JsonObject)?.num("usd"))?.let { prices[sym] = it }
                    }
                }
            }
        }
        return prices
    }

    suspend fun startCardCheckout(usd: Double): CardSession {
        val json = answer(Service.request("POST", "/presale/checkout", buildJsonObject { put("usd_amount", usd) }, OFFLINE))
        val id = json.str("session_id").orEmpty()
        val url = json.str("checkout_url").orEmpty()
        if (id.isEmpty() || !url.startsWith("https://")) throw Failure("No checkout link came back.")
        return CardSession(id, url, json.num("egoc_amount") ?: 0.0, json.num("usd_amount") ?: usd)
    }

    suspend fun checkCard(sessionId: String): CardStatus {
        val escaped = URLEncoder.encode(sessionId, "UTF-8").replace("+", "%20")
        val json = answer(Service.request("GET", "/presale/verify/$escaped", offline = OFFLINE))
        return CardStatus(
            (json["paid"] as? JsonPrimitive)?.booleanOrNull ?: false,
            json.str("status").orEmpty(),
            (json["amount_total"] as? JsonPrimitive)?.longOrNull ?: 0,
        )
    }

    fun mainnetAddress(publicKey: ByteArray): String = EgoAddress.address(publicKey, 0, "ego")

    fun cryptoRequest(mainnet: String, testnet: String, coin: String, amount: Double, coinUsd: Double, priceUsd: Double, password: String, now: Long = System.currentTimeMillis() / 1000): JsonObject =
        buildJsonObject {
            put("kind", "crypto")
            put("mainnet_address", mainnet)
            put("testnet_address", testnet)
            put("password", password)
            put("now", now)
            put("pay_symbol", coin)
            put("pay_amount", amount)
            put("pay_usd_price", coinUsd)
            put("presale_price", priceUsd)
        }

    fun cardRequest(mainnet: String, testnet: String, session: String, egocAmount: Double, usdAmount: Double, password: String, now: Long = System.currentTimeMillis() / 1000): JsonObject =
        buildJsonObject {
            put("kind", "stripe")
            put("mainnet_address", mainnet)
            put("testnet_address", testnet)
            put("password", password)
            put("now", now)
            put("session_id", session)
            put("egoc_amount", egocAmount)
            put("usd_amount", usdAmount)
        }

    fun makeIOU(request: JsonObject): String = checked(WalletCore.presaleIou(request.toString()))

    fun open(iou: String, password: String): JsonObject =
        egoJson.parseToJsonElement(checked(WalletCore.presaleOpen(iou, password))) as? JsonObject ?: JsonObject(emptyMap())

    fun checked(json: String): String {
        if (json.isEmpty()) throw Failure("No answer from the library.")
        val obj = runCatching { egoJson.parseToJsonElement(json) as? JsonObject }.getOrNull()
        val error = obj?.str("error")
        if (error != null && obj.size == 1) throw Failure(error)
        return json
    }
}

class PresaleIOU private constructor(
    val id: String,
    val file: File,
    val issuedAt: Long,
    val egocAmount: Double,
    val usdValue: Double,
    val payment: String,
    val depositAddress: String?,
    val payAmount: Double?,
    val payCoin: String?,
) {
    companion object {
        private val pretty = Json { prettyPrint = true }

        private fun JsonObject.num(name: String): Double? = (this[name] as? JsonPrimitive)?.takeIf { !it.isString }?.doubleOrNull

        fun read(file: File): PresaleIOU? {
            val json = runCatching { egoJson.parseToJsonElement(file.readText()) as? JsonObject }.getOrNull() ?: return null
            if ((json["ego_presale"] as? JsonPrimitive)?.booleanOrNull != true) return null
            val id = json.str("id") ?: return null
            val allocation = json["allocation"] as? JsonObject ?: JsonObject(emptyMap())
            val pay = json["payment"] as? JsonObject ?: JsonObject(emptyMap())
            val coin = pay.str("coin")
            val amount = pay.num("amount")
            val listed = pay.str("deposit_address")
            val deposit = if (listed != null && listed == coin?.let { Presale.depositAddress(it) }) listed else null
            val payment = if (pay.str("method") == "stripe") "Card (Stripe)" else "${amount?.toString() ?: ""} ${coin ?: ""}"
            return PresaleIOU(
                id, file, json.num("issued_at")?.toLong() ?: 0,
                allocation.num("egoc_amount") ?: 0.0, allocation.num("usd_value") ?: 0.0,
                payment, deposit, amount, coin,
            )
        }

        fun save(folder: File, data: String): PresaleIOU {
            folder.mkdirs()
            val json = egoJson.parseToJsonElement(data) as? JsonObject ?: JsonObject(emptyMap())
            val id = json.str("id") ?: UUID.randomUUID().toString()
            val safe = id.filter { it.isLetterOrDigit() || it == '-' || it == '_' }.ifEmpty { UUID.randomUUID().toString() }
            val file = File(folder, "ego-presale-iou-$safe.json")
            val tmp = File(folder, file.name + ".tmp")
            tmp.writeSyncedText(pretty.encodeToString(JsonElement.serializer(), CanonicalJson.sorted(json)))
            if (!tmp.renameTo(file)) {
                file.writeText(tmp.readText())
                tmp.delete()
            }
            return read(file) ?: throw Presale.Failure("The IOU file couldn't be read back.")
        }

        fun all(folder: File): List<PresaleIOU> =
            (folder.listFiles { f -> f.isFile && f.name.endsWith(".json") } ?: emptyArray())
                .mapNotNull { read(it) }
                .sortedByDescending { it.issuedAt }
    }
}

