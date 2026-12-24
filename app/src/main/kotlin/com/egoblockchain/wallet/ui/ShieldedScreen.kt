@file:OptIn(androidx.compose.foundation.layout.ExperimentalLayoutApi::class)

package com.egoblockchain.wallet.ui

import android.content.Intent
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowRight
import androidx.compose.material.icons.filled.Shield
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.egoblockchain.egokit.Amount
import com.egoblockchain.egokit.EgoNetwork
import com.egoblockchain.egokit.Shielded
import com.egoblockchain.wallet.AppModel
import com.egoblockchain.wallet.Authenticator
import kotlinx.coroutines.launch

@Composable
fun ShieldedCard(model: AppModel, onOpen: () -> Unit) {
    val store = model.shielded
    LaunchedEffect(Unit) { if (store.notes.isEmpty() && !store.scanning) store.refresh() }
    Row(
        Modifier.fillMaxWidth().clip(RoundedCornerShape(18.dp)).background(Brand.card).clickable(onClick = onOpen).padding(16.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Box(Modifier.size(36.dp).clip(CircleShape).background(Brand.lime.copy(alpha = 0.15f)), contentAlignment = Alignment.Center) {
            Icon(Icons.Filled.Shield, null, tint = Brand.lime)
        }
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(3.dp)) {
            Text("Shielded", color = Brand.text, fontWeight = FontWeight.Bold)
            Text(if (store.scanning && store.notes.isEmpty()) "Looking for your notes…" else "${Amount.format(store.balance)} EGOC, private", color = Brand.muted, fontSize = 12.sp)
        }
        Icon(Icons.AutoMirrored.Filled.KeyboardArrowRight, null, tint = Brand.muted)
    }
}

private fun madeOn(domain: String) = when (domain) {
    Shielded.PHONE_DOMAIN -> "a phone"
    "ext" -> "the browser extension"
    else -> "Ego Desktop"
}

@Composable
fun ShieldedScreen(model: AppModel, state: AppModel.State, onBack: () -> Unit) {
    val store = model.shielded
    var page by remember { mutableStateOf<String?>(null) }
    LaunchedEffect(Unit) { store.refresh() }
    val unspent = store.notes.filter { !it.spent }.sortedByDescending { it.value }
    when (page) {
        "shield" -> { ShieldPage(model) { page = null }; return }
        "unshield" -> { UnshieldPage(model, state, unspent) { page = null }; return }
    }
    BackHandler(onBack = onBack)
    val scope = rememberCoroutineScope()
    Column(
        Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(16.dp),
    ) {
        BackTitle("Shielded", onBack)
        EgoCard {
            Text("${Amount.format(store.balance)} EGOC", color = Brand.text, fontSize = 30.sp, fontWeight = FontWeight.Black)
            Text("Shielded EGOC sits in the pool as fixed-size notes. Taking it out to an address doesn't show which notes were yours.", color = Brand.muted, fontSize = 12.sp)
            Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                PrimaryButton("Shield", Modifier.weight(1f)) { page = "shield" }
                SecondaryButton("Unshield", Modifier.weight(1f), enabled = unspent.isNotEmpty()) { page = "unshield" }
            }
        }
        store.problem?.let { ProblemBanner(it) }
        EgoCard {
            Row(verticalAlignment = Alignment.CenterVertically) {
                SectionLabel("Your notes")
                Spacer(Modifier.weight(1f))
                if (store.scanning) {
                    CircularProgressIndicator(color = Brand.lime, modifier = Modifier.size(16.dp), strokeWidth = 2.dp)
                } else {
                    TextButton(onClick = { scope.launch { store.refresh() } }) { Text("Refresh", color = Brand.lime, fontSize = 12.sp) }
                }
            }
            if (store.notes.isEmpty()) {
                Text(if (store.scanning) "Looking in the pool…" else "No shielded notes yet.", color = Brand.muted, fontSize = 13.sp)
            }
            store.notes.sortedWith(compareBy<Shielded.Note> { it.spent }.thenByDescending { it.value }).forEach { note ->
                Row(Modifier.fillMaxWidth().padding(vertical = 4.dp), verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                        Text("${Amount.format(note.value)} EGOC", color = Brand.text, fontWeight = FontWeight.SemiBold)
                        Text("Made on ${madeOn(note.domain)}", color = Brand.muted, fontSize = 12.sp)
                    }
                    Text(if (note.spent) "Spent" else "Ready", color = if (note.spent) Brand.muted else Brand.mint, fontSize = 12.sp, fontWeight = FontWeight.SemiBold)
                }
            }
        }
        Spacer(Modifier.height(8.dp))
    }
}

