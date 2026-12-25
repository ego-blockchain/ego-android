package com.egoblockchain.egokit

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class CoverageMapTest {
    private val secret = ByteArray(32) { it.toByte() }
    private val home = CoverageMap.Cell(4266, 2116)

    @Test
    fun aPlaceBecomesAOneKilometreSquare() {
        assertEquals(home, CoverageMap.cellOf(42.6629, 21.1655))
        assertEquals(CoverageMap.Cell(-3387, -7001), CoverageMap.cellOf(-33.861, -70.005))
        assertEquals(CoverageMap.Cell(8999, 17999), CoverageMap.cellOf(90.0, 180.0))
        assertNull(CoverageMap.cellOf(91.0, 0.0))
        assertNull(CoverageMap.cellOf(Double.NaN, 0.0))
    }

    @Test
    fun tagsMatchTheIPhoneAndCannotLinkTwoPlacesOrDays() {
        val tag = CoverageMap.tag(secret, 20_000, home)
        assertEquals("72fa930e8259a6408a88ae75dd9728f8", tag)
        assertNotEquals(tag, CoverageMap.tag(secret, 20_001, home))
        assertNotEquals(tag, CoverageMap.tag(secret, 20_000, CoverageMap.Cell(4266, 2117)))
    }

    @Test
    fun aSquareIsReportedOnceADayUnlessTheNetworkGetsBetter() {
        assertTrue(CoverageMap.due(emptyMap(), 5, home, "4g"))
        val sent = CoverageMap.noted(emptyMap(), 5, home, "4g")
        assertFalse(CoverageMap.due(sent, 5, home, "4g"))
        assertFalse(CoverageMap.due(sent, 5, home, "3g"))
        assertTrue(CoverageMap.due(sent, 5, home, "5g"))
        assertTrue(CoverageMap.due(sent, 6, home, "4g"))
        assertFalse(CoverageMap.due(sent, 6, home, "wifi"))
        assertEquals(1, CoverageMap.noted(sent, 6, home, "4g").size)
    }

    @Test
    fun aReportCarriesNothingAboutTheWallet() {
        val r = CoverageMap.Report(home.list, 20_000, "4g", -95, "android", "00".repeat(16))
        val text = egoJson.encodeToString(CoverageMap.Report.serializer(), r)
        assertTrue(text.contains("\"cell\":[4266,2116]"))
        assertFalse(text.contains("address"))
        assertEquals(r, egoJson.decodeFromString(CoverageMap.Report.serializer(), text))
    }

    @Test
    fun areasDecodeAndSignalsAreSorted() {
        val text = """{"cells":[{"cell":[4266,2116],"lat":42.665,"lon":21.165,"net":"5g","dbm":-85,"phones":2,"android":true,"ios":false,"day":20000}],"today":20000}"""
        val a = egoJson.decodeFromString(CoverageMap.Areas.serializer(), text).cells.single()
        assertEquals(2, a.phones)
        assertEquals(CoverageMap.Quality.STRONG, CoverageMap.quality(a.dbm))
        assertEquals(CoverageMap.Quality.POOR, CoverageMap.quality(-120))
        assertEquals(CoverageMap.Quality.UNKNOWN, CoverageMap.quality(null))
        assertNull(CoverageMap.signal(Int.MAX_VALUE))
    }
}
