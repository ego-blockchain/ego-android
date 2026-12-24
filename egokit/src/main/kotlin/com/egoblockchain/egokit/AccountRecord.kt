package com.egoblockchain.egokit

import kotlinx.serialization.EncodeDefault
import kotlinx.serialization.ExperimentalSerializationApi
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import java.security.MessageDigest

class AccountRecordError(message: String) : Exception(message)

@OptIn(ExperimentalSerializationApi::class)
object AccountRecord {
    const val DOMAIN = "ego/account-record/v1"
    const val DELIVER_DOMAIN = "ego/messenger-deliver/v1"
    const val DESKTOP = "desktop"
    const val PHONE = "phone"
    const val PLACES = 4
    const val MAX_SENT = 300

    @Serializable
    data class Envelope(val owner: String, val pubkey: String, val slot: String, val ver: Long, val data: String, val sig: String)

    @Serializable
    data class Contact(
        val address: String,
        @EncodeDefault val name: String = "",
        val ed25519: String,
        @SerialName("shared_key_hex") val sharedKeyHex: String,
        @EncodeDefault val endpoint: String = "",
        @EncodeDefault @SerialName("name_at") val nameAt: Long = 0,
        @SerialName("prev_key_hex") val prevKeyHex: String = "",
        @SerialName("prev_until") val prevUntil: Long = 0,
        val pq: Boolean = false,
    ) {
        fun keys(now: Long): List<String> =
            if (prevKeyHex.isNotEmpty() && now <= prevUntil && prevKeyHex != sharedKeyHex) listOf(sharedKeyHex, prevKeyHex) else listOf(sharedKeyHex)
    }

    @Serializable
    data class Block(val address: String, val blocked: Boolean, val at: Long)

    @Serializable
    data class Rename(val address: String, val name: String, val at: Long)

    fun merge(incoming: List<Block>, list: MutableList<Block>, now: Long): Boolean {
        var changed = false
        for (b in incoming) {
            if (b.at > now + 600 || !b.address.startsWith("ego")) continue
            val i = list.indexOfFirst { it.address == b.address }
            if (i >= 0) {
                if (b.at > list[i].at) {
                    list[i] = b
                    changed = true
                }
            } else {
                list.add(b)
                changed = true
            }
        }
        return changed
    }

    @Serializable
    data class File(
        val cid: String,
        @EncodeDefault val name: String = "",
        @EncodeDefault val size: Long = 0,
        @SerialName("key_nonce_hex") val keyNonceHex: String,
        @EncodeDefault @SerialName("stored_at") val storedAt: Long = 0,
        @EncodeDefault val received: Boolean = false,
    ) {
        fun shareLink(from: String): String = "egoshare1:$cid:$keyNonceHex:${b64(name.toByteArray())}:$from"

        val isPicture: Boolean
            get() {
                val lower = name.lowercase()
                return listOf("jpg", "jpeg", "png", "heic", "gif", "webp").any { lower.endsWith(".$it") }
            }
    }

    @Serializable
    data class Sent(
        val id: String,
        val to: String,
        val content: String,
        @SerialName("message_type") val messageType: String,
        val ts: Long,
    )

    @Serializable
    data class Content(
        @EncodeDefault val v: Int = 0,
        @EncodeDefault val name: String = "",
        @EncodeDefault val bundle: String = "",
        @EncodeDefault val contacts: List<Contact> = emptyList(),
        @EncodeDefault val files: List<File> = emptyList(),
        @EncodeDefault val payments: List<HistoryItem> = emptyList(),
        @EncodeDefault val sent: List<Sent> = emptyList(),
        @EncodeDefault @SerialName("want_history") val wantHistory: Long = 0,
        @EncodeDefault val avatar: String = "",
        @EncodeDefault @SerialName("avatar_at") val avatarAt: Long = 0,
        @EncodeDefault val token: String = "",
        @EncodeDefault @SerialName("name_at") val nameAt: Long = 0,
        @EncodeDefault val blocks: List<Block> = emptyList(),
        @EncodeDefault val renames: List<Rename> = emptyList(),
        @EncodeDefault val dm2: Boolean = false,
    )

    @Serializable
    data class Delivery(
        val owner: String,
        val pubkey: String,
        val ts: Long,
        val to: String,
        @SerialName("to_ed25519") val toEd25519: String,
        val bundle: String,
        val sig: String,
    )

    private fun sha256(bytes: ByteArray): ByteArray = MessageDigest.getInstance("SHA-256").digest(bytes)

    fun sha256Hex(bytes: ByteArray): String = Hex.encode(sha256(bytes))

    fun signingBytes(owner: String, slot: String, ver: Long, data: String): ByteArray =
        "$DOMAIN\n$owner\n$slot\n$ver\n${sha256Hex(data.toByteArray())}".toByteArray()

