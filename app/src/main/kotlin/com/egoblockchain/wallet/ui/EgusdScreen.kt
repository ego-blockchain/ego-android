@file:OptIn(androidx.compose.material3.ExperimentalMaterial3Api::class)

package com.egoblockchain.wallet.ui

import android.content.Intent
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Schedule
import androidx.compose.material.icons.filled.Warning
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.egoblockchain.egokit.Amount
import com.egoblockchain.egokit.EGUSD
import com.egoblockchain.egokit.EgoNetwork
import com.egoblockchain.egokit.QueuedPayment
import com.egoblockchain.wallet.AppModel
import kotlinx.coroutines.launch

@Composable
fun EgusdCard(model: AppModel, state: AppModel.State) {
    var converting by remember { mutableStateOf(false) }
    var paying by remember { mutableStateOf(false) }
    EgoCard {
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            SectionLabel("EGUSD")
            Box(Modifier.weight(1f))
            Text(state.credits?.let { EGUSD.format(it) } ?: "—", color = Brand.text, fontSize = 20.sp, fontWeight = FontWeight.Bold, fontFamily = Mono)
        }
        Text(
            if (state.credits == null) "The gateway you're connected to doesn't report EGUSD yet." else "Stable dollars on Ego. 1 EGUSD is always $1.",
            color = Brand.muted, fontSize = 12.sp,
        )
        Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            SecondaryButton("Convert", Modifier.weight(1f)) { converting = true }
            SecondaryButton("Pay", Modifier.weight(1f)) { paying = true }
        }
    }
    if (converting) ConvertSheet(model, state) { converting = false }
    if (paying) PayEgusdSheet(model, state, onConvert = { paying = false; converting = true }) { paying = false }
}

@Composable
private fun PayEgusdSheet(model: AppModel, state: AppModel.State, onConvert: () -> Unit, onDone: () -> Unit) {
    val sheet = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    val scope = rememberCoroutineScope()
    val context = LocalContext.current
    var recipient by remember { mutableStateOf("") }
    var amountText by remember { mutableStateOf("") }
    var fee by remember { mutableStateOf<Long?>(null) }
    var reviewing by remember { mutableStateOf(false) }
    var busy by remember { mutableStateOf(false) }
    var problem by remember { mutableStateOf<String?>(null) }
    var sentHash by remember { mutableStateOf<String?>(null) }
    var waiting by remember { mutableStateOf(false) }
    LaunchedEffect(Unit) { fee = model.networkFee() }

    val credits = EGUSD.parse(amountText)
    val to = recipient.trim()
    val recipientOk = model.isAddress(to) && to != state.address
    val spendable = model.spendableCredits
    val enough = (credits ?: 0L) <= (spendable ?: 0L)

    ModalBottomSheet(onDismissRequest = onDone, sheetState = sheet, containerColor = Brand.ink) {
        Column(
            Modifier.fillMaxWidth().verticalScroll(rememberScrollState()).padding(horizontal = 20.dp).padding(bottom = 28.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp),
        ) {
            Text(
                when { sentHash != null -> "Paid"; waiting -> "Waiting to send"; reviewing -> "Review"; else -> "Pay EGUSD" },
                color = Brand.text, fontSize = 24.sp, fontWeight = FontWeight.ExtraBold,
            )
            val hash = sentHash
            when {
                waiting -> {
                    Text("No Ego node can be reached right now. Your payment is kept on this phone and sent automatically as soon as one answers.", color = Brand.muted)
                    PrimaryButton("Done", onClick = onDone)
                }
                hash != null -> {
                    Text("It shows as pending until the network confirms it.", color = Brand.muted)
                    EgoCard {
                        SectionLabel("Transaction")
                        Text(hash, fontFamily = Mono, fontSize = 12.sp, color = Brand.text)
                        TextButton(onClick = {
                            model.stepOut()
                            context.startActivity(Intent(Intent.ACTION_VIEW, explorerTx(hash)))
                        }) { Text("View on EgoScan", color = Brand.lime) }
                    }
                    PrimaryButton("Done", onClick = onDone)
                }
                reviewing && credits != null -> {
                    EgoCard {
                        PayLine("To", shortAddress(to), mono = true)
                        PayLine("Network fee", fee?.let { "${Amount.format(it)} EGOC" } ?: "—")
                        HorizontalDivider(color = Brand.line)
                        PayLine("Amount", EGUSD.format(credits), strong = true)
                    }
                    ProblemBanner("A payment can't be reversed once it's sent. The network fee is paid in EGOC.")
                    problem?.let { ProblemBanner(it) }
                    if (busy) {
                        Box(Modifier.fillMaxWidth(), contentAlignment = Alignment.Center) { CircularProgressIndicator(color = Brand.lime) }
                    } else {
                        PrimaryButton("Pay ${EGUSD.format(credits)}") {
                            busy = true
                            problem = null
                            scope.launch {
                                when (val r = model.payEGUSD(to, credits)) {
                                    is AppModel.SendOutcome.Sent -> sentHash = r.hash
                                    is AppModel.SendOutcome.Failed -> problem = r.message.ifEmpty { null }
                                    AppModel.SendOutcome.Queued -> waiting = true
                                }
                                busy = false
                            }
                        }
                    }
                    SecondaryButton("Change something", enabled = !busy) { reviewing = false }
                }
                else -> {
                    spendable?.let { Text("You have ${EGUSD.format(it)}", color = Brand.muted, fontSize = 13.sp) }
                    if (state.credits == null) {
                        NoteCard("No gateway reports EGUSD balances yet, so a payment can't be checked before it's sent. Try again later.")
                    } else if (state.credits == 0L) {
                        NoteCard("You don't have any EGUSD yet. Convert some EGOC first.")
                        SecondaryButton("Convert EGOC", onClick = onConvert)
                    }
                    EgoField(recipient, { recipient = it }, "To (${EgoNetwork.current.prefix}…)", mono = true)
                    if (to.isNotEmpty() && !recipientOk) {
                        Text(if (to == state.address) "You can't pay yourself." else "That isn't an Ego address.", color = Brand.danger, fontSize = 12.sp)
                    }
                    EgoField(amountText, { amountText = it.replace(',', '.') }, "Amount (EGUSD)", number = true)
                    if (amountText.isNotEmpty() && credits == null) {
                        Text("Enter dollars and cents, like 12.50.", color = Brand.danger, fontSize = 12.sp)
                    } else if (!enough) {
                        Text("You have ${EGUSD.format(spendable ?: 0L)}.", color = Brand.danger, fontSize = 12.sp)
                    }
                    val all = state.credits ?: 0L
                    if (all > 0) {
                        TextButton(onClick = { amountText = EGUSD.format(spendable ?: all).removePrefix("$") }) { Text("All", color = Brand.lime) }
                    }
                    PrimaryButton("Review", enabled = recipientOk && credits != null && credits > 0 && enough && state.credits != null) { reviewing = true }
                }
            }
        }
    }
}

