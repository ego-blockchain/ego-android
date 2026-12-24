package com.egoblockchain.egokit

import java.security.SecureRandom

object Hex {
    private val digits = "0123456789abcdef".toCharArray()

    fun encode(bytes: ByteArray): String {
        val out = CharArray(bytes.size * 2)
        for ((i, b) in bytes.withIndex()) {
            val v = b.toInt() and 0xff
            out[i * 2] = digits[v ushr 4]
            out[i * 2 + 1] = digits[v and 0x0f]
        }
        return String(out)
    }

    fun decode(text: String): ByteArray? {
        val s = if (text.startsWith("0x") || text.startsWith("0X")) text.substring(2) else text
        if (s.length % 2 != 0) return null
        val out = ByteArray(s.length / 2)
        for (i in out.indices) {
            val hi = nibble(s[i * 2]) ?: return null
            val lo = nibble(s[i * 2 + 1]) ?: return null
            out[i] = ((hi shl 4) or lo).toByte()
        }
        return out
    }

    private fun nibble(c: Char): Int? = when (c) {
        in '0'..'9' -> c - '0'
        in 'a'..'f' -> c - 'a' + 10
        in 'A'..'F' -> c - 'A' + 10
        else -> null
    }
}

internal fun Long.leBytes(): ByteArray = ByteArray(8) { i -> (this ushr (8 * i)).toByte() }

internal fun Int.leBytes(): ByteArray = ByteArray(4) { i -> (this ushr (8 * i)).toByte() }

object SecureBytes {
    private val random = SecureRandom()

    fun random(count: Int): ByteArray = ByteArray(count).also { random.nextBytes(it) }
}
