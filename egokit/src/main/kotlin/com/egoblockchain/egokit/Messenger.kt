package com.egoblockchain.egokit

import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.boolean
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put
import org.bouncycastle.crypto.digests.Blake3Digest
import org.bouncycastle.crypto.params.Blake3Parameters
import java.util.Base64
import javax.crypto.Cipher
import javax.crypto.spec.GCMParameterSpec
import javax.crypto.spec.SecretKeySpec

object Blake3Kdf {
    fun deriveKey(context: String, material: ByteArray): ByteArray {
        val d = Blake3Digest(256)
        d.init(Blake3Parameters.context(context.toByteArray(Charsets.UTF_8)))
        d.update(material, 0, material.size)
        val out = ByteArray(32)
        d.doFinal(out, 0)
        return out
    }
}

object AesGcm {
    fun seal(key: ByteArray, nonce: ByteArray, plain: ByteArray): ByteArray {
        val c = Cipher.getInstance("AES/GCM/NoPadding")
        c.init(Cipher.ENCRYPT_MODE, SecretKeySpec(key, "AES"), GCMParameterSpec(128, nonce))
        return c.doFinal(plain)
    }

    fun open(key: ByteArray, nonce: ByteArray, sealed: ByteArray): ByteArray? {
        if (key.size != 32 || nonce.size != 12 || sealed.size < 16) return null
        return runCatching {
            val c = Cipher.getInstance("AES/GCM/NoPadding")
            c.init(Cipher.DECRYPT_MODE, SecretKeySpec(key, "AES"), GCMParameterSpec(128, nonce))
            c.doFinal(sealed)
        }.getOrNull()
    }
}

internal fun bytesBefore(a: ByteArray, b: ByteArray): Boolean {
    val n = minOf(a.size, b.size)
    for (i in 0 until n) {
        val x = a[i].toInt() and 0xff
        val y = b[i].toInt() and 0xff
        if (x != y) return x < y
    }
    return a.size < b.size
}

internal fun b64(bytes: ByteArray): String = Base64.getEncoder().encodeToString(bytes)

internal fun unb64(text: String): ByteArray? = runCatching { Base64.getDecoder().decode(text) }.getOrNull()

object Messenger {
    const val GET_DOMAIN = "ego/mail-get/v1"
    const val ALERT_CHAT = "chat"
    const val ALERT_REQUEST = "request"
    const val READER_GRANT_DAYS = 90L
    const val EDIT_WINDOW = 3_600L
    const val MAX_SEQ = 1_000_000L

    data class Reaction(val code: String, val emoji: String)

    val reactions = listOf(Reaction("like", "👍"), Reaction("dislike", "👎"), Reaction("thanks", "🙏"), Reaction("heart", "❤️"))

    fun emoji(code: String): String = reactions.firstOrNull { it.code == code }?.emoji ?: code

    @Serializable
    data class Sealed(
        val to: String,
        @SerialName("eph_pub") val ephPub: String,
        val nonce: String,
        val ct: String,
        val id: String,
        val alert: String = "",
    )

    @Serializable
    data class Kept(
        val to: String,
        @SerialName("eph_pub") val ephPub: String,
        val nonce: String,
        val ct: String,
        val id: String,
        val alert: String = "",
        val at: Long,
    ) {
        val sealed: Sealed get() = Sealed(to, ephPub, nonce, ct, id, alert)
    }

    @Serializable
    data class HistoryReaction(val emoji: String = "", val from: String = "")

    @Serializable
    data class HistoryMessage(
        val id: String,
        val from: String,
        val to: String,
        val ts: Long,
        val type: String = "text",
        val content: String = "",
        @SerialName("reply_to") val replyTo: String? = null,
        val reactions: List<HistoryReaction> = emptyList(),
        @SerialName("edited_at") val editedAt: Long? = null,
        val delivered: Boolean = false,
        val read: Boolean = false,
    )

    @Serializable
    data class HistoryProfile(val address: String, val name: String? = null, val avatar: String? = null)