@Composable
private fun PayLine(label: String, value: String, strong: Boolean = false, mono: Boolean = false) {
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        Text(label, color = Brand.muted, fontSize = 13.sp, modifier = Modifier.weight(1f))
        Text(
            value, color = if (strong) Brand.lime else Brand.text, fontWeight = if (strong) FontWeight.ExtraBold else FontWeight.SemiBold,
            fontSize = if (strong) 18.sp else 14.sp, fontFamily = if (mono) Mono else null, maxLines = 1,
        )
    }
}

@Composable
fun QueuedPaymentsCard(model: AppModel, state: AppModel.State) {
    val scope = rememberCoroutineScope()
    var cancelling by remember { mutableStateOf<QueuedPayment?>(null) }
    EgoCard {
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            SectionLabel("Waiting for the network")
            Box(Modifier.weight(1f))
            if (state.queued.any { it.waiting }) CircularProgressIndicator(color = Brand.warning, modifier = Modifier.size(16.dp), strokeWidth = 2.dp)
        }
        state.queued.forEach { item ->
            Row(Modifier.fillMaxWidth().padding(vertical = 4.dp), verticalAlignment = Alignment.Top, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                Icon(
                    if (item.waiting) Icons.Filled.Schedule else Icons.Filled.Warning, null,
                    tint = if (item.waiting) Brand.warning else Brand.danger, modifier = Modifier.size(20.dp),
                )
                Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(3.dp)) {
                    Text(
                        if (item.kind == QueuedPayment.Kind.EGOC) "${Amount.format(item.amount)} EGOC" else EGUSD.format(item.amount),
                        color = Brand.text, fontWeight = FontWeight.SemiBold,
                    )
                    Text("To ${shortAddress(item.to)} · ${relativeTime(item.createdAt)}", color = Brand.muted, fontSize = 12.sp)
                    item.rejected?.let { Text("Not sent: $it", color = Brand.danger, fontSize = 12.sp) }
                }
                Column(horizontalAlignment = Alignment.End) {
                    if (!item.waiting) {
                        TextButton(onClick = { scope.launch { model.retryQueued(item.id) } }) { Text("Try again", color = Brand.lime, fontSize = 12.sp, fontWeight = FontWeight.Bold) }
                    }
                    TextButton(onClick = { cancelling = item }) { Text("Cancel", color = Brand.muted, fontSize = 12.sp) }
                }
            }
        }
        Text("Sent automatically, in order, as soon as an Ego node answers. Keep the app open or come back to it.", color = Brand.muted, fontSize = 12.sp)
    }
    cancelling?.let { item ->
        AlertDialog(
            onDismissRequest = { cancelling = null },
            title = { Text("Cancel this payment?") },
            text = {
                Text(if (item.signed == null) "It hasn't left this phone yet." else "If the connection dropped just after it was sent, it may still go through.")
            },
            confirmButton = {
                TextButton(onClick = {
                    model.cancelQueued(item.id)
                    cancelling = null
                }) { Text("Cancel payment", color = Brand.danger) }
            },
            dismissButton = { TextButton(onClick = { cancelling = null }) { Text("Keep it") } },
            containerColor = Brand.card,
        )
    }
}
