package com.egoblockchain.egokit

import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import java.io.ByteArrayOutputStream

class TransactionError(message: String) : Exception(message) {
    companion object {
        val memoTooLong = TransactionError("The note is too long.")
        val badRecipient = TransactionError("That isn't an Ego address on this network.")
        val zeroAmount = TransactionError("Enter an amount above zero.")
    }
}

@Serializable
data class SignedTransaction(
    val hash: String,
    val from: String,
    val to: String,
    val amount: Long,
    val memo: String?,
    val timestamp: Long,
    val signature: String,
    val status: String,
    val nonce: Long,
    @SerialName("public_key_ed25519") val publicKeyEd25519: String,
    @SerialName("fee_uegoc") val feeUegoc: Long,
    @SerialName("tx_type") val txType: String,
    @SerialName("tx_version") val txVersion: Int,
    @SerialName("chain_id") val chainId: Int,
    @SerialName("call_args") val callArgs: String = "",
    @SerialName("dilithium_pubkey") val dilithiumPubkey: String = "",
    @SerialName("dilithium_signature") val dilithiumSignature: String = "",
    @SerialName("contract_addr") val contractAddr: String = "",
    val entrypoint: String = "",
)

object Transactions {
    const val MAX_MEMO_BYTES = 256

    private class Writer {
        val out = ByteArrayOutputStream()
        fun text(s: String) = apply { out.write(s.toByteArray(Charsets.UTF_8)) }
        fun bytes(b: ByteArray) = apply { out.write(b) }
        fun byte(b: Int) = apply { out.write(b) }
        fun colon() = byte(':'.code)
    }

    fun signingBytesV2(from: String, to: String, amount: Long, nonce: Long, timestamp: Long, chainId: Int, memo: String): ByteArray {
        val memoBytes = memo.toByteArray(Charsets.UTF_8).let { if (it.size > MAX_MEMO_BYTES) it.copyOf(MAX_MEMO_BYTES) else it }
        return Writer().text("ego/tx/v2:").byte(chainId).colon()
            .text(from).colon().text(to).colon()
            .bytes(amount.leBytes()).colon()
            .bytes(nonce.leBytes()).colon()
            .bytes(timestamp.leBytes()).colon()
            .bytes(memoBytes.size.leBytes()).bytes(memoBytes)
            .out.toByteArray()
    }

    fun signingBytesV3(
        from: String, to: String, amount: Long, nonce: Long, timestamp: Long, chainId: Int,
        fee: Long, priorityFee: Long, txType: String, memo: String,
    ): ByteArray {
        val memoBytes = memo.toByteArray(Charsets.UTF_8)
        val typeBytes = txType.toByteArray(Charsets.UTF_8)
        return Writer().text("ego/tx/v3:").byte(chainId).colon()
            .text(from).colon().text(to).colon()
            .bytes(amount.leBytes()).colon()
            .bytes(nonce.leBytes()).colon()
            .bytes(timestamp.leBytes()).colon()
            .bytes(fee.leBytes()).colon()
            .bytes(priorityFee.leBytes()).colon()
            .bytes(typeBytes.size.leBytes()).bytes(typeBytes).colon()
            .bytes(memoBytes.size.leBytes()).bytes(memoBytes)
            .out.toByteArray()
    }

    fun transfer(
        key: EgoKey, to: String, amount: Long, nonce: Long, fee: Long, memo: String = "",
        timestamp: Long = System.currentTimeMillis() / 1000, version: Int = 2,
    ): SignedTransaction {
        if (memo.toByteArray(Charsets.UTF_8).size > MAX_MEMO_BYTES) throw TransactionError.memoTooLong
        if (!EgoAddress.isValid(to)) throw TransactionError.badRecipient
        if (amount <= 0) throw TransactionError.zeroAmount
        return sign(key, to, amount, nonce, fee, memo, "transfer", timestamp, version)
    }

    fun sign(
        key: EgoKey, to: String, amount: Long, nonce: Long, fee: Long, memo: String, txType: String,
        timestamp: Long, version: Int = 2,
    ): SignedTransaction {
        if (memo.toByteArray(Charsets.UTF_8).size > MAX_MEMO_BYTES) throw TransactionError.memoTooLong
        val from = key.address
        if (from.isEmpty()) throw CoreUnavailable()
        val v = if (EgoNetwork.current == EgoChain.MAINNET) 3 else version
        val chainId = EgoNetwork.chainId
        val bytes = if (v >= 3) {
            signingBytesV3(from, to, amount, nonce, timestamp, chainId, fee, 0, txType, memo)
        } else {
            signingBytesV2(from, to, amount, nonce, timestamp, chainId, memo)
        }
        val signature = key.sign(bytes)
        val dilithium = Dilithium.sign(key.seed, bytes)
        return SignedTransaction(
            hash = "0x" + Hex.encode(Blake2s.hash(bytes)),
            from = from,
            to = to,
            amount = amount,
            memo = memo.ifEmpty { null },
            timestamp = timestamp,
            signature = Hex.encode(signature),
            status = "Pending",
            nonce = nonce,
            publicKeyEd25519 = Hex.encode(key.publicKey),
            feeUegoc = fee,
            txType = txType,
            txVersion = if (v >= 3) 3 else 2,
            chainId = chainId,
            dilithiumPubkey = Hex.encode(dilithium.publicKey),
            dilithiumSignature = Hex.encode(dilithium.signature),
        )
    }
}

object Amount {
    const val UNITS_PER_EGOC: Long = 1_000_000

    fun parse(text: String): Long? {
        val trimmed = text.trim().replace(',', '.')
        if (trimmed.isEmpty()) return null
        val parts = trimmed.split('.')
        if (parts.size > 2) return null
        val whole = parts[0].ifEmpty { "0" }
        val fraction = if (parts.size == 2) parts[1] else ""
        if (!whole.all { it in '0'..'9' } || !fraction.all { it in '0'..'9' } || fraction.length > 6) return null
        val w = whole.toLongOrNull() ?: return null
        val f = fraction.padEnd(6, '0').toLongOrNull() ?: 0
        val scaled = runCatching { Math.multiplyExact(w, UNITS_PER_EGOC) }.getOrNull() ?: return null
        return runCatching { Math.addExact(scaled, f) }.getOrNull()
    }

    fun format(units: Long, maxDecimals: Int = 6): String {
        val whole = units / UNITS_PER_EGOC
        var fraction = (units % UNITS_PER_EGOC).toString().padStart(6, '0').take(maxDecimals)
        fraction = fraction.trimEnd('0')
        val grouped = group(whole)
        return if (fraction.isEmpty()) grouped else "$grouped.$fraction"
    }

    private fun group(value: Long): String {
        val digits = value.toString()
        val out = StringBuilder()
        for ((i, d) in digits.withIndex()) {
            if (i > 0 && (digits.length - i) % 3 == 0) out.append(',')
            out.append(d)
        }
        return out.toString()
    }
}
