package com.egoblockchain.egokit

import kotlinx.serialization.Serializable
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.bouncycastle.crypto.params.Ed25519PrivateKeyParameters
import org.bouncycastle.crypto.signers.Ed25519Signer
import java.security.MessageDigest
import java.util.Base64
import javax.crypto.Cipher
import javax.crypto.spec.GCMParameterSpec
import javax.crypto.spec.SecretKeySpec

object ChatAlerts {
    const val PREVIEW_DOMAIN = "ego/push-preview/v1"
    const val PREVIEW_CHARS = 100

    fun previewKeyHex(sharedKeyHex: String): String? {
        val shared = Hex.decode(sharedKeyHex) ?: return null
        if (shared.size != 32) return null
        return Hex.encode(MessageDigest.getInstance("SHA-256").digest(PREVIEW_DOMAIN.toByteArray() + shared))
    }

    fun seal(text: String, sharedKeyHex: String): String? {
        val key = previewKeyHex(sharedKeyHex)?.let { Hex.decode(it) } ?: return null
        val short = if (text.codePointCount(0, text.length) > PREVIEW_CHARS) {
            text.substring(0, text.offsetByCodePoints(0, PREVIEW_CHARS)) + "…"
        } else {
            text
        }
        return runCatching {
            val nonce = SecureBytes.random(12)
            val c = Cipher.getInstance("AES/GCM/NoPadding")
            c.init(Cipher.ENCRYPT_MODE, SecretKeySpec(key, "AES"), GCMParameterSpec(128, nonce))
            Base64.getEncoder().encodeToString(nonce + c.doFinal(short.toByteArray()))
        }.getOrNull()
    }

    fun open(preview: String, keyHex: String): String? {
        val key = Hex.decode(keyHex) ?: return null
        if (key.size != 32) return null
        return runCatching {
            val data = Base64.getDecoder().decode(preview)
            if (data.size < 28) return null
            val c = Cipher.getInstance("AES/GCM/NoPadding")
            c.init(Cipher.DECRYPT_MODE, SecretKeySpec(key, "AES"), GCMParameterSpec(128, data.copyOfRange(0, 12)))
            String(c.doFinal(data.copyOfRange(12, data.size)))
        }.getOrNull()
    }
}

object PushRelay {
    const val NOTIFY_DOMAIN = "ego/push-notify/v1"

    fun server(chain: EgoChain = EgoNetwork.current): String =
        if (chain == EgoChain.MAINNET) "https://rpc-mainnet.egoblockchain.com" else "https://rpc.egoblockchain.com"

    fun notifyBytes(from: String, to: String, id: String, kind: String, ts: Long, preview: String): ByteArray =
        "$NOTIFY_DOMAIN\n$from\n$to\n$id\n$kind\n$ts\n$preview".toByteArray()

    fun notifyBody(key: EgoKey, to: String, id: String, kind: String, preview: String, ts: Long): JsonObject {
        val sig = key.sign(notifyBytes(key.address, to, id, kind, ts, preview))
        return buildJsonObject {
            put("from", key.address)
            put("to", to)
            put("id", id)
            put("kind", kind)
            put("preview", preview)
            put("ts", ts)
            put("pubkey", key.wireKey)
            put("sig", Hex.encode(sig))
        }
    }

    suspend fun notify(key: EgoKey, to: String, id: String, kind: String = "message", preview: String = ""): Boolean = runCatching {
        val body = notifyBody(key, to, id, kind, preview, System.currentTimeMillis() / 1000)
        val request = Request.Builder()
            .url(server().trimEnd('/') + "/push/notify")
            .post(body.toString().toRequestBody("application/json".toMediaType()))
            .build()
        Http.shared.newCall(request).await().use { it.code == 200 }
    }.getOrDefault(false)
}

object MailAlerts {
    const val ALERT_CHAT = "chat"
    const val ALERT_REQUEST = "request"
    const val READER_GRANT_DAYS = 90L
    const val LOOK_BACK_MS = 10 * 60_000L

    @Serializable
    data class ReaderGrant(val owner: String, val reader: String, val until: Long, val grant: String, val pubkey: String) {
        fun needsRenewal(now: Long) = until - now < 60 * 86_400

