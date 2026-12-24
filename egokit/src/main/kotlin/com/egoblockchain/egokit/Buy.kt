package com.egoblockchain.egokit

import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.builtins.ListSerializer
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import java.io.File
import java.net.URLEncoder

object Buy {
    const val SALE_WALLET = "ego1yqnfqyw4ym58994rc9a6r3x80xd9gdmmz5vjsqle"
    const val TX_TYPE = "sale_claim"
    private const val VOUCHER_DOMAIN = "ego/sale-voucher/v1"
    const val CLAIM_RESEND_AFTER: Long = 30 * 60

    class Failure(message: String) : Exception(message) {
        companion object {
            val closed get() = Failure("Buy opens with the Ego mainnet on January 1, 2027.")
            val wrongSaleWallet get() = Failure("The payment server's sale wallet is not the one the mainnet pays from, so buying is stopped to keep your money safe.")
            fun badVoucher(why: String) = Failure("The payment server sent a receipt the mainnet would refuse: $why.")
            fun service(why: String) = Failure(why)
        }
    }

    @Serializable
    data class Config(
        @SerialName("sale_wallet") val saleWallet: String,
        @SerialName("price_usd") val priceUsd: Double,
        @SerialName("tier_label") val tierLabel: String = "",
        @SerialName("launch_usd") val launchUsd: Double = 0.0,
        @SerialName("available_egoc") val availableEgoc: Double = 0.0,
        @SerialName("min_usd") val minUsd: Double = 10.0,
        @SerialName("max_usd") val maxUsd: Double = 0.0,
        val open: Boolean = false,
        @SerialName("opens_at") val opensAt: Long = 0,
        val card: Boolean = false,
        val crypto: Boolean = false,
    )

    @Serializable
    data class Voucher(
        val id: String,
        val to: String,
        val amount: Long,
        @SerialName("ed25519_pubkey") val ed25519Pubkey: String,
        @SerialName("dilithium_pubkey") val dilithiumPubkey: String,
        @SerialName("ed25519_signature") val ed25519Signature: String,
        @SerialName("dilithium_signature") val dilithiumSignature: String,
    ) {
        val json: JsonObject
            get() = buildJsonObject {
                put("id", id)
                put("to", to)
                put("amount", amount)
                put("ed25519_pubkey", ed25519Pubkey)
                put("dilithium_pubkey", dilithiumPubkey)
                put("ed25519_signature", ed25519Signature)
                put("dilithium_signature", dilithiumSignature)
            }
    }

    @Serializable
    data class Purchase(
        val paymentId: String,
        val method: String,
        val address: String,
        val usd: Double,
        val egocMicro: Long,
        val created: Long,
        val status: String,
        val checkoutURL: String = "",
        val depositAddress: String = "",
        val depositExtraId: String = "",
        val payCoin: String = "",
        val payAmount: Double = 0.0,
        val voucher: Voucher? = null,
        val claimTx: String = "",
        val claimSentAt: Long = 0,
    ) {
        val received: Boolean get() = status == "received"
    }

    fun voucherMessage(chainId: Int, sale: String, id: String, to: String, amount: Long): ByteArray =
        "$VOUCHER_DOMAIN\n$chainId\n$sale\n$id\n$to\n$amount".toByteArray(Charsets.UTF_8)

    fun problem(v: Voucher, purchase: Purchase, sale: String = SALE_WALLET): String? {
        if (v.id.length != 64 || !v.id.all { it in '0'..'9' || it in 'a'..'f' }) return "its id is not 64 lowercase hex characters"
        if (v.to != purchase.address) return "it pays another wallet"
        if (v.amount <= 0 || v.amount > purchase.egocMicro) return "its amount does not match the purchase"
        val ed = Hex.decode(v.ed25519Pubkey)
        val dil = Hex.decode(v.dilithiumPubkey)
        val sig = Hex.decode(v.ed25519Signature)
        if (ed == null || ed.size != 32 || dil == null || dil.isEmpty() || sig == null || sig.size != 64) return "its keys or signature are unreadable"
        val chain = EgoChain.MAINNET
        if (EgoAddress.hybrid(ed, Blake3.hash(dil), chain.chainId, chain.hrp) != sale) return "it is not signed by the sale wallet"
        val message = voucherMessage(chain.chainId, sale, v.id, v.to, v.amount)
        if (!EgoKey.verify(sig, message, ed)) return "its signature does not verify"
        return null
    }

    fun claim(key: EgoKey, voucher: Voucher, nonce: Long, timestamp: Long = System.currentTimeMillis() / 1000): SignedTransaction {
        if (EgoNetwork.current != EgoChain.MAINNET) throw Failure.closed
        val args = CanonicalJson.encode(voucher.json)
        return Transactions.sign(key, SALE_WALLET, 0, nonce, 0, "", TX_TYPE, timestamp, 3).copy(callArgs = args)
    }

