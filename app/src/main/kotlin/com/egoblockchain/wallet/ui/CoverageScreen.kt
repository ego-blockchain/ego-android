package com.egoblockchain.wallet.ui

import android.Manifest
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowRight
import androidx.compose.material.icons.filled.Map
import androidx.compose.material3.Icon
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.egoblockchain.egokit.CoverageMap
import com.egoblockchain.wallet.AppModel

private fun shade(q: CoverageMap.Quality): Color = when (q) {
    CoverageMap.Quality.STRONG -> Brand.mint
    CoverageMap.Quality.GOOD -> Brand.lime
    CoverageMap.Quality.WEAK -> Brand.warning
    CoverageMap.Quality.POOR -> Brand.danger
    CoverageMap.Quality.UNKNOWN -> Color(0.30f, 0.60f, 1f)
}

@Composable
fun CoverageCard(model: AppModel, onOpen: () -> Unit) {
    val store = model.coverage
    Row(
        Modifier.fillMaxWidth().clip(RoundedCornerShape(18.dp)).background(Brand.card).clickable(onClick = onOpen).padding(16.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Box(Modifier.size(36.dp).clip(RoundedCornerShape(10.dp)).background(Brand.lime.copy(alpha = 0.15f)), contentAlignment = Alignment.Center) {
            Icon(Icons.Filled.Map, null, tint = Brand.lime)
        }
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(3.dp)) {
            Text("Coverage", color = Brand.text, fontWeight = FontWeight.Bold)
            Text(if (store.on) "Mapping the mobile signal while the app is open" else "Help map the mobile signal around you", color = Brand.muted, fontSize = 12.sp)
        }
        Icon(Icons.AutoMirrored.Filled.KeyboardArrowRight, null, tint = Brand.muted)
    }
}

@Composable
fun CoverageScreen(model: AppModel, onBack: () -> Unit) {
    val store = model.coverage
    val ask = rememberLauncherForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) { store.turn(true) }
    BackHandler(onBack = onBack)
    Column(
        Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(16.dp),
    ) {
        BackTitle("Coverage", onBack)
        EgoCard {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text("Map my mobile signal", color = Brand.text, fontWeight = FontWeight.SemiBold, modifier = Modifier.weight(1f))
                Switch(
                    store.on,
                    {
                        if (!it) store.turn(false)
                        else if (store.precise()) store.turn(true)
                        else ask.launch(arrayOf(Manifest.permission.ACCESS_FINE_LOCATION, Manifest.permission.ACCESS_COARSE_LOCATION))
                    },
                    colors = SwitchDefaults.colors(checkedTrackColor = Brand.lime, checkedThumbColor = Brand.ink),
                )
            }
            Text(
                "While Ego Wallet is open, it adds the 1 km square you are in, the network type and the signal strength to a public map. Each square is sent once a day. There is no reward for this yet.",
                color = Brand.muted, fontSize = 12.sp,
            )
        }
        if (store.on) {
            store.note?.let { NoteCard(it) }
            EgoCard {
                SectionLabel("Here")
                val r = store.reading
                CoverageLine("Network", r?.net?.uppercase() ?: "None")
                CoverageLine("Signal", r?.dbm?.let { "$it dBm" } ?: "Unknown")
                CoverageLine("Squares sent today", "${store.sentToday}")
            }
            store.here?.let { SignalMap(it, store.areas) }
        }
        EgoCard {
            SectionLabel("Your privacy")
            Text(
                "A report has no wallet address, no name and no exact position. Two reports from this phone can't be linked by what is in them. The computer that passes a report on sees your internet address, as with everything the app sends.",
                color = Brand.muted, fontSize = 12.sp,
            )
        }
    }
}

@Composable
private fun CoverageLine(label: String, value: String) {
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        Text(label, color = Brand.muted, fontSize = 14.sp, modifier = Modifier.weight(1f))
        Text(value, color = Brand.text, fontSize = 14.sp, fontWeight = FontWeight.Medium)
    }
}

@Composable
private fun SignalMap(center: CoverageMap.Cell, areas: List<CoverageMap.Area>) {
    val side = CoverageMap.REACH * 2 + 1
    EgoCard {
        SectionLabel("Around you, last 7 days")
        Canvas(Modifier.fillMaxWidth().aspectRatio(1f)) {
            val step = size.width / side
            val gap = step * 0.08f
            val box = Size(step - gap * 2, step - gap * 2)
            val round = CornerRadius(step * 0.2f)
            for (row in 0 until side) for (col in 0 until side) {
                drawRoundRect(Brand.raised, Offset(col * step + gap, row * step + gap), box, round)
            }
            for (a in areas) {
                if (a.cell.size != 2) continue
                val row = center.lat + CoverageMap.REACH - a.cell[0]
                val col = a.cell[1] - center.lon + CoverageMap.REACH
                if (row !in 0 until side || col !in 0 until side) continue
                drawRoundRect(shade(CoverageMap.quality(a.dbm)), Offset(col * step + gap, row * step + gap), box, round)
            }
            val middle = Offset(size.width / 2, size.width / 2)
            drawCircle(Brand.ink, step * 0.30f, middle)
            drawCircle(Color.White, step * 0.20f, middle)
        }
        Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            for ((q, name) in listOf(
                CoverageMap.Quality.STRONG to "Strong", CoverageMap.Quality.GOOD to "Good", CoverageMap.Quality.WEAK to "Weak",
                CoverageMap.Quality.POOR to "Poor", CoverageMap.Quality.UNKNOWN to "Type only",
            )) {
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                    Box(Modifier.size(8.dp).clip(CircleShape).background(shade(q)))
                    Text(name, color = Brand.muted, fontSize = 11.sp)
                }
            }
        }
        Text("You are the white dot, north is up. Each square is about 1 km.", color = Brand.muted, fontSize = 12.sp)
    }
}