    @Serializable
    data class ContactSig(
        val to: String = "",
        val ed: String = "",
        @SerialName("dil_pk") val dilPk: String = "",
        @SerialName("dil_sig") val dilSig: String = "",
    )

    @Serializable
    data class Inner(
        val type: String,
        val bundle: String? = null,
        val seq: Long? = null,
        @SerialName("from_addr") val fromAddr: String? = null,
        @SerialName("from_name") val fromName: String? = null,
        @SerialName("from_ed25519") val fromEd25519: String? = null,
        @SerialName("from_shared_key") val fromSharedKey: String? = null,
        @SerialName("from_endpoint") val fromEndpoint: String? = null,
        @SerialName("bundle_token") val bundleToken: String? = null,
        val approved: Boolean? = null,
        @SerialName("shared_key") val sharedKey: String? = null,
        val avatar: String? = null,
        val from: String? = null,
        val to: String? = null,
        @SerialName("message_ids") val messageIds: List<String>? = null,
        val messages: List<HistoryMessage>? = null,
        val profiles: List<HistoryProfile>? = null,
        val name: String? = null,
        @SerialName("from_kyber") val fromKyber: String? = null,
        val sig: ContactSig? = null,
        val mlkem: String? = null,
        val dm2: Boolean? = null,
        val base: String? = null,
        @SerialName("kem_ct") val kemCt: String? = null,
        val eph: String? = null,
        val confirm: String? = null,
        @SerialName("ed_sig") val edSig: String? = null,
        @SerialName("dil_pk") val dilPk: String? = null,
        @SerialName("dil_sig") val dilSig: String? = null,
    ) {
        val pqSignature: MessengerPQ.Signature get() = MessengerPQ.Signature(edSig ?: "", dilPk ?: "", dilSig ?: "")
    }

    object Outgoing {
        fun contactRequest(from: String, to: String, name: String, ed25519Hex: String, sharedKeyHex: String, token: String, seed: ByteArray?): JsonObject {
            val fields = linkedMapOf<String, JsonElement>(
                "type" to JsonPrimitive("contact_request"), "from_addr" to JsonPrimitive(from), "from_name" to JsonPrimitive(name),
                "from_ed25519" to JsonPrimitive(ed25519Hex), "from_kyber" to JsonPrimitive(""), "from_shared_key" to JsonPrimitive(sharedKeyHex),
                "from_endpoint" to JsonPrimitive(""), "bundle_token" to if (token.isEmpty()) JsonNull else JsonPrimitive(token),
            )
            if (seed != null && to.isNotEmpty()) {
                val signed = MessengerPQ.ContactFields("request", from, to, name, ed25519Hex, "", sharedKeyHex, "", token)
                runCatching { MessengerPQ.contactSig(seed, signed) }.getOrNull()?.let { fields["sig"] = it }
            }
            return JsonObject(fields)
        }

        fun contactResponse(from: String, to: String, name: String, ed25519Hex: String, approved: Boolean, sharedKeyHex: String, seed: ByteArray?): JsonObject {
            val fields = linkedMapOf<String, JsonElement>(
                "type" to JsonPrimitive("contact_response"), "from_addr" to JsonPrimitive(from), "from_name" to JsonPrimitive(name),
                "from_ed25519" to JsonPrimitive(ed25519Hex), "from_kyber" to JsonPrimitive(""), "approved" to JsonPrimitive(approved),
                "shared_key" to JsonPrimitive(sharedKeyHex), "from_endpoint" to JsonPrimitive(""),
            )
            if (seed != null && to.isNotEmpty()) {
                val signed = MessengerPQ.ContactFields("response", from, to, name, ed25519Hex, "", sharedKeyHex, "", if (approved) "approved" else "declined")
                runCatching { MessengerPQ.contactSig(seed, signed) }.getOrNull()?.let { fields["sig"] = it }
            }
            return JsonObject(fields)
        }

        fun receipt(read: Boolean, from: String, to: String, ids: List<String>): JsonObject = buildJsonObject {
            put("type", if (read) "read_receipt" else "delivery_receipt")
            put("from", from)
            put("to", to)
            put("message_ids", JsonArray(ids.map { JsonPrimitive(it) }))
        }

