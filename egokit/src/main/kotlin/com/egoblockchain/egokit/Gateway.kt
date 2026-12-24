package com.egoblockchain.egokit

import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.serialization.KSerializer
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.int
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put
import kotlinx.serialization.serializer
import okhttp3.Call
import okhttp3.Callback
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import okhttp3.Response
import java.io.IOException
import java.security.MessageDigest
import java.security.SecureRandom
import java.security.cert.CertificateException
import java.security.cert.X509Certificate
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger
import javax.net.ssl.SSLContext
import javax.net.ssl.X509TrustManager
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException

@Serializable
data class Gateway(
    val endpoint: String,
    @SerialName("cert_sha256") val certSha256: String? = null,
    val node: String = "",
)

sealed class GatewayError(message: String) : Exception(message) {
    class Unreachable(why: String) : GatewayError("Couldn't reach the Ego network: $why")
    class Http(val code: Int) : GatewayError("The gateway answered with HTTP $code.")
    class Rpc(val code: Int, message: String) : GatewayError(message)
    class BadResponse : GatewayError("The gateway sent an answer the app doesn't understand.")
    class FeeTooHigh(val fee: Long) : GatewayError("The gateway asked for a network fee of ${Amount.format(fee)} EGOC, far above normal, so nothing was sent.")
    class WrongChain(val id: Int) : GatewayError(
        "This gateway runs ${if (id == 0) "the mainnet" else "the testnet"}, but the app is set to ${EgoNetwork.current.title}. Nothing was sent.",
    )
}

@Serializable
data class Balance(val uegoc: Long, val height: Long? = null)

object SecondOpinion {
    fun disagree(a: Balance?, b: Balance?): Boolean {
        val ha = a?.height ?: return false
        val hb = b?.height ?: return false
        return ha == hb && a.uegoc != b.uegoc
    }
}

@Serializable
data class NonceInfo(
    @SerialName("last_confirmed") val lastConfirmed: Long,
    val next: Long,
    @SerialName("fee_uegoc") val feeUegoc: Long,
    @SerialName("tx_version") val txVersion: Int = 2,
    @SerialName("chain_id") val chainId: Int? = null,
) {
    companion object {
        const val MAX_FEE_UEGOC: Long = 5_000_000
    }
}

@Serializable
data class SubmitResult(@SerialName("tx_hash") val txHash: String)

@Serializable
data class HistoryItem(
    val hash: String,
    val from: String,
    val to: String,
    val amount: Long,
    val timestamp: Long,
    val memo: String? = null,
    @SerialName("tx_type") val txType: String? = null,
    @SerialName("block_height") val blockHeight: Long? = null,
    @SerialName("fee_uegoc") val feeUegoc: Long? = null,
)

@Serializable
data class StorageCapacity(
    val providers: Int,
    @SerialName("free_bytes") val freeBytes: Long,
    @SerialName("updated_at") val updatedAt: Long,
)

object CertificatePin {
    fun sha256(der: ByteArray): String = Hex.encode(MessageDigest.getInstance("SHA-256").digest(der))
}

internal class PinTrust(private val pin: String) : X509TrustManager {
    override fun checkServerTrusted(chain: Array<out X509Certificate>?, authType: String?) {
        val leaf = chain?.firstOrNull() ?: throw CertificateException("The gateway sent no certificate.")
        if (CertificatePin.sha256(leaf.encoded) != pin) throw CertificateException("The gateway's certificate doesn't match its announcement.")
    }

    override fun checkClientTrusted(chain: Array<out X509Certificate>?, authType: String?) {
        throw CertificateException("Not a server.")
    }

    override fun getAcceptedIssuers(): Array<X509Certificate> = emptyArray()
}

val egoJson = Json {
    ignoreUnknownKeys = true
    explicitNulls = true
    encodeDefaults = false
}

internal suspend fun Call.await(): Response = suspendCancellableCoroutine { cont ->
    enqueue(object : Callback {
        override fun onFailure(call: Call, e: IOException) {
            cont.resumeWithException(GatewayError.Unreachable(e.message ?: e.javaClass.simpleName))
        }

        override fun onResponse(call: Call, response: Response) {
            cont.resume(response)
        }
    })
    cont.invokeOnCancellation { runCatching { cancel() } }
}

object Http {
    val shared: OkHttpClient by lazy {
        OkHttpClient.Builder().connectTimeout(15, TimeUnit.SECONDS).readTimeout(20, TimeUnit.SECONDS).build()
    }

