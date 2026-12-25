package com.egoblockchain.egokit

import kotlinx.serialization.Serializable
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import javax.crypto.Mac
import javax.crypto.spec.SecretKeySpec
import kotlin.math.floor

object CoverageMap {
    const val DOMAIN = "ego/coverage/v1"
    const val REACH = 8

    data class Cell(val lat: Int, val lon: Int) {
        val list: List<Int> get() = listOf(lat, lon)
    }

    @Serializable
    data class Report(
        val cell: List<Int>,
        val day: Long,
        val net: String,
        val dbm: Int? = null,
        val os: String,
        val tag: String,
    )

    @Serializable
    data class Area(
        val cell: List<Int>,
        val net: String,
        val dbm: Int? = null,
        val phones: Int = 0,
        val day: Long = 0,
    )

    @Serializable
    data class Areas(val cells: List<Area> = emptyList())

    @Serializable
    data class Receipt(val new: Int = 0, val refused: Int = 0)

    enum class Quality { STRONG, GOOD, WEAK, POOR, UNKNOWN }

    fun cellOf(lat: Double, lon: Double): Cell? {
        if (!lat.isFinite() || !lon.isFinite() || lat < -90 || lat > 90 || lon < -180 || lon > 180) return null
        return Cell(floor(lat * 100).toInt().coerceIn(-9_000, 8_999), floor(lon * 100).toInt().coerceIn(-18_000, 17_999))
    }

    fun dayOf(now: Long): Long = Math.floorDiv(now, 86_400L)

    fun tag(secret: ByteArray, day: Long, cell: Cell): String {
        val mac = Mac.getInstance("HmacSHA256")
        mac.init(SecretKeySpec(secret, "HmacSHA256"))
        return Hex.encode(mac.doFinal("$DOMAIN\n$day\n${cell.lat}\n${cell.lon}".toByteArray()).copyOf(16))
    }

    fun rank(net: String): Int = when (net) {
        "5g" -> 4
        "4g" -> 3
        "3g" -> 2
        "2g" -> 1
        else -> 0
    }

    fun signal(dbm: Int?): Int? = dbm?.takeIf { it in -160..-30 }

    fun quality(dbm: Int?): Quality = when {
        dbm == null -> Quality.UNKNOWN
        dbm >= -90 -> Quality.STRONG
        dbm >= -105 -> Quality.GOOD
        dbm >= -115 -> Quality.WEAK
        else -> Quality.POOR
    }

    fun mark(day: Long, cell: Cell) = "$day/${cell.lat}/${cell.lon}"

    fun due(sent: Map<String, Int>, day: Long, cell: Cell, net: String): Boolean = rank(net) > (sent[mark(day, cell)] ?: 0)

    fun noted(sent: Map<String, Int>, day: Long, cell: Cell, net: String): Map<String, Int> =
        sent.filterKeys { it.startsWith("$day/") } + (mark(day, cell) to rank(net))
}

suspend fun GatewayClient.reportCoverage(r: CoverageMap.Report): CoverageMap.Receipt =
    call("coverage.report", buildJsonObject {
        put("reports", kotlinx.serialization.json.JsonArray(listOf(egoJson.encodeToJsonElement(CoverageMap.Report.serializer(), r))))
    })

suspend fun GatewayClient.coverageAround(center: CoverageMap.Cell, reach: Int = CoverageMap.REACH): List<CoverageMap.Area> =
    call<CoverageMap.Areas>("coverage.cells", buildJsonObject {
        put("south", center.lat - reach)
        put("north", center.lat + reach)
        put("west", center.lon - reach)
        put("east", center.lon + reach)
    }).cells
