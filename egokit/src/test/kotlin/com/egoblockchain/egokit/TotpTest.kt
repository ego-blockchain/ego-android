package com.egoblockchain.egokit

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class TotpTest {
    private val secret = "12345678901234567890".toByteArray()

    @Test
    fun codesMatchTheRfc6238Vectors() {
        val vectors = listOf(59L to 287_082, 1_111_111_109L to 81_804, 1_111_111_111L to 50_471, 1_234_567_890L to 5_924, 2_000_000_000L to 279_037)
        for ((time, expected) in vectors) {
            assertEquals(expected, Totp.code(secret, time / Totp.PERIOD), "time $time")
        }
    }

    @Test
    fun aCodeCountsForOneStepEitherSideOnly() {
        val now = 1_234_567_890L
        val code = { t: Long -> Totp.format(Totp.code(secret, t / Totp.PERIOD)) }
        assertEquals(now / Totp.PERIOD, Totp.matchingStep(secret, code(now), now))
        assertNotNull(Totp.matchingStep(secret, code(now - Totp.PERIOD), now))
        assertNotNull(Totp.matchingStep(secret, code(now + Totp.PERIOD), now))
        assertNull(Totp.matchingStep(secret, code(now - 3 * Totp.PERIOD), now))
        assertNull(Totp.matchingStep(secret, "12345", now))
        assertNull(Totp.matchingStep(secret, "12a456", now))
    }

    @Test
    fun base32MatchesTheRfc4648Vectors() {
        assertEquals("", Totp.base32(ByteArray(0)))
        assertEquals("MY", Totp.base32("f".toByteArray()))
        assertEquals("MZXQ", Totp.base32("fo".toByteArray()))
        assertEquals("MZXW6YTBOI", Totp.base32("foobar".toByteArray()))
        assertEquals("GEZDGNBVGY3TQOJQGEZDGNBVGY3TQOJQ", Totp.base32(secret))
    }

    @Test
    fun theSetupLinkIsWhatAuthenticatorAppsRead() {
        val uri = Totp.setupUri(secret, "egot1ypxxgvy0y5g8gynm3y2tkegzggs64rcts5dq7sl8")
        assertTrue(uri.startsWith("otpauth://totp/Ego%20Wallet:egot1ypxxg...7sl8?secret=GEZDGNBVGY3TQOJQGEZDGNBVGY3TQOJQ"), uri)
        assertTrue(uri.contains("digits=6") && uri.contains("period=30") && uri.contains("issuer=Ego%20Wallet"))
        assertEquals(Totp.SECRET_BYTES, Totp.newSecret().size)
        assertFalse(Totp.newSecret().contentEquals(Totp.newSecret()))
    }
}
