package com.egoblockchain.egokit

import javax.crypto.Mac
import javax.crypto.spec.SecretKeySpec

object Totp {
    const val PERIOD: Long = 30
    const val DIGITS = 6
    const val SECRET_BYTES = 20

    fun code(secret: ByteArray, step: Long): Int {
        val mac = Mac.getInstance("HmacSHA1")
        mac.init(SecretKeySpec(secret, "HmacSHA1"))
        val counter = ByteArray(8) { i -> (step ushr (56 - 8 * i)).toByte() }
        val h = mac.doFinal(counter)
        val offset = h[h.size - 1].toInt() and 0x0f
        val bin = ((h[offset].toInt() and 0x7f) shl 24) or
            ((h[offset + 1].toInt() and 0xff) shl 16) or
            ((h[offset + 2].toInt() and 0xff) shl 8) or
            (h[offset + 3].toInt() and 0xff)
        return bin % 1_000_000
    }

    fun format(code: Int): String = code.toString().padStart(DIGITS, '0')

    fun matchingStep(secret: ByteArray, entered: String, now: Long): Long? {
        val cleaned = entered.filterNot { it.isWhitespace() }
        if (cleaned.length != DIGITS || !cleaned.all { it in '0'..'9' }) return null
        val want = cleaned.toInt()
        val t = Math.floorDiv(now, PERIOD)
        return listOf(t, t - 1, t + 1).firstOrNull { code(secret, it) == want }
    }

    fun base32(data: ByteArray): String {
        val alphabet = "ABCDEFGHIJKLMNOPQRSTUVWXYZ234567"
        val out = StringBuilder()
        var buffer = 0
        var bits = 0
        for (b in data) {
            buffer = (buffer shl 8) or (b.toInt() and 0xff)
            bits += 8
            while (bits >= 5) {
                out.append(alphabet[(buffer ushr (bits - 5)) and 31])
                bits -= 5
            }
            buffer = buffer and ((1 shl bits) - 1)
        }
        if (bits > 0) out.append(alphabet[(buffer shl (5 - bits)) and 31])
        return out.toString()
    }

    fun newSecret(): ByteArray = SecureBytes.random(SECRET_BYTES)

    fun setupUri(secret: ByteArray, address: String, issuer: String = "Ego Wallet"): String {
        val label = if (address.length > 16) "${address.take(10)}...${address.takeLast(4)}" else address
        val i = escape(issuer)
        return "otpauth://totp/$i:$label?secret=${base32(secret)}&issuer=$i&algorithm=SHA1&digits=$DIGITS&period=$PERIOD"
    }

    private fun escape(text: String): String {
        val out = StringBuilder()
        for (b in text.toByteArray(Charsets.UTF_8)) {
            val c = b.toInt() and 0xff
            if (c in 'a'.code..'z'.code || c in 'A'.code..'Z'.code || c in '0'.code..'9'.code) {
                out.append(c.toChar())
            } else {
                out.append('%').append("%02X".format(c))
            }
        }
        return out.toString()
    }
}