@Composable
private fun ShieldPage(model: AppModel, onBack: () -> Unit) {
    val scope = rememberCoroutineScope()
    var amountText by remember { mutableStateOf("") }
    var fee by remember { mutableStateOf<Long?>(null) }
    var reviewing by remember { mutableStateOf(false) }
    var busy by remember { mutableStateOf(false) }
    var problem by remember { mutableStateOf<String?>(null) }
    var hashes by remember { mutableStateOf<List<String>?>(null) }
    LaunchedEffect(Unit) { fee = model.networkFee() }
    val amount = Amount.parse(amountText) ?: 0L
    val (notes, remainder) = Shielded.denominate(amount)
    val total = notes.sum()
    val groups = notes.groupBy { it }.toSortedMap(compareByDescending { it })

    BackHandler(enabled = !busy, onBack = onBack)
    Column(
        Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(16.dp),
    ) {
        BackTitle(if (hashes != null) "Shielding" else "Shield EGOC", onBack)
        val sent = hashes
        if (sent != null) {
            EgoCard {
                Text("${sent.size} deposit${if (sent.size == 1) "" else "s"} sent", color = Brand.mint, fontSize = 20.sp, fontWeight = FontWeight.Bold)
                Text("Your notes show once the network confirms them.", color = Brand.muted, fontSize = 13.sp)
            }
            PrimaryButton("Done", onClick = onBack)
            return@Column
        }
        Text("Move EGOC into the private pool", color = Brand.muted, fontSize = 13.sp)
        if (!reviewing) {
            EgoCard {
                EgoField(amountText, { amountText = it.replace(',', '.') }, "EGOC to shield", number = true)
                Text("Notes come in 1, 10, 100, 1,000 and 10,000 EGOC", color = Brand.muted, fontSize = 12.sp)
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    listOf("1", "10", "100").forEach { v ->
                        Text(
                            v, color = Brand.text, fontWeight = FontWeight.Bold,
                            modifier = Modifier.clip(RoundedCornerShape(50)).background(Color.White.copy(alpha = 0.06f)).clickable { amountText = v }.padding(horizontal = 14.dp, vertical = 8.dp),
                        )
                    }
                }
            }
        }
        if (notes.isNotEmpty()) {
            EgoCard {
                groups.forEach { (value, list) -> ShieldLine("${list.size} × note", "${Amount.format(value)} EGOC") }
                if (reviewing) {
                    ShieldLine("Network fees", fee?.let { "${Amount.format(it * notes.size)} EGOC" } ?: "—")
                    if (remainder > 0) ShieldLine("Stays unshielded", "${Amount.format(remainder)} EGOC")
                    HorizontalDivider(color = Brand.line)
                    ShieldLine("Shielded", "${Amount.format(total)} EGOC", strong = true)
                }
            }
        }
        NoteCard("Each note is its own deposit and pays the network fee.")
        problem?.let { ProblemBanner(it) }
        when {
            busy -> Box(Modifier.fillMaxWidth(), contentAlignment = Alignment.Center) { CircularProgressIndicator(color = Brand.lime) }
            reviewing -> {
                PrimaryButton("Shield ${Amount.format(total)} EGOC") {
                    busy = true
                    problem = null
                    scope.launch {
                        try {
                            hashes = model.shielded.shield(total)
                        } catch (e: Exception) {
                            problem = model.message(e)
                        }
                        busy = false
                    }
                }
                SecondaryButton("Change something") { reviewing = false }
            }
            else -> PrimaryButton("Review", enabled = notes.isNotEmpty()) { reviewing = true }
        }
    }
}

@Composable
private fun ShieldLine(label: String, value: String, strong: Boolean = false) {
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        Text(label, color = Brand.muted, fontSize = 13.sp, modifier = Modifier.weight(1f))
        Text(value, color = if (strong) Brand.lime else Brand.text, fontWeight = if (strong) FontWeight.ExtraBold else FontWeight.SemiBold, fontSize = if (strong) 18.sp else 14.sp)
    }
}