    fun deliverBytes(owner: String, to: String, ts: Long, bundle: String): ByteArray =
        "$DELIVER_DOMAIN\n$owner\n$to\n$ts\n${sha256Hex(bundle.toByteArray())}".toByteArray()

    fun recordKey(seed: ByteArray): ByteArray = sha256("$DOMAIN/key\n".toByteArray() + seed)

    fun seal(content: Content, key: EgoKey, slot: String, ver: Long): Envelope {
        val plain = egoJson.encodeToString(Content.serializer(), content).toByteArray()
        val nonce = SecureBytes.random(12)
        val data = b64(nonce + AesGcm.seal(recordKey(key.seed), nonce, plain))
        val owner = key.address
        val sig = key.sign(signingBytes(owner, slot, ver, data))
        return Envelope(owner, key.wireKey, slot, ver, data, Hex.encode(sig))
    }

    fun isGenuine(envelope: Envelope, owner: String, slot: String): Boolean {
        if (envelope.owner != owner || envelope.slot != slot || envelope.ver <= 0) return false
        val pk = Hex.decode(envelope.pubkey) ?: return false
        val sig = Hex.decode(envelope.sig) ?: return false
        if (sig.size != 64 || pk.size < 32) return false
        if (EgoAddress.of(pk, EgoNetwork.current) != owner) return false
        return EgoKey.verify(sig, signingBytes(owner, slot, envelope.ver, envelope.data), pk.copyOfRange(0, 32))
    }

    fun open(envelope: Envelope, key: EgoKey): Content {
        if (!isGenuine(envelope, key.address, envelope.slot)) throw AccountRecordError("This record is not for this wallet.")
        val combined = unb64(envelope.data) ?: throw AccountRecordError("The record is damaged.")
        if (combined.size < 28) throw AccountRecordError("The record is damaged.")
        val plain = AesGcm.open(recordKey(key.seed), combined.copyOfRange(0, 12), combined.copyOfRange(12, combined.size))
            ?: throw AccountRecordError("This record is not for this wallet.")
        return runCatching { egoJson.decodeFromString(Content.serializer(), String(plain, Charsets.UTF_8)) }
            .getOrElse { throw AccountRecordError("This record is not for this wallet.") }
    }

    fun newest(candidates: List<Envelope>, owner: String, slot: String): Envelope? =
        candidates.filter { isGenuine(it, owner, slot) }.maxByOrNull { it.ver }

    fun score(owner: String, node: String): ByteArray = sha256("$owner\n$node".toByteArray())

    fun places(owner: String, nodes: List<String>, count: Int = PLACES): List<String> {
        val unique = nodes.distinct()
        val ranked = unique.map { it to score(owner, it) }.sortedWith { a, b ->
            if (!a.second.contentEquals(b.second)) {
                if (bytesBefore(a.second, b.second)) 1 else -1
            } else {
                a.first.compareTo(b.first)
            }
        }
        return ranked.take(count).map { it.first }
    }

    data class ChatMessage(val bundle: String, val id: String)

    fun chatMessage(from: String, to: String, ts: Long, type: String, text: String, sharedKeyHex: String): ChatMessage {
        val raw = Hex.decode(sharedKeyHex)
        if (raw == null || raw.size != 32) throw AccountRecordError("This contact's key is unreadable.")
        val nonce = SecureBytes.random(12)
        val sealed = AesGcm.seal(raw, nonce, text.toByteArray())
        val nonceHex = Hex.encode(nonce)
        return ChatMessage("egomsg1:$from:$to:$ts:$type:$nonceHex:${Hex.encode(sealed)}", "$ts-${nonceHex.take(8)}")
    }

    fun delivery(bundle: String, contact: Contact, ts: Long, key: EgoKey): Delivery {
        val sig = key.sign(deliverBytes(key.address, contact.address, ts, bundle))
        return Delivery(key.address, key.wireKey, ts, contact.address, contact.ed25519, bundle, Hex.encode(sig))
    }
}

@Serializable
private data class RecordAnswer(val record: AccountRecord.Envelope? = null)

@Serializable
private data class StoredAnswer(val stored: Boolean = false)

@Serializable
private data class DeliverAnswer(val sent: Boolean = false)

suspend fun GatewayClient.accountRecord(owner: String, slot: String): AccountRecord.Envelope? =
    call("account.get", buildJsonObject {
        put("owner", owner)
        put("slot", slot)
    }, RecordAnswer.serializer()).record

suspend fun GatewayClient.putAccountRecord(envelope: AccountRecord.Envelope) {
    call("account.put", buildJsonObject {
        put("record", egoJson.encodeToJsonElement(AccountRecord.Envelope.serializer(), envelope))
    }, StoredAnswer.serializer(), "storage")
}

suspend fun GatewayClient.deliver(delivery: AccountRecord.Delivery) {
    call("messenger.deliver", egoJson.encodeToJsonElement(AccountRecord.Delivery.serializer(), delivery), DeliverAnswer.serializer())
}