        fun profile(from: String, avatar: String, name: String = ""): JsonObject = buildJsonObject {
            put("type", "profile_update")
            put("from_addr", from)
            put("avatar", avatar)
            if (name.isNotEmpty()) put("name", name)
        }

        fun data(fields: JsonObject): String = JsonObject(fields.toSortedMap()).toString()
    }

    data class Bundle(val from: String, val to: String, val ts: Long, val type: String, val nonceHex: String, val ctHex: String) {
        val id: String get() = "$ts-${nonceHex.take(8)}"

        companion object {
            fun parse(text: String): Bundle? {
                val trimmed = text.trim()
                if (!trimmed.startsWith("egomsg1:")) return null
                val parts = trimmed.removePrefix("egomsg1:").split(":", limit = 6)
                if (parts.size != 6) return null
                val ts = parts[2].toLongOrNull() ?: return null
                if (parts[4].length < 8) return null
                return Bundle(parts[0], parts[1], ts, parts[3], parts[4], parts[5])
            }
        }
    }

    fun open(sealed: Sealed, seed: ByteArray): Inner? {
        val text = runCatching { MessengerPQ.open(seed, sealed.ephPub, sealed.nonce, sealed.ct) }.getOrNull() ?: return null
        return runCatching { egoJson.decodeFromString(Inner.serializer(), text) }.getOrNull()
    }

    fun publicKey(ed25519: String): ByteArray? {
        val trimmed = ed25519.trim()
        Hex.decode(trimmed)?.let { if (it.size == 32) return it }
        unb64(trimmed)?.let { if (it.size == 32) return it }
        return null
    }

    fun readerBytes(owner: String, reader: String, until: Long): ByteArray = "ego/mail-reader/v1\n$owner\n$reader\n$until".toByteArray()

    fun peekBytes(owner: String, reader: String, ts: Long, since: Long): ByteArray = "ego/mail-peek/v1\n$owner\n$reader\n$ts\n$since".toByteArray()

    fun alert(fields: JsonObject, to: String): String {
        val type = (fields["type"] as? JsonPrimitive)?.contentOrNull
        val from = (fields["from_addr"] as? JsonPrimitive)?.contentOrNull
        return if (type == "contact_request" && from != null && from != to) ALERT_REQUEST else ""
    }

    fun seal(plaintext: String, to: String, ed25519: ByteArray, mlkem: String?, alert: String = ""): Sealed {
        val kem = mlkem?.takeIf { MessengerPQ.isKemPublic(it) }
        val e = MessengerPQ.seal(plaintext, ed25519, kem)
        val id = Hex.encode(Blake3.hash(e.ct.toByteArray()).copyOfRange(0, 16))
        return Sealed(to, e.ephPub, e.nonce, e.ct, id, alert)
    }

    fun sendBytes(by: String, to: String, ts: Long, id: String): ByteArray = "ego/mail-send/v1\n$by\n$to\n$ts\n$id".toByteArray()

    fun getBytes(owner: String, ts: Long): ByteArray = "$GET_DOMAIN\n$owner\n$ts".toByteArray()

    data class ContactCard(val address: String, val ed25519: ByteArray, val name: String, val endpoint: String, val token: String) {
        val text: String
            get() = "egocontact1:$address:${b64(ed25519)}:${b64(name.toByteArray())}:${b64(endpoint.toByteArray())}:$token"

        override fun equals(other: Any?): Boolean = other is ContactCard && other.text == text

        override fun hashCode(): Int = text.hashCode()

        companion object {
            fun parse(text: String): ContactCard? {
                val trimmed = text.trim()
                if (!trimmed.startsWith("egocontact1:")) return null
                val parts = trimmed.removePrefix("egocontact1:").split(":")
                if (parts.size < 4 || !parts[0].startsWith("ego") || parts[0].length > 90) return null
                val ed = unb64(parts[1]) ?: return null
                if (ed.size != 32) return null
                fun decoded(s: String) = unb64(s)?.let { runCatching { String(it, Charsets.UTF_8) }.getOrNull() } ?: ""
                return ContactCard(parts[0], ed, decoded(parts[2]), decoded(parts[3]), if (parts.size > 4) parts[4] else "")
            }
        }
    }