@Composable
private fun UnshieldPage(model: AppModel, state: AppModel.State, notes: List<Shielded.Note>, onBack: () -> Unit) {
    val scope = rememberCoroutineScope()
    val context = LocalContext.current
    var chosen by remember { mutableStateOf<Set<String>>(emptySet()) }
    var toOther by remember { mutableStateOf(false) }
    var recipient by remember { mutableStateOf("") }
    var busy by remember { mutableStateOf(false) }
    var problem by remember { mutableStateOf<String?>(null) }
    var result by remember { mutableStateOf<Pair<String, Long>?>(null) }
    val selected = notes.filter { chosen.contains(it.id) }
    val total = selected.sumOf { it.value }
    val to = if (toOther) recipient.trim() else state.address

    BackHandler(enabled = !busy, onBack = onBack)
    Column(
        Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(16.dp),
    ) {
        BackTitle(if (result != null) "Withdrawn" else "Unshield", onBack)
        val r = result
        if (r != null) {
            EgoCard {
                Text("${Amount.format(r.second)} EGOC", color = Brand.mint, fontSize = 24.sp, fontWeight = FontWeight.Black)
                Text("Pays out once the network confirms the proof.", color = Brand.muted, fontSize = 13.sp)
                Text(r.first, color = Brand.text, fontFamily = Mono, fontSize = 11.sp)
                TextButton(onClick = {
                    model.stepOut()
                    context.startActivity(Intent(Intent.ACTION_VIEW, explorerTx(r.first)))
                }) { Text("View on EgoScan", color = Brand.lime) }
            }
            PrimaryButton("Done", onClick = onBack)
            return@Column
        }
        Text("Prove your notes privately on this phone", color = Brand.muted, fontSize = 13.sp)
        EgoCard {
            SectionLabel("Notes to spend")
            FlowRow(horizontalArrangement = Arrangement.spacedBy(10.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                notes.forEach { note ->
                    val on = chosen.contains(note.id)
                    Column(
                        Modifier
                            .width(96.dp)
                            .clip(RoundedCornerShape(14.dp))
                            .background(if (on) Brand.lime.copy(alpha = 0.15f) else Brand.raised)
                            .border(1.dp, if (on) Brand.lime else Brand.line, RoundedCornerShape(14.dp))
                            .clickable(enabled = !busy) {
                                chosen = if (on) chosen - note.id else if (chosen.size < Shielded.MAX_SPENDS) chosen + note.id else chosen
                            }
                            .padding(vertical = 10.dp),
                        horizontalAlignment = Alignment.CenterHorizontally,
                    ) {
                        Text(Amount.format(note.value), color = if (on) Brand.lime else Brand.text, fontWeight = FontWeight.Black)
                        Text("EGOC", color = Brand.muted, fontSize = 10.sp)
                    }
                }
            }
        }
        EgoCard {
            SectionLabel("Send to")
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text("Another address", color = Brand.text, modifier = Modifier.weight(1f))
                Switch(toOther, { toOther = it }, enabled = !busy, colors = SwitchDefaults.colors(checkedTrackColor = Brand.lime, checkedThumbColor = Brand.ink))
            }
            if (toOther) {
                EgoField(recipient, { recipient = it }, "${EgoNetwork.current.prefix}…", mono = true)
                if (recipient.isNotEmpty() && !model.isAddress(to)) Text("That isn't an Ego address.", color = Brand.danger, fontSize = 12.sp)
            } else {
                Text(shortAddress(state.address), color = Brand.muted, fontFamily = Mono, fontSize = 12.sp)
            }
        }
        if (busy) NoteCard("Making a zero-knowledge proof for each note. This can take a little while.")
        else NoteCard("Up to ${Shielded.MAX_SPENDS} notes at once. The network fee comes out of the notes.")
        problem?.let { ProblemBanner(it) }
        if (busy) {
            Box(Modifier.fillMaxWidth(), contentAlignment = Alignment.Center) { CircularProgressIndicator(color = Brand.lime) }
        } else {
            PrimaryButton("Unshield ${Amount.format(total)} EGOC", enabled = selected.isNotEmpty() && model.isAddress(to)) {
                busy = true
                problem = null
                scope.launch {
                    if (to != state.address && !model.codeGate.require(Authenticator.Action.SEND)) {
                        busy = false
                        return@launch
                    }
                    try {
                        result = model.shielded.unshield(selected, to)
                        model.launch {
                            model.shielded.refresh()
                            model.refresh()
                        }
                    } catch (e: Exception) {
                        problem = model.message(e)
                    }
                    busy = false
                }
            }
        }
    }
}
