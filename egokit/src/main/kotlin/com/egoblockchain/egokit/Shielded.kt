package com.egoblockchain.egokit

import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.add
import kotlinx.serialization.json.addJsonArray
import kotlinx.serialization.json.addJsonObject
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.longOrNull
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonArray
import java.util.Locale

object Shielded {
    val poolAddress: String get() = EgoNetwork.system("shieldedpool000000000000000000000000000")
    val domains = listOf("desktop", "ext", "ios")
    const val PHONE_DOMAIN = "ios"
    const val RECOVERY_GAP = 20
    const val MAX_SPENDS = 16
    val denominations = listOf(1_000_000L, 10_000_000L, 100_000_000L, 1_000_000_000L, 10_000_000_000L)

    data class Note(
        val domain: String,
        val index: Long,
        val commitment: String,
        val nullifier: String,
        val leafIndex: Int,
        val value: Long,
        val spent: Boolean,
    ) {
        val id: String get() = commitment
    }

    data class Pool(val leaves: List<String>, val feeUegoc: Long)

    data class DepositItem(val value: Long, val index: Long, val memo: String)

    data class DepositPlan(val notes: List<DepositItem>, val remainder: Long)

    data class Withdrawal(val hash: String, val callArgs: String, val to: String, val amount: Long, val fee: Long)

    class Failure(message: String) : Exception(message)

    fun denominate(amount: Long): Pair<List<Long>, Long> {
        var left = amount
        val notes = mutableListOf<Long>()
        for (d in denominations.reversed()) {
            while (left >= d) {
                notes.add(d)
                left -= d
            }
        }
        return notes to left
    }

    suspend fun pool(client: GatewayClient): Pool {
        val leaves = mutableListOf<String>()
        var fee = 0L
        while (true) {
            val page = client.shieldedLeaves(leaves.size)
            leaves += page.leaves
            fee = page.feeUegoc
            if (fee > NonceInfo.MAX_FEE_UEGOC) throw GatewayError.FeeTooHigh(fee)
            if (page.leaves.isEmpty() || leaves.size >= page.nextIndex) break
        }
        return Pool(leaves, fee)
    }

    private fun JsonElement?.long(): Long? = (this as? JsonPrimitive)?.takeIf { !it.isString }?.longOrNull

    suspend fun scan(seed: ByteArray, pool: Pool, client: GatewayClient): List<Note> {
        val found = mutableListOf<Note>()
        for (domain in domains) {
            var from = 0L
            var misses = 0
            while (misses < RECOVERY_GAP) {
                val batch = call("notes", seed, buildJsonObject { put("domain", domain); put("from", from); put("count", RECOVERY_GAP) }) as? JsonArray
                    ?: throw Failure("Bad note list.")
                val ids = batch.mapNotNull { it as? JsonObject }
                val commitments = ids.mapNotNull { it.str("commitment") }
                val nullifiers = ids.mapNotNull { it.str("nullifier") }
                val lookup = client.shieldedLookup(commitments, nullifiers)
                for ((i, id) in ids.withIndex()) {
                    val leafIndex = lookup.leafIndexes.getOrNull(i)
                    if (leafIndex == null || leafIndex >= pool.leaves.size || i >= commitments.size || i >= nullifiers.size) {
                        misses += 1
                        if (misses >= RECOVERY_GAP) break
                        continue
                    }
                    misses = 0
                    val values = call("values", seed, buildJsonObject {
                        putJsonArray("pairs") { addJsonArray { add(commitments[i]); add(pool.leaves[leafIndex]) } }
                    }) as? JsonArray
                    val value = values?.firstOrNull().long() ?: continue
                    found.add(
                        Note(
                            domain, id["index"].long() ?: 0, commitments[i], nullifiers[i], leafIndex, value,
                            lookup.spent.getOrNull(i) ?: false,
                        ),
                    )
                }
                from += RECOVERY_GAP
            }
        }
        return found
    }