    fun client(pin: String?, timeoutSeconds: Long): OkHttpClient {
        val b = shared.newBuilder()
            .connectTimeout(timeoutSeconds, TimeUnit.SECONDS)
            .readTimeout(timeoutSeconds, TimeUnit.SECONDS)
            .callTimeout(timeoutSeconds + 5, TimeUnit.SECONDS)
        if (pin != null) {
            val trust = PinTrust(pin.lowercase())
            val ctx = SSLContext.getInstance("TLS")
            ctx.init(null, arrayOf(trust), SecureRandom())
            b.sslSocketFactory(ctx.socketFactory, trust).hostnameVerifier { _, _ -> true }
        }
        return b.build()
    }

    suspend fun get(client: OkHttpClient, url: String): Pair<Int, ByteArray> {
        client.newCall(Request.Builder().url(url).get().build()).await().use { r ->
            return r.code to (r.body?.bytes() ?: ByteArray(0))
        }
    }
}

class GatewayClient(val gateway: Gateway, timeoutSeconds: Long = 20) {
    private val http = Http.client(gateway.certSha256, timeoutSeconds)
    private val ids = AtomicInteger(1)
    private val jsonType = "application/json".toMediaType()

    private fun url(path: String?): String =
        if (path == null) gateway.endpoint else gateway.endpoint.substringBeforeLast('/') + "/" + path

    suspend fun raw(method: String, params: JsonElement, path: String? = null): JsonElement {
        val body = buildJsonObject {
            put("jsonrpc", "2.0")
            put("id", ids.incrementAndGet())
            put("method", method)
            put("params", params)
        }.toString().toRequestBody(jsonType)
        val request = Request.Builder().url(url(path)).post(body).build()
        http.newCall(request).await().use { r ->
            if (r.code !in 200..299) throw GatewayError.Http(r.code)
            val text = r.body?.string() ?: throw GatewayError.BadResponse()
            val envelope = runCatching { egoJson.parseToJsonElement(text) as JsonObject }.getOrNull() ?: throw GatewayError.BadResponse()
            val error = envelope["error"]
            if (error is JsonObject) {
                throw GatewayError.Rpc(
                    runCatching { error["code"]!!.jsonPrimitive.int }.getOrDefault(0),
                    runCatching { error["message"]!!.jsonPrimitive.content }.getOrDefault("The gateway refused."),
                )
            }
            return envelope["result"] ?: JsonNull
        }
    }

    suspend fun <R> call(method: String, params: JsonElement, deserializer: KSerializer<R>, path: String? = null): R {
        val result = raw(method, params, path)
        return runCatching { egoJson.decodeFromJsonElement(deserializer, result) }.getOrElse { throw GatewayError.BadResponse() }
    }

    suspend inline fun <reified R> call(method: String, params: JsonElement = JsonObject(emptyMap()), path: String? = null): R =
        call(method, params, serializer<R>(), path)

    suspend fun get(path: String): ByteArray {
        val (code, data) = Http.get(http, url(path))
        if (code !in 200..299) throw GatewayError.BadResponse()
        return data
    }

    suspend fun health(): Boolean = runCatching {
        val o = egoJson.parseToJsonElement(get("health").decodeToString()) as JsonObject
        o["service"]?.jsonPrimitive?.content == "ego-gateway"
    }.getOrDefault(false)

    suspend fun balance(address: String): Balance = call("wallet.getBalance", buildJsonObject { put("address", address) })

    suspend fun nonce(address: String): NonceInfo {
        val info: NonceInfo = call("wallet.getNonce", buildJsonObject { put("address", address) })
        if (info.feeUegoc > NonceInfo.MAX_FEE_UEGOC) throw GatewayError.FeeTooHigh(info.feeUegoc)
        info.chainId?.let { if (it != EgoNetwork.chainId) throw GatewayError.WrongChain(it) }
        return info
    }

    suspend fun history(address: String, limit: Int = 50, kind: String? = null): List<HistoryItem> {
        val params = buildJsonObject {
            put("address", address)
            put("limit", limit)
            if (kind != null) put("kind", kind)
        }
        return call<List<HistoryItem>?>("wallet.getTransactionHistory", params) ?: emptyList()
    }

    suspend fun submit(tx: SignedTransaction): SubmitResult =
        call("tx.submit", buildJsonObject { put("tx", egoJson.encodeToJsonElement(SignedTransaction.serializer(), tx)) })

    suspend fun transaction(hash: String): HistoryItem? = call("wallet.getTransaction", buildJsonObject { put("hash", hash) })

    suspend fun storageCapacity(): StorageCapacity = call("storage.capacity")

    suspend fun gatewayList(): List<GatewayAnnouncement> = call<GatewayListing>("gateway.list").gateways
}

@Serializable
internal data class GatewayListing(val gateways: List<GatewayAnnouncement>)
