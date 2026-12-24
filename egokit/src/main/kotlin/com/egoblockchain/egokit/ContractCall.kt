package com.egoblockchain.egokit

import kotlinx.serialization.Serializable
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.put

class ContractCallError(message: String) : Exception(message) {
    override fun equals(other: Any?): Boolean = other is ContractCallError && other.message == message
    override fun hashCode(): Int = message.hashCode()

    companion object {
        const val HEX_RULE = "Hex arguments must be pairs of 0-9 and a-f, at most 16 KB."
        const val KIND_RULE = "Arguments must be text, a number, a list of numbers, or { hex: \"…\" }."
        val badContract get() = ContractCallError("That is not a contract address.")
        val badFunction get() = ContractCallError("Function names use only letters, digits and _, at most 64.")
        fun badArguments(why: String) = ContractCallError(why)
    }
}

data class ContractArgs(val hex: String, val shown: String, val text: String? = null) {
    companion object {
        val empty = ContractArgs("", "")
    }
}

data class ContractArgsView(val fingerprints: List<String>, val rest: String)

@Serializable
data class ContractQueryResult(
    val success: Boolean,
    val returnHex: String = "",
    val error: String? = null,
    val ruUsed: Long? = null,
) {
    val value: Long get() = ContractCalls.value(returnHex)
}

object ContractCalls {
    const val TX_TYPE = "call"
    const val FEE: Long = 600_000
    const val MAX_ARG_BYTES = 16 * 1024
    const val MAX_NUMBERS = 64
    const val SHOWN_TEXT_SCALARS = 300
    const val SHOWN_HEX_CHARS = 64
    const val APP_FILE = "/ego-app.json"
    const val MAX_ACTIVITY = 1_000

    private fun isLowerHex(c: Char) = c in '0'..'9' || c in 'a'..'f'
    private fun isWord(c: Char) = c in '0'..'9' || c in 'a'..'z' || c in 'A'..'Z' || c == '_'

    fun isContractAddress(a: String): Boolean =
        (a.length == 40 && a.all(::isLowerHex)) || (a.startsWith(EgoNetwork.current.prefix) && a.toByteArray().size <= 100)

    fun isFunctionName(f: String): Boolean = f.isNotEmpty() && f.toByteArray().size <= 64 && f.all(::isWord)

    fun isArgsHex(h: String): Boolean = h.length % 2 == 0 && h.length <= 2 * MAX_ARG_BYTES && h.all(::isLowerHex)

    fun memo(entrypoint: String, argsHex: String): String = "call:$entrypoint:" + Blake3.hex(argsHex.toByteArray()).take(16)

    fun text(s: String): ContractArgs {
        val bytes = s.toByteArray()
        if (bytes.size > MAX_ARG_BYTES) throw ContractCallError.badArguments("Text arguments can be at most 16 KB.")
        val scalars = s.codePoints().limit(SHOWN_TEXT_SCALARS.toLong()).toArray()
        val shown = String(scalars, 0, scalars.size)
        val more = if (shown.toByteArray().size < bytes.size) "…" else ""
        return ContractArgs(Hex.encode(bytes), "\"$shown$more\"", s)
    }

    fun numbers(values: List<String>): ContractArgs {
        if (values.size > MAX_NUMBERS) throw ContractCallError.badArguments("At most 64 number arguments.")
        val hex = StringBuilder()
        val shown = mutableListOf<String>()
        for (raw in values) {
            val t = raw.trim()
            val n = if (t.startsWith("-") || t.startsWith("+") || t.isEmpty() || !t.all { it in '0'..'9' }) null
            else runCatching { java.lang.Long.parseUnsignedLong(t) }.getOrNull()
            n ?: throw ContractCallError.badArguments("Numbers must be whole and between 0 and 18446744073709551615.")
            hex.append(Hex.encode(n.leBytes()))
            shown.add(java.lang.Long.toUnsignedString(n))
        }
        return ContractArgs(hex.toString(), shown.joinToString(", "))
    }

    fun hex(raw: String): ContractArgs {
        var h = raw
        while (h.startsWith("0x")) h = h.substring(2)
        val lower = h.lowercase()
        if (!isArgsHex(lower)) throw ContractCallError.badArguments(ContractCallError.HEX_RULE)
        val more = if (lower.length > SHOWN_HEX_CHARS) "…" else ""
        return ContractArgs(lower, "hex ${lower.take(SHOWN_HEX_CHARS)}$more")
    }