    fun planDeposit(seed: ByteArray, amount: Long, notes: List<Note>): DepositPlan {
        val next = notes.filter { it.domain == PHONE_DOMAIN }.maxOfOrNull { it.index }?.plus(1) ?: 0
        val plan = call("deposit", seed, buildJsonObject { put("amount_uegoc", amount); put("start_index", next) }) as? JsonObject
            ?: throw Failure("Bad deposit plan.")
        val items = plan["notes"] as? JsonArray ?: throw Failure("Bad deposit plan.")
        return DepositPlan(
            items.mapNotNull { it as? JsonObject }.map { DepositItem(it["value_uegoc"].long() ?: 0, it["index"].long() ?: 0, it.str("memo") ?: "") },
            plan["remainder_uegoc"].long() ?: 0,
        )
    }

    fun prove(seed: ByteArray, notes: List<Note>, pool: Pool, recipient: String): Withdrawal {
        val request = buildJsonObject {
            putJsonArray("leaves") { pool.leaves.forEach { add(it) } }
            putJsonArray("spends") {
                notes.forEach { n ->
                    addJsonObject {
                        put("domain", n.domain)
                        put("index", n.index)
                        put("value_uegoc", n.value)
                        put("leaf_index", n.leafIndex)
                    }
                }
            }
            put("recipient", recipient)
            put("fee_uegoc", pool.feeUegoc)
        }
        val w = call("unshield", seed, request) as? JsonObject ?: throw Failure("Couldn't build the withdrawal.")
        val hash = w.str("hash") ?: throw Failure("Couldn't build the withdrawal.")
        val args = w.str("call_args") ?: throw Failure("Couldn't build the withdrawal.")
        return Withdrawal(hash, args, recipient, w["amount_uegoc"].long() ?: 0, w["fee_uegoc"].long() ?: 0)
    }

    fun transaction(w: Withdrawal, now: Long = System.currentTimeMillis() / 1000): JsonObject {
        val amount = w.amount / 1_000_000.0
        val fee = w.fee / 1_000_000.0
        val summary = String.format(Locale.US, "Unshield %.6f EGOC\n  To:      %s\n  Fee:     %.6f EGOC\n  Payout:  %.6f EGOC", amount, w.to, fee, amount - fee)
        return buildJsonObject {
            put("hash", w.hash)
            put("from", poolAddress)
            put("to", w.to)
            put("amount", w.amount)
            put("memo", JsonNull)
            put("timestamp", now)
            put("signature", "")
            put("status", "Pending")
            put("block_height", JsonNull)
            put("tx_type", "unshield")
            put("fee_uegoc", w.fee)
            put("call_args", w.callArgs)
            put("signed_summary", summary)
        }
    }

    fun call(kind: String, seed: ByteArray, request: JsonObject): JsonElement {
        val body = JsonObject(request + ("network" to JsonPrimitive(EgoNetwork.current.key)))
        val text = WalletCore.shielded(kind, seed, body.toString())
        val parsed = runCatching { egoJson.parseToJsonElement(text) }.getOrElse { throw Failure("No answer from the library.") }
        if (parsed is JsonObject && parsed.size == 1) parsed.str("error")?.let { throw Failure(it) }
        return parsed
    }
}

@Serializable
data class ShieldedLeavesPage(
    val leaves: List<String> = emptyList(),
    @SerialName("next_index") val nextIndex: Int = 0,
    @SerialName("fee_uegoc") val feeUegoc: Long = 0,
)

@Serializable
data class ShieldedLookup(
    @SerialName("leaf_indexes") val leafIndexes: List<Int?> = emptyList(),
    val spent: List<Boolean> = emptyList(),
)

suspend fun GatewayClient.shieldedLeaves(from: Int, limit: Int = 5_000): ShieldedLeavesPage =
    call("shielded.leaves", buildJsonObject { put("from", from); put("limit", limit) })

suspend fun GatewayClient.shieldedLookup(commitments: List<String>, nullifiers: List<String>): ShieldedLookup =
    call("shielded.lookup", buildJsonObject {
        put("commitments", buildJsonArray { commitments.forEach { add(it) } })
        put("nullifiers", buildJsonArray { nullifiers.forEach { add(it) } })
    })

suspend fun GatewayClient.submitJson(tx: JsonObject): SubmitResult =
    call("tx.submit", buildJsonObject { put("tx", tx) })