    fun chain(shared: ByteArray, sending: Boolean, me: String, peer: String): ByteArray {
        val lowerIsMine = bytesBefore(me.toByteArray(), peer.toByteArray())
        return Blake3Kdf.deriveKey(if (lowerIsMine == sending) "ego ratchet chain-1 v1" else "ego ratchet chain-2 v1", shared)
    }

    fun next(chain: ByteArray): ByteArray = Blake3Kdf.deriveKey("ego chain next v1", chain)

    fun messageKey(chain: ByteArray): ByteArray = Blake3Kdf.deriveKey("ego msg key v1", chain)

    fun messageKey(shared: ByteArray, sending: Boolean, me: String, peer: String, seq: Long): ByteArray? {
        if (seq <= 0 || seq > MAX_SEQ) return null
        var c = chain(shared, sending, me, peer)
        for (i in 1 until seq) c = next(c)
        return messageKey(c)
    }

    fun decrypt(bundle: Bundle, seq: Long, me: String, keys: List<String>, ratchet: RatchetCache? = null): Pair<String, String>? {
        for (key in keys) {
            if (key.isEmpty()) continue
            decrypt(bundle, seq, me, key, ratchet)?.let { return it to key }
        }
        return null
    }

    fun decrypt(bundle: Bundle, seq: Long, me: String, sharedKeyHex: String, ratchet: RatchetCache? = null): String? {
        val shared = Hex.decode(sharedKeyHex) ?: return null
        if (shared.size != 32) return null
        val nonce = Hex.decode(bundle.nonceHex) ?: return null
        val ct = Hex.decode(bundle.ctHex) ?: return null
        val sending = bundle.from == me
        val peer = if (sending) bundle.to else bundle.from
        if (seq > 0) {
            val key = ratchet?.key(shared, sending, me, peer, seq) ?: messageKey(shared, sending, me, peer, seq)
            if (key != null) AesGcm.open(key, nonce, ct)?.let { return String(it, Charsets.UTF_8) }
        }
        return AesGcm.open(shared, nonce, ct)?.let { String(it, Charsets.UTF_8) }
    }

    sealed class Body {
        data class Text(val text: String) : Body()
        data class Reply(val text: String, val to: String) : Body()
        data class React(val target: String, val code: String, val remove: Boolean) : Body()
        data class Edit(val target: String, val text: String) : Body()
        data class Delete(val target: String) : Body()
        data class File(val link: String) : Body()
        data class Other(val type: String, val content: String) : Body()
    }

    private fun obj(content: String): JsonObject? = runCatching { egoJson.parseToJsonElement(content) as? JsonObject }.getOrNull()

    private fun JsonObject.str(name: String): String? = (this[name] as? JsonPrimitive)?.takeIf { it.isString }?.content

    fun body(type: String, content: String): Body {
        when (type) {
            "text" -> return Body.Text(content)
            "reply" -> {
                val o = obj(content)
                val to = o?.str("reply_to")
                val text = o?.str("text")
                return if (to != null && text != null) Body.Reply(text, to) else Body.Text(content)
            }
            "reaction" -> {
                val o = obj(content)
                val target = o?.str("target")
                val emoji = o?.str("emoji")
                if (target != null && emoji != null) {
                    val remove = (o["remove"] as? JsonPrimitive)?.booleanOrNull ?: false
                    return Body.React(target, emoji, remove)
                }
            }
            "edit" -> {
                val o = obj(content)
                val target = o?.str("target")
                val text = o?.str("text")
                if (target != null && text != null) return Body.Edit(target, text)
            }
            "delete" -> obj(content)?.str("target")?.let { return Body.Delete(it) }
            "file_bundle" -> return Body.File(content)
        }
        return Body.Other(type, content)
    }