    fun decode(kind: String?, value: JsonElement?): ContractArgs = when (kind ?: "none") {
        "none" -> ContractArgs.empty
        "text" -> text((value as? JsonPrimitive)?.takeIf { it.isString }?.content ?: "")
        "u64" -> {
            val list = value as? JsonArray ?: throw ContractCallError.badArguments("Number arguments must be a list.")
            numbers(list.map { (it as? JsonPrimitive)?.content ?: it.toString() })
        }
        "hex" -> hex((value as? JsonPrimitive)?.takeIf { it.isString }?.content ?: "")
        else -> throw ContractCallError.badArguments(ContractCallError.KIND_RULE)
    }

    fun view(text: String): ContractArgsView {
        val prints = mutableListOf<String>()
        val rest = mutableListOf<String>()
        for (word in text.split(Regex("\\s+")).filter { it.isNotEmpty() }) {
            val body = word.removePrefix("sha256:")
            if (word.startsWith("sha256:") && body.length == 64 && body.all(::isLowerHex)) prints.add(word) else rest.add(word)
        }
        return ContractArgsView(prints, rest.joinToString(" "))
    }

    fun value(returnHex: String): Long {
        val bytes = Hex.decode(returnHex) ?: ByteArray(0)
        var out = 0L
        bytes.take(8).forEachIndexed { i, b -> out = out or ((b.toLong() and 0xff) shl (8 * i)) }
        return out
    }

    fun appContract(data: ByteArray): String? {
        val obj = runCatching { egoJson.parseToJsonElement(String(data, Charsets.UTF_8)).jsonObject }.getOrNull() ?: return null
        val raw = (obj["contract"] as? JsonPrimitive)?.takeIf { it.isString }?.contentOrNull ?: return null
        val c = raw.trim().lowercase()
        return if (isContractAddress(c)) c else null
    }
}

class SiteRateLimit(val limit: Int, val windowSeconds: Long) {
    private val hits = mutableMapOf<String, List<Long>>()

    @Synchronized
    fun allow(site: String, nowMs: Long = System.currentTimeMillis()): Boolean {
        val recent = (hits[site] ?: emptyList()).filter { nowMs - it < windowSeconds * 1000 }
        if (recent.size >= limit) {
            hits[site] = recent
            return false
        }
        hits[site] = recent + nowMs
        return true
    }
}

fun Transactions.contractCall(
    key: EgoKey, contract: String, entrypoint: String, argsHex: String, nonce: Long,
    fee: Long = ContractCalls.FEE, timestamp: Long = System.currentTimeMillis() / 1000,
): SignedTransaction {
    if (!ContractCalls.isContractAddress(contract)) throw ContractCallError.badContract
    if (!ContractCalls.isFunctionName(entrypoint)) throw ContractCallError.badFunction
    if (!ContractCalls.isArgsHex(argsHex)) throw ContractCallError.badArguments(ContractCallError.HEX_RULE)
    return sign(key, contract, 0, nonce, fee, ContractCalls.memo(entrypoint, argsHex), ContractCalls.TX_TYPE, timestamp, 3)
        .copy(contractAddr = contract, entrypoint = entrypoint, callArgs = argsHex)
}

suspend fun GatewayClient.contractQuery(contract: String, entrypoint: String, caller: String, argsHex: String): ContractQueryResult =
    call("contract.query", buildJsonObject {
        put("contractAddr", contract)
        put("entrypoint", entrypoint)
        put("caller", caller)
        put("argsHex", argsHex)
    }, ContractQueryResult.serializer())

suspend fun GatewayClient.contractActivity(contract: String, limit: Int): JsonElement =
    call("contract.getActivity", buildJsonObject {
        put("contractAddr", contract)
        put("limit", limit.coerceIn(1, ContractCalls.MAX_ACTIVITY))
    }, JsonElement.serializer())

@Serializable
private data class StateAnswer(val value: String? = null)

suspend fun GatewayClient.contractState(contract: String, prefix: String, key: String): String? =
    call("contract.getState", buildJsonObject {
        put("contractAddr", contract)
        put("prefix", prefix)
        put("key", key)
    }, StateAnswer.serializer()).value

suspend fun GatewayClient.isConfirmed(hash: String): Boolean {
    val found = call("wallet.getTransaction", buildJsonObject { put("hash", hash) }, JsonElement.serializer())
    return (found as? JsonObject)?.str("hash") == hash
}

fun JsonElement?.orNull(): JsonElement = this ?: JsonNull

fun JsonObject.str(name: String): String? = (this[name] as? JsonPrimitive)?.takeIf { it.isString }?.content