    suspend fun config(): Config {
        if (EgoNetwork.current != EgoChain.MAINNET) throw Failure.closed
        val cfg = decode(Service.request("GET", "/buy/config", offline = OFFLINE), Config.serializer())
        if (cfg.saleWallet != SALE_WALLET) throw Failure.wrongSaleWallet
        return cfg
    }

    @Serializable
    private data class CardAnswer(
        @SerialName("payment_id") val paymentId: String = "",
        @SerialName("checkout_url") val checkoutUrl: String = "",
        @SerialName("egoc_micro") val egocMicro: String = "0",
        val usd: Double? = null,
    )

    suspend fun card(usd: Double, address: String): Purchase {
        val a = decode(Service.request("POST", "/buy/card", buildJsonObject { put("usd", usd); put("address", address) }, OFFLINE), CardAnswer.serializer())
        if (a.paymentId.isEmpty() || a.checkoutUrl.isEmpty()) throw Failure.service("The payment server did not open a checkout.")
        return Purchase(
            a.paymentId, "card", address, a.usd ?: usd, a.egocMicro.toLongOrNull() ?: 0, System.currentTimeMillis() / 1000, "pending",
            checkoutURL = a.checkoutUrl,
        )
    }

    @Serializable
    private data class CryptoAnswer(
        @SerialName("payment_id") val paymentId: String = "",
        @SerialName("deposit_address") val depositAddress: String = "",
        @SerialName("deposit_extra_id") val depositExtraId: String? = null,
        @SerialName("egoc_micro") val egocMicro: String = "0",
        val usd: Double? = null,
    )

    suspend fun crypto(coin: String, amount: Double, address: String): Purchase {
        val body = buildJsonObject { put("coin", coin.lowercase()); put("amount", amount); put("address", address) }
        val a = decode(Service.request("POST", "/buy/crypto", body, OFFLINE), CryptoAnswer.serializer())
        if (a.paymentId.isEmpty() || a.depositAddress.isEmpty()) throw Failure.service("The payment server did not give a deposit address.")
        return Purchase(
            a.paymentId, "crypto", address, a.usd ?: 0.0, a.egocMicro.toLongOrNull() ?: 0, System.currentTimeMillis() / 1000, "pending",
            depositAddress = a.depositAddress, depositExtraId = a.depositExtraId ?: "", payCoin = coin.uppercase(), payAmount = amount,
        )
    }

    @Serializable
    private data class StatusAnswer(val status: String? = null, val voucher: Voucher? = null)

    suspend fun refresh(purchase: Purchase): Purchase {
        if (purchase.voucher != null) return purchase
        val path = "/buy/status/" + URLEncoder.encode(purchase.paymentId, "UTF-8").replace("+", "%20")
        val a = decode(Service.request("GET", path, offline = OFFLINE), StatusAnswer.serializer())
        var p = purchase
        if (a.status != null) p = p.copy(status = a.status)
        val v = a.voucher
        if (v != null) {
            problem(v, p)?.let { throw Failure.badVoucher(it) }
            p = p.copy(egocMicro = v.amount, voucher = v, status = "paid")
        }
        return p
    }

    private const val OFFLINE = "No connection to the payment server."

    private fun <T> decode(data: ByteArray, serializer: kotlinx.serialization.KSerializer<T>): T =
        try {
            Service.decode(data, serializer, "The payment server sent an answer the app doesn't understand.")
        } catch (e: Service.Failure) {
            throw Failure.service(e.message ?: "The payment server refused.")
        }
}

class BuyBook(private val file: File) {
    private val list = ListSerializer(Buy.Purchase.serializer())

    @Synchronized
    fun all(): List<Buy.Purchase> = read()

    @Synchronized
    fun save(purchase: Buy.Purchase) {
        val items = read().toMutableList()
        val i = items.indexOfFirst { it.paymentId == purchase.paymentId }
        if (i >= 0) items[i] = purchase else items.add(purchase)
        items.sortByDescending { it.created }
        runCatching {
            file.parentFile?.mkdirs()
            val tmp = File(file.parentFile, file.name + ".tmp")
            tmp.writeSyncedText(egoJson.encodeToString(list, items))
            if (!tmp.renameTo(file)) {
                file.writeText(egoJson.encodeToString(list, items))
                tmp.delete()
            }
        }
    }

    private fun read(): List<Buy.Purchase> =
        runCatching { egoJson.decodeFromString(list, file.readText()) }.getOrDefault(emptyList())
}