        companion object {
            fun make(reader: ByteArray, key: EgoKey, now: Long): ReaderGrant {
                val readerHex = Hex.encode(reader)
                val until = now + READER_GRANT_DAYS * 86_400
                val sig = key.sign(readerBytes(key.address, readerHex, until))
                return ReaderGrant(key.address, readerHex, until, Hex.encode(sig), key.wireKey)
            }
        }
    }

    @Serializable
    data class Peeked(val id: String, val at: Long, val alert: String)

    @Serializable
    internal data class PeekAnswer(val alerts: List<Peeked> = emptyList(), val latest: Long = 0)

    fun readerBytes(owner: String, reader: String, until: Long): ByteArray = "ego/mail-reader/v1\n$owner\n$reader\n$until".toByteArray()

    fun peekBytes(owner: String, reader: String, ts: Long, since: Long): ByteArray = "ego/mail-peek/v1\n$owner\n$reader\n$ts\n$since".toByteArray()

    fun readerPublic(readerSeed: ByteArray): ByteArray = Ed25519PrivateKeyParameters(readerSeed, 0).generatePublicKey().encoded

    fun signAsReader(readerSeed: ByteArray, message: ByteArray): ByteArray {
        val s = Ed25519Signer()
        s.init(true, Ed25519PrivateKeyParameters(readerSeed, 0))
        s.update(message, 0, message.size)
        return s.generateSignature()
    }

    data class Counts(val chats: Int, val requests: Int)

    fun count(found: List<Peeked>, seen: MutableSet<String>, opened: (String) -> Boolean): Counts {
        var chats = 0
        var requests = 0
        for (item in found) {
            if (!seen.add("mail/${item.id}") || opened(item.id)) continue
            if (item.alert == ALERT_REQUEST) requests += 1 else chats += 1
        }
        return Counts(chats, requests)
    }
}

suspend fun GatewayClient.peekMail(grant: MailAlerts.ReaderGrant, readerSeed: ByteArray, since: Long): Pair<List<MailAlerts.Peeked>, Long> {
    val ts = System.currentTimeMillis() / 1000
    val sig = MailAlerts.signAsReader(readerSeed, MailAlerts.peekBytes(grant.owner, grant.reader, ts, since))
    val answer = call("mail.peek", buildJsonObject {
        put("owner", grant.owner)
        put("ts", ts)
        put("since", since)
        put("reader", grant.reader)
        put("until", grant.until)
        put("grant", grant.grant)
        put("pubkey", grant.pubkey)
        put("sig", Hex.encode(sig))
    }, MailAlerts.PeekAnswer.serializer())
    return answer.alerts to answer.latest
}

object PaymentAlerts {
    const val SEEN_MAX = 1_000
    const val LOOK_BACK = 3_600L

    @Serializable
    data class Book(val seen: List<String> = emptyList(), val since: Long? = null)

    data class Alert(val id: String, val title: String, val body: String)

    fun note(items: List<HistoryItem>, owner: String, book: Book, name: (String) -> String): Pair<Book, List<Alert>> {
        val newest = items.maxOfOrNull { it.timestamp } ?: 0L
        val since = book.since ?: return Book((book.seen + items.map { it.hash }).takeLast(SEEN_MAX), newest) to emptyList()
        val seenList = book.seen.toMutableList()
        val seen = seenList.toHashSet()
        val out = mutableListOf<Alert>()
        for (item in items.sortedBy { it.timestamp }) {
            if (item.timestamp <= since - LOOK_BACK || !seen.add(item.hash)) continue
            seenList.add(item.hash)
            when (item.direction(owner)) {
                ActivityDirection.RECEIVED -> out.add(Alert("tx/${item.hash}", "Received ${amountText(item)}", "From ${name(item.from)}"))
                ActivityDirection.SENT -> out.add(Alert("tx/${item.hash}", "Sent ${amountText(item)}", "To ${name(item.to)}. Confirmed on the network."))
                else -> {}
            }
        }
        return Book(seenList.takeLast(SEEN_MAX), maxOf(since, newest)) to out
    }

    fun amountText(item: HistoryItem): String {
        if (item.txType == "credits_pay") {
            val digits = item.memo?.removePrefix("credits_pay:")?.takeWhile { it.isDigit() } ?: ""
            return "${EGUSD.format(digits.toLongOrNull() ?: 0)} EGUSD"
        }
        return "${Amount.format(item.amount)} EGOC"
    }
}
