package com.egoblockchain.wallet

import android.Manifest
import android.annotation.SuppressLint
import android.app.Application
import android.content.Context
import android.content.pm.PackageManager
import android.location.Location
import android.location.LocationManager
import android.os.Build
import android.telephony.CellSignalStrengthGsm
import android.telephony.CellSignalStrengthLte
import android.telephony.CellSignalStrengthNr
import android.telephony.CellSignalStrengthTdscdma
import android.telephony.CellSignalStrengthWcdma
import android.telephony.TelephonyManager
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.core.content.ContextCompat
import androidx.core.location.LocationManagerCompat
import androidx.core.os.CancellationSignal
import com.egoblockchain.egokit.CoverageMap
import com.egoblockchain.egokit.Hex
import com.egoblockchain.egokit.SecureBytes
import com.egoblockchain.egokit.coverageAround
import com.egoblockchain.egokit.egoJson
import com.egoblockchain.egokit.reportCoverage
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.delay
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.serialization.builtins.MapSerializer
import kotlinx.serialization.builtins.serializer
import kotlin.coroutines.resume

class CoverageStore(private val model: AppModel) {
    data class Reading(val net: String, val dbm: Int?)

    private val app: Application get() = model.getApplication()
    private val prefs = model.getApplication<Application>().getSharedPreferences("ego.coverage", Context.MODE_PRIVATE)
    private val counts = MapSerializer(String.serializer(), Int.serializer())

    var on by mutableStateOf(prefs.getBoolean("on", false))
        private set
    var reading by mutableStateOf<Reading?>(null)
        private set
    var here by mutableStateOf<CoverageMap.Cell?>(null)
        private set
    var areas by mutableStateOf<List<CoverageMap.Area>>(emptyList())
        private set
    var note by mutableStateOf<String?>(null)
        private set
    var sentToday by mutableStateOf(0)
        private set
    private var busy = false

    fun precise(): Boolean =
        ContextCompat.checkSelfPermission(app, Manifest.permission.ACCESS_FINE_LOCATION) == PackageManager.PERMISSION_GRANTED

    fun turn(value: Boolean) {
        on = value
        if (value) {
            prefs.edit().putBoolean("on", true).apply()
            model.launch { tick() }
        } else {
            prefs.edit().clear().apply()
            reading = null
            here = null
            areas = emptyList()
            note = null
            sentToday = 0
        }
    }

    fun start() {
        model.launch {
            while (true) {
                if (on && AppModel.inFront && model.state.value.phase == AppModel.Phase.READY) tick()
                delay(60_000)
            }
        }
    }

    private fun sent(): Map<String, Int> =
        prefs.getString("sent", null)?.let { runCatching { egoJson.decodeFromString(counts, it) }.getOrNull() } ?: emptyMap()

    private fun secret(): ByteArray {
        prefs.getString("secret", null)?.let { runCatching { Hex.decode(it) }.getOrNull() }?.takeIf { it.size == 32 }?.let { return it }
        val made = SecureBytes.random(32)
        prefs.edit().putString("secret", Hex.encode(made)).apply()
        return made
    }

    suspend fun tick() {
        if (!on || busy) return
        busy = true
        try {
            note = check()
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            note = model.message(e)
        } finally {
            busy = false
        }
    }

    private suspend fun check(): String? {
        if (!precise()) return "Allow precise location for Ego Wallet, so the report lands in the right square."
        val place = locate() ?: return "Your location isn't available right now. Check that location is turned on."
        if (!on) return null
        if (faked(place)) return "This location comes from a mock location app, so it isn't reported."
        if (place.accuracy > 300f) return "Your location is too rough here. It is tried again in a minute."
        val cell = CoverageMap.cellOf(place.latitude, place.longitude) ?: return null
        here = cell
        val read = mobileSignal()
        reading = read
        val day = CoverageMap.dayOf(System.currentTimeMillis() / 1000)
        var problem: String? = null
        if (read == null) {
            problem = if (Build.VERSION.SDK_INT < 29) "Reading the mobile signal needs Android 10 or newer." else "No mobile signal here, so there is nothing to report."
        } else if (CoverageMap.due(sent(), day, cell, read.net)) {
            val report = CoverageMap.Report(cell.list, day, read.net, read.dbm, "android", CoverageMap.tag(secret(), day, cell))
            val took = firstAnswer { it.reportCoverage(report) }
            if (!on) return null
            if (took == null) problem = NO_TAKER
            else if (took.refused > 0) problem = "The report was refused. Check that this phone's date is right."
            else prefs.edit().putString("sent", egoJson.encodeToString(counts, CoverageMap.noted(sent(), day, cell, read.net))).apply()
        }
        sentToday = sent().keys.count { it.startsWith("$day/") }
        val around = firstAnswer { it.coverageAround(cell) }
        if (on && around != null) areas = around
        return problem
    }

    private suspend fun <T> firstAnswer(ask: suspend (com.egoblockchain.egokit.GatewayClient) -> T): T? {
        for (client in model.gatewayCandidates().take(AppModel.NOT_HERE_TRIES)) {
            try {
                return ask(client)
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
            }
        }
        return null
    }

    private fun faked(l: Location): Boolean =
        if (Build.VERSION.SDK_INT >= 31) l.isMock else @Suppress("DEPRECATION") l.isFromMockProvider

    @SuppressLint("MissingPermission")
    private suspend fun locate(): Location? {
        val manager = app.getSystemService(LocationManager::class.java) ?: return null
        val wanted = buildList {
            if (Build.VERSION.SDK_INT >= 31) add(LocationManager.FUSED_PROVIDER)
            add(LocationManager.GPS_PROVIDER)
            add(LocationManager.NETWORK_PROVIDER)
        }
        for (provider in wanted) {
            if (!runCatching { manager.isProviderEnabled(provider) }.getOrDefault(false)) continue
            val found = withTimeoutOrNull(20_000) {
                suspendCancellableCoroutine<Location?> { c ->
                    val stop = CancellationSignal()
                    c.invokeOnCancellation { stop.cancel() }
                    runCatching {
                        LocationManagerCompat.getCurrentLocation(manager, provider, stop, ContextCompat.getMainExecutor(app)) { l ->
                            if (c.isActive) c.resume(l)
                        }
                    }.onFailure { if (c.isActive) c.resume(null) }
                }
            }
            if (found != null) return found
        }
        return null
    }

    private fun mobileSignal(): Reading? {
        if (Build.VERSION.SDK_INT < 29) return null
        val phone = app.getSystemService(TelephonyManager::class.java) ?: return null
        val all = runCatching { phone.signalStrength?.cellSignalStrengths }.getOrNull() ?: return null
        return all.mapNotNull { s ->
            val net = when (s) {
                is CellSignalStrengthNr -> "5g"
                is CellSignalStrengthLte -> "4g"
                is CellSignalStrengthWcdma, is CellSignalStrengthTdscdma -> "3g"
                is CellSignalStrengthGsm -> "2g"
                else -> return@mapNotNull null
            }
            CoverageMap.signal(s.dbm)?.let { Reading(net, it) }
        }.maxByOrNull { CoverageMap.rank(it.net) }
    }

    companion object {
        const val NO_TAKER = "No Ego Desktop in reach takes coverage reports yet. They need the next version of Ego Desktop."
    }
}