    fun encode(body: Body): Pair<String, String> = when (body) {
        is Body.Text -> "text" to body.text
        is Body.Reply -> "reply" to buildJsonObject {
            put("reply_to", body.to)
            put("text", body.text)
        }.toString()
        is Body.React -> "reaction" to buildJsonObject {
            put("emoji", body.code)
            put("remove", body.remove)
            put("target", body.target)
        }.toString()
        is Body.Edit -> "edit" to buildJsonObject {
            put("target", body.target)
            put("text", body.text)
        }.toString()
        is Body.Delete -> "delete" to buildJsonObject { put("target", body.target) }.toString()
        is Body.File -> "file_bundle" to body.link
        is Body.Other -> body.type to body.content
    }

    @Serializable
    data class AITurn(val role: String, val content: String)
}

class RatchetCache {
    private val entries = HashMap<String, Pair<Long, ByteArray>>()

    @Synchronized
    fun key(shared: ByteArray, sending: Boolean, me: String, peer: String, seq: Long): ByteArray? {
        if (seq <= 0 || seq > Messenger.MAX_SEQ) return null
        val id = "${Hex.encode(shared)}|$sending|$me|$peer"
        var n = 1L
        var c = Messenger.chain(shared, sending, me, peer)
        val cached = entries[id]
        if (cached != null && cached.first <= seq) {
            n = cached.first
            c = cached.second
        }
        while (n < seq) {
            c = Messenger.next(c)
            n += 1
        }
        if ((entries[id]?.first ?: 0L) < seq) entries[id] = seq to c
        return Messenger.messageKey(c)
    }
}

object MessengerPQ {
    class Failure(message: String) : Exception(message)

    const val GRACE_SECONDS = 14 * 86_400L
    const val KEY_RESEND = 86_400L
    const val KEY_GIVE_UP = 30 * 86_400L
    const val TELL_RESEND = 10 * 60L
    const val REKEY_RESEND = 10 * 60L
    const val REKEY_GIVE_UP = 7 * 86_400L

    fun isUpper(me: String, peer: String): Boolean = bytesBefore(peer.toByteArray(), me.toByteArray())

    private fun call(kind: String, seed: ByteArray?, request: JsonObject): JsonObject {
        val answer = runCatching { WalletCore.messenger(kind, seed?.copyOfRange(0, minOf(32, seed.size)), request.toString()) }
            .getOrElse { throw Failure(it.message ?: "The wallet core is not in this build.") }
        val o = runCatching { egoJson.parseToJsonElement(answer) as? JsonObject }.getOrNull() ?: throw Failure("no answer")
        (o["error"] as? JsonPrimitive)?.contentOrNull?.let { throw Failure(it) }
        return o
    }

    private fun string(name: String, o: JsonObject): String = (o[name] as? JsonPrimitive)?.contentOrNull ?: throw Failure("missing $name")

    fun kemPublic(seed: ByteArray): String = string("mlkem", call("kem_public", seed, JsonObject(emptyMap())))

    fun kemDigest(key: String): String = string("digest", call("kem_digest", null, buildJsonObject { put("key", key) }))

    fun base(keyHex: String): String = string("base", call("base", null, buildJsonObject { put("key", keyHex) }))

    fun tag(root: String, label: String): String = string("tag", call("tag", null, buildJsonObject {
        put("root", root)
        put("label", label)
    }))

    fun isKemPublic(hex: String): Boolean = hex.length == 2 * 1184 && Hex.decode(hex) != null

    data class Rekey(val base: String, val kemCt: String, val eph: String, val confirm: String, val root: String, val ack: String)

    fun makeRekey(seed: ByteArray, me: String, peer: String, sharedKey: String, peerEd25519: String, peerMlkem: String): Rekey {
        val ed = Messenger.publicKey(peerEd25519)?.let { Hex.encode(it) } ?: peerEd25519
        val r = call("make_rekey", seed, buildJsonObject {
            put("me", me)
            put("peer", peer)
            put("shared_key", sharedKey)
            put("peer_ed25519", ed)
            put("peer_mlkem", peerMlkem)
        })
        return Rekey(string("base", r), string("kem_ct", r), string("eph", r), string("confirm", r), string("root", r), string("ack", r))
    }

