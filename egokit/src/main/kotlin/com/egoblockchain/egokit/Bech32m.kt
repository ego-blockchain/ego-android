package com.egoblockchain.egokit

object Bech32m {
    private const val CHARSET = "qpzry9x8gf2tvdw0s3jn54khce6mua7l"
    private const val CONSTANT = 0x2BC830A3
    private val generator = intArrayOf(0x3B6A57B2, 0x26508E6D, 0x1EA119FA, 0x3D4233DD, 0x2A1462B3)

    data class Decoded(val hrp: String, val payload: ByteArray)

    fun encode(hrp: String, payload: ByteArray): String {
        val words = convert(payload.map { it.toInt() and 0xff }, 8, 5, true) ?: emptyList()
        val values = expand(hrp) + words + List(6) { 0 }
        val mod = polymod(values) xor CONSTANT
        val checksum = (0 until 6).map { (mod ushr (5 * (5 - it))) and 31 }
        val body = (words + checksum).map { CHARSET[it] }.joinToString("")
        return hrp + "1" + body
    }

    fun decode(text: String): Decoded? {
        val lower = text.lowercase()
        if (!(lower == text || text.uppercase() == text) || text.length > 90) return null
        val separator = lower.lastIndexOf('1')
        if (separator < 0) return null
        val hrp = lower.substring(0, separator)
        val rest = lower.substring(separator + 1)
        if (hrp.isEmpty() || rest.length < 6) return null
        val values = ArrayList<Int>(rest.length)
        for (c in rest) {
            val index = CHARSET.indexOf(c)
            if (index < 0) return null
            values.add(index)
        }
        if (polymod(expand(hrp) + values) != CONSTANT) return null
        val payload = convert(values.dropLast(6), 5, 8, false) ?: return null
        return Decoded(hrp, ByteArray(payload.size) { payload[it].toByte() })
    }

    private fun expand(hrp: String): List<Int> {
        val bytes = hrp.toByteArray(Charsets.UTF_8).map { it.toInt() and 0xff }
        return bytes.map { it ushr 5 } + listOf(0) + bytes.map { it and 31 }
    }

    private fun polymod(values: List<Int>): Int {
        var chk = 1
        for (v in values) {
            val top = chk ushr 25
            chk = ((chk and 0x1FFFFFF) shl 5) xor v
            for (i in 0 until 5) {
                if ((top ushr i) and 1 == 1) chk = chk xor generator[i]
            }
        }
        return chk
    }

    private fun convert(data: List<Int>, from: Int, to: Int, pad: Boolean): List<Int>? {
        var acc = 0
        var bits = 0
        val maxValue = (1 shl to) - 1
        val out = ArrayList<Int>()
        for (value in data) {
            if (value ushr from != 0) return null
            acc = (acc shl from) or value
            bits += from
            while (bits >= to) {
                bits -= to
                out.add((acc ushr bits) and maxValue)
            }
        }
        if (pad) {
            if (bits > 0) out.add((acc shl (to - bits)) and maxValue)
        } else if (bits >= from || ((acc shl (to - bits)) and maxValue) != 0) {
            return null
        }
        return out
    }
}
