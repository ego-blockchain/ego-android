package com.egoblockchain.egokit

import com.sun.jna.Library
import com.sun.jna.Native
import com.sun.jna.NativeLong
import com.sun.jna.Pointer
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.jsonPrimitive

internal interface CoreLibrary : Library {
    fun ego_wallet_addresses(seed: ByteArray, seedLen: NativeLong): Pointer?
    fun ego_wallet_sign_evm(seed: ByteArray, seedLen: NativeLong, request: String): Pointer?
    fun ego_wallet_sign_utxo(seed: ByteArray, seedLen: NativeLong, request: String): Pointer?
    fun ego_wallet_sign_transfer(seed: ByteArray, seedLen: NativeLong, request: String): Pointer?
    fun ego_wallet_presale_iou(request: String): Pointer?
    fun ego_wallet_presale_open(iou: String, password: String): Pointer?
    fun ego_wallet_shielded(kind: String, seed: ByteArray, seedLen: NativeLong, request: String): Pointer?
    fun ego_wallet_dilithium_public_key(seed: ByteArray, seedLen: NativeLong): Pointer?
    fun ego_wallet_dilithium_sign(seed: ByteArray, seedLen: NativeLong, message: ByteArray?, messageLen: NativeLong): Pointer?
    fun ego_wallet_messenger(kind: String, seed: ByteArray?, seedLen: NativeLong, request: String): Pointer?
    fun ego_ai_answer(question: String, lastQuestion: String): Pointer?
    fun ego_wallet_string_free(p: Pointer)
}

class CoreUnavailable : Exception("The wallet core library is not in this build.")

class CoreError(message: String) : Exception(message)

object WalletCore {
    private val json = Json { ignoreUnknownKeys = true }

    private val library: CoreLibrary? by lazy {
        runCatching { Native.load("ego_wallet_core", CoreLibrary::class.java) }.getOrNull()
    }

    val available: Boolean get() = library != null

    internal fun lib(): CoreLibrary = library ?: throw CoreUnavailable()

    internal fun take(p: Pointer?): String {
        p ?: throw CoreError("The wallet core gave no answer.")
        return try {
            p.getString(0, "UTF-8")
        } finally {
            lib().ego_wallet_string_free(p)
        }
    }

    internal fun obj(answer: String): JsonObject {
        val o = runCatching { json.parseToJsonElement(answer) as? JsonObject }.getOrNull()
            ?: throw CoreError("The wallet core sent an answer the app doesn't understand.")
        o["error"]?.let { throw CoreError(it.jsonPrimitive.content) }
        return o
    }

    internal fun len(n: Int) = NativeLong(n.toLong())

    fun addresses(seed: ByteArray): String = take(lib().ego_wallet_addresses(seed, len(seed.size)))

    fun signEvm(seed: ByteArray, request: String): String = take(lib().ego_wallet_sign_evm(seed, len(seed.size), request))

    fun signUtxo(seed: ByteArray, request: String): String = take(lib().ego_wallet_sign_utxo(seed, len(seed.size), request))

    fun signTransfer(seed: ByteArray, request: String): String = take(lib().ego_wallet_sign_transfer(seed, len(seed.size), request))

    fun shielded(kind: String, seed: ByteArray, request: String): String =
        take(lib().ego_wallet_shielded(kind, seed, len(seed.size), request))

    fun messenger(kind: String, seed: ByteArray?, request: String): String =
        take(lib().ego_wallet_messenger(kind, seed, len(seed?.size ?: 0), request))

    fun presaleIou(request: String): String = take(lib().ego_wallet_presale_iou(request))

    fun presaleOpen(iou: String, password: String): String = take(lib().ego_wallet_presale_open(iou, password))

    fun aiAnswer(question: String, lastQuestion: String): String = take(lib().ego_ai_answer(question, lastQuestion))
}

object Dilithium {
    class Signed(val publicKey: ByteArray, val signature: ByteArray)

    fun publicKey(seed: ByteArray): ByteArray {
        val o = WalletCore.obj(WalletCore.take(WalletCore.lib().ego_wallet_dilithium_public_key(seed, WalletCore.len(seed.size))))
        return field(o, "public_key")
    }

    fun sign(seed: ByteArray, message: ByteArray): Signed {
        val raw = WalletCore.lib().ego_wallet_dilithium_sign(
            seed, WalletCore.len(seed.size), if (message.isEmpty()) null else message, WalletCore.len(message.size),
        )
        val o = WalletCore.obj(WalletCore.take(raw))
        return Signed(publicKey(seed), field(o, "signature"))
    }

    private fun field(o: JsonObject, name: String): ByteArray =
        o[name]?.jsonPrimitive?.content?.let { Hex.decode(it) } ?: throw CoreError("The wallet core sent no $name.")
}