    fun acceptRekey(seed: ByteArray, me: String, from: String, oldKey: String, kemCt: String, eph: String, confirm: String): Pair<String, String> {
        val r = call("accept_rekey", seed, buildJsonObject {
            put("me", me)
            put("from", from)
            put("old_key", oldKey)
            put("kem_ct", kemCt)
            put("eph", eph)
            put("confirm", confirm)
        })
        return string("root", r) to string("ack", r)
    }

    data class Envelope(val ephPub: String, val nonce: String, val ct: String)

    fun seal(plaintext: String, toEd25519: ByteArray, mlkem: String?): Envelope {
        val r = call("seal", null, buildJsonObject {
            put("to_ed25519", Hex.encode(toEd25519))
            put("plaintext", plaintext)
            if (!mlkem.isNullOrEmpty()) put("to_mlkem", mlkem)
        })
        return Envelope(string("eph_pub", r), string("nonce", r), string("ct", r))
    }

    fun open(seed: ByteArray, ephPub: String, nonce: String, ct: String): String =
        string("plaintext", call("open", seed, buildJsonObject {
            put("eph_pub", ephPub)
            put("nonce", nonce)
            put("ct", ct)
        }))

    data class Signature(val ed: String, val dilPk: String, val dilSig: String)

    fun pqSign(seed: ByteArray, kind: String, from: String, to: String, fields: List<String>): Signature {
        val r = call("pq_sign", seed, buildJsonObject {
            put("kind", kind)
            put("from", from)
            put("to", to)
            put("fields", JsonArray(fields.map { JsonPrimitive(it) }))
        })
        return Signature(string("ed_sig", r), string("dil_pk", r), string("dil_sig", r))
    }

    fun pqVerify(ed25519: String, kind: String, from: String, to: String, fields: List<String>, signature: Signature, pin: String? = null): Boolean {
        val ed = Messenger.publicKey(ed25519) ?: return false
        return runCatching {
            val r = call("pq_verify", null, buildJsonObject {
                put("ed25519", Hex.encode(ed))
                put("kind", kind)
                put("from", from)
                put("to", to)
                put("fields", JsonArray(fields.map { JsonPrimitive(it) }))
                put("ed_sig", signature.ed)
                put("dil_pk", signature.dilPk)
                put("dil_sig", signature.dilSig)
                if (pin != null) put("pin", pin)
            })
            r["ok"]?.jsonPrimitive?.boolean == true
        }.getOrDefault(false)
    }

    data class ContactFields(
        val kind: String, val from: String, val to: String, val name: String, val ed25519: String,
        val kyber: String, val sharedKey: String, val endpoint: String, val extra: String,
    ) {
        fun request(): MutableMap<String, JsonElement> = linkedMapOf(
            "kind" to JsonPrimitive(kind), "from" to JsonPrimitive(from), "to" to JsonPrimitive(to), "name" to JsonPrimitive(name),
            "ed25519" to JsonPrimitive(ed25519), "kyber" to JsonPrimitive(kyber), "shared_key" to JsonPrimitive(sharedKey),
            "endpoint" to JsonPrimitive(endpoint), "extra" to JsonPrimitive(extra),
        )

        companion object {
            fun of(inner: Messenger.Inner, to: String): ContactFields? {
                val from = inner.fromAddr ?: return null
                val ed = inner.fromEd25519 ?: return null
                return when (inner.type) {
                    "contact_request" -> {
                        val shared = inner.fromSharedKey ?: return null
                        ContactFields("request", from, to, inner.fromName ?: "", ed, inner.fromKyber ?: "", shared, inner.fromEndpoint ?: "", inner.bundleToken ?: "")
                    }
                    "contact_response" -> ContactFields(
                        "response", from, to, inner.fromName ?: "", ed, inner.fromKyber ?: "", inner.sharedKey ?: "",
                        inner.fromEndpoint ?: "", if (inner.approved == true) "approved" else "declined",
                    )
                    else -> null
                }
            }
        }
    }

    fun contactSig(seed: ByteArray, fields: ContactFields): JsonObject {
        val r = call("contact_sign", seed, JsonObject(fields.request()))
        return buildJsonObject {
            put("to", fields.to)
            put("ed", string("ed", r))
            put("dil_pk", string("dil_pk", r))
            put("dil_sig", string("dil_sig", r))
        }
    }

    fun contactVerify(fields: ContactFields, signature: Signature, pin: String? = null): Boolean {
        val request = fields.request()
        request["ed"] = JsonPrimitive(signature.ed)
        request["dil_pk"] = JsonPrimitive(signature.dilPk)
        request["dil_sig"] = JsonPrimitive(signature.dilSig)
        if (pin != null) request["pin"] = JsonPrimitive(pin)
        return runCatching { call("contact_verify", null, JsonObject(request))["ok"]?.jsonPrimitive?.boolean == true }.getOrDefault(false)
    }

    sealed class ContactCheck {
        data object Signed : ContactCheck()
        data object Unsigned : ContactCheck()
        data class Bad(val why: String) : ContactCheck()
    }

    fun check(inner: Messenger.Inner, me: String, pin: String? = null): ContactCheck {
        val sig = inner.sig
        if (sig == null || (sig.ed.isEmpty() && sig.dilSig.isEmpty())) return ContactCheck.Unsigned
        if (sig.to != me) return ContactCheck.Bad("it is addressed to another wallet")
        val fields = ContactFields.of(inner, sig.to) ?: return ContactCheck.Bad("its key is unreadable")
        val ed = Messenger.publicKey(fields.ed25519) ?: return ContactCheck.Bad("its key is unreadable")
        if (!contactVerify(fields, Signature(sig.ed, sig.dilPk, sig.dilSig), pin)) return ContactCheck.Bad("its signature does not verify")
        val chain = EgoChain.TESTNET
        if (EgoAddress.address(ed, chain.chainId, chain.hrp) == fields.from) return ContactCheck.Signed
        val dil = Hex.decode(sig.dilPk)
        if (dil != null && dil.isNotEmpty()) {
            if (EgoAddress.address(dil, chain.chainId, chain.hrp) == fields.from) return ContactCheck.Signed
            if (EgoAddress.of(ed + Blake3.hash(dil), EgoChain.MAINNET) == fields.from) return ContactCheck.Signed
        }
        return ContactCheck.Bad("the signing key does not own the address it claims")
    }

    fun contactBytes(f: ContactFields): ByteArray {
        val digest = Hex.encode(Blake3Kdf.deriveKey("ego contact key digest v1", f.sharedKey.trim().toByteArray()))
        return framed("ego/contact/v1", listOf(f.kind, f.from, f.to, f.name, f.ed25519, f.kyber, digest, f.endpoint, f.extra))
    }

    fun pqBytes(kind: String, from: String, to: String, fields: List<String>): ByteArray = framed("ego/messenger-pq/v1", listOf(kind, from, to) + fields)

    internal fun framed(tag: String, parts: List<String>): ByteArray {
        val out = java.io.ByteArrayOutputStream()
        out.write(tag.toByteArray())
        for (part in parts) {
            val bytes = part.toByteArray()
            val n = bytes.size
            out.write(byteArrayOf((n ushr 24).toByte(), (n ushr 16).toByte(), (n ushr 8).toByte(), n.toByte()))
            out.write(bytes)
        }
        return out.toByteArray()
    }

    private fun flag(dm2: Boolean) = if (dm2) "1" else "0"

    fun keyMessage(seed: ByteArray, me: String, to: String, mlkem: String, dm2: Boolean): JsonObject {
        val s = pqSign(seed, "key", me, to, listOf(mlkem, flag(dm2)))
        return buildJsonObject {
            put("type", "pq_key")
            put("from", me)
            put("to", to)
            put("mlkem", mlkem)
            put("dm2", dm2)
            put("ed_sig", s.ed)
            put("dil_pk", s.dilPk)
            put("dil_sig", s.dilSig)
        }
    }

    fun rekeyMessage(seed: ByteArray, me: String, peer: String, sharedKey: String, peerEd25519: String, peerMlkem: String, mlkem: String, dm2: Boolean): Pair<JsonObject, Rekey> {
        val r = makeRekey(seed, me, peer, sharedKey, peerEd25519, peerMlkem)
        val s = pqSign(seed, "rekey", me, peer, listOf(r.base, r.kemCt, r.eph, r.confirm, mlkem, flag(dm2)))
        return buildJsonObject {
            put("type", "pq_rekey")
            put("from", me)
            put("to", peer)
            put("base", r.base)
            put("kem_ct", r.kemCt)
            put("eph", r.eph)
            put("confirm", r.confirm)
            put("mlkem", mlkem)
            put("dm2", dm2)
            put("ed_sig", s.ed)
            put("dil_pk", s.dilPk)
            put("dil_sig", s.dilSig)
        } to r
    }

    fun ackMessage(me: String, to: String, confirm: String): JsonObject = buildJsonObject {
        put("type", "pq_rekey_ack")
        put("from", me)
        put("to", to)
        put("confirm", confirm)
    }

    fun verifyKey(inner: Messenger.Inner, ed25519: String, pin: String? = null): Boolean {
        if (inner.type != "pq_key") return false
        val from = inner.from ?: return false
        val to = inner.to ?: return false
        val mlkem = inner.mlkem ?: return false
        return pqVerify(ed25519, "key", from, to, listOf(mlkem, flag(inner.dm2 ?: false)), inner.pqSignature, pin)
    }

    fun verifyRekey(inner: Messenger.Inner, ed25519: String, pin: String? = null): Boolean {
        if (inner.type != "pq_rekey") return false
        val from = inner.from ?: return false
        val to = inner.to ?: return false
        val base = inner.base ?: return false
        val kemCt = inner.kemCt ?: return false
        val eph = inner.eph ?: return false
        val confirm = inner.confirm ?: return false
        return pqVerify(ed25519, "rekey", from, to, listOf(base, kemCt, eph, confirm, inner.mlkem ?: "", flag(inner.dm2 ?: false)), inner.pqSignature, pin)
    }
}

@Serializable
private data class MailAnswer(val mail: List<Messenger.Kept> = emptyList(), val more: Boolean? = null)

@Serializable
private data class SentAnswer(val sent: Boolean = false)

@Serializable
private data class AIAnswer(val answer: String)

suspend fun GatewayClient.mail(key: EgoKey, since: Long): Pair<List<Messenger.Kept>, Boolean> {
    val ts = System.currentTimeMillis() / 1000
    val sig = key.sign(Messenger.getBytes(key.address, ts))
    val answer = call("mail.get", buildJsonObject {
        put("owner", key.address)
        put("ts", ts)
        put("since", since)
        put("pubkey", key.wireKey)
        put("sig", Hex.encode(sig))
    }, MailAnswer.serializer())
    return answer.mail to (answer.more ?: false)
}

suspend fun GatewayClient.sendMail(sealed: Messenger.Sealed, key: EgoKey) {
    val ts = System.currentTimeMillis() / 1000
    val sig = key.sign(Messenger.sendBytes(key.address, sealed.to, ts, sealed.id))
    call("mail.send", buildJsonObject {
        put("mail", egoJson.encodeToJsonElement(Messenger.Sealed.serializer(), sealed))
        put("by", key.address)
        put("ts", ts)
        put("pubkey", key.wireKey)
        put("sig", Hex.encode(sig))
    }, SentAnswer.serializer(), "storage")
}

suspend fun GatewayClient.askEgoAI(question: String, history: List<Messenger.AITurn>): String =
    call("ai.ask", buildJsonObject {
        put("question", question)
        put("history", JsonArray(history.map { egoJson.encodeToJsonElement(Messenger.AITurn.serializer(), it) }))
    }, AIAnswer.serializer()).answer
