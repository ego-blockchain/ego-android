package com.egoblockchain.wallet.ui

import android.content.Intent
import android.graphics.Bitmap
import android.net.Uri
import android.text.format.DateUtils
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.CallMade
import androidx.compose.material.icons.automirrored.filled.CallReceived
import androidx.compose.material.icons.filled.ContentCopy
import androidx.compose.material.icons.filled.QrCodeScanner
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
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
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.FilterQuality
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.egoblockchain.egokit.Amount
import com.egoblockchain.egokit.EgoChain
import com.egoblockchain.egokit.EgoNetwork
import com.egoblockchain.egokit.HistoryItem
import com.egoblockchain.egokit.Transactions
import com.egoblockchain.wallet.AppModel
import com.google.zxing.BarcodeFormat
import com.google.zxing.EncodeHintType
import com.google.zxing.qrcode.QRCodeWriter
import com.google.zxing.qrcode.decoder.ErrorCorrectionLevel
import com.journeyapps.barcodescanner.ScanContract
import com.journeyapps.barcodescanner.ScanOptions
import androidx.activity.compose.rememberLauncherForActivityResult
import kotlinx.coroutines.launch

fun shortAddress(address: String) = if (address.length > 18) "${address.take(10)}…${address.takeLast(6)}" else address

fun relativeTime(ts: Long): String {
    val ms = ts * 1000
    if (kotlin.math.abs(System.currentTimeMillis() - ms) < 45_000) return "now"
    return DateUtils.getRelativeTimeSpanString(ms, System.currentTimeMillis(), DateUtils.MINUTE_IN_MILLIS, DateUtils.FORMAT_ABBREV_RELATIVE).toString()
}

fun explorerTx(hash: String): Uri = Uri.parse("https://egoblockchain.com/egoscan").buildUpon().appendQueryParameter("tx", hash).build()

fun qrBitmap(text: String, size: Int = 512): Bitmap? = runCatching {
    val matrix = QRCodeWriter().encode(
        text, BarcodeFormat.QR_CODE, size, size,
        mapOf(EncodeHintType.ERROR_CORRECTION to ErrorCorrectionLevel.H, EncodeHintType.MARGIN to 1),
    )
    val pixels = IntArray(matrix.width * matrix.height) { i ->
        if (matrix.get(i % matrix.width, i / matrix.width)) android.graphics.Color.BLACK else android.graphics.Color.WHITE
    }
    Bitmap.createBitmap(pixels, matrix.width, matrix.height, Bitmap.Config.ARGB_8888)
}.getOrNull()

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun WalletScreen(model: AppModel, state: AppModel.State) {
    var sheet by remember { mutableStateOf<String?>(null) }
    var page by androidx.compose.runtime.saveable.rememberSaveable { mutableStateOf<String?>(null) }
    when (page) {
        "buy" -> { BuyScreen(model, state) { page = null }; return }
        "presale" -> { PresaleScreen(model) { page = null }; return }
        "earnings" -> { EarningsScreen(model) { page = null }; return }
        "shielded" -> { ShieldedScreen(model, state) { page = null }; return }
        else -> page?.takeIf { it.startsWith("coin:") }?.let { p -> CoinScreen(model, p.removePrefix("coin:")) { page = null }; return }
    }
    LazyColumn(
        Modifier.fillMaxSize(),
        contentPadding = androidx.compose.foundation.layout.PaddingValues(16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        item { PageTitle("Wallet", trailing = { RefreshButton(state.refreshing) { model.refresh() } }) }
        item { BalanceCard(state, onSend = { sheet = "send" }, onReceive = { sheet = "receive" }) }
        if (state.queued.isNotEmpty()) item { QueuedPaymentsCard(model, state) }
        state.error?.let { item { ProblemBanner(it) } }
        item { EarningsCard(model) { page = "earnings" } }
        item { if (EgoNetwork.current == EgoChain.MAINNET) BuyCard { page = "buy" } else PresaleCard { page = "presale" } }
        item { EgusdCard(model, state) }
        item { ShieldedCard(model) { page = "shielded" } }
        item { OtherCoinsCard(model) { id -> page = "coin:$id" } }
        item { SectionLabel("Activity") }
        if (state.history.isEmpty()) {
            item {
                Text(
                    if (state.refreshing) "Loading…" else "No payments yet. Coins you send or receive show up here.",
                    color = Brand.muted, style = MaterialTheme.typography.bodySmall,
                )
            }
        }
        items(state.history, key = { it.hash }) { ActivityRow(it, state.address) { model.stepOut() } }
    }
    AuthReminderDialog(model) { sheet = "auth" }
    if (sheet != null) {
        ModalBottomSheet(
            onDismissRequest = { sheet = null },
            sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true),
            containerColor = Brand.ink,
        ) {
            when (sheet) {
                "send" -> SendSheet(model, state) { sheet = null }
                "auth" -> SetupSheetContent(model, state.address) { sheet = null }
                else -> ReceiveSheet(state.address)
            }
        }
    }
}

@Composable
fun PageTitle(title: String, trailing: (@Composable () -> Unit)? = null) {
    Row(Modifier.fillMaxWidth().padding(top = 8.dp, bottom = 4.dp), verticalAlignment = Alignment.CenterVertically) {
        Text(title, fontSize = 32.sp, fontWeight = FontWeight.ExtraBold, color = Brand.text, modifier = Modifier.weight(1f))
        trailing?.invoke()
    }
}

@Composable
private fun RefreshButton(busy: Boolean, onClick: () -> Unit) {
    if (busy) {
        CircularProgressIndicator(Modifier.size(22.dp), color = Brand.lime, strokeWidth = 2.dp)
    } else {
        IconButton(onClick = onClick) { Icon(Icons.Filled.Refresh, "Refresh", tint = Brand.muted) }
    }
}

@Composable
private fun BalanceCard(state: AppModel.State, onSend: () -> Unit, onReceive: () -> Unit) {
    Column(
        Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(24.dp))
            .background(Brush.linearGradient(listOf(Brand.raised, Brand.card, Brand.lime.copy(alpha = 0.12f))))
            .padding(20.dp),
        verticalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        Text("BALANCE · ${state.network.title.uppercase()}", style = MaterialTheme.typography.labelSmall, color = Brand.muted)
        Row(verticalAlignment = Alignment.Bottom) {
            Text(
                state.balance?.let { Amount.format(it) } ?: "—",
                fontSize = 40.sp, fontWeight = FontWeight.ExtraBold, color = Brand.text,
            )
            Spacer(Modifier.width(8.dp))
            Text("EGOC", color = Brand.lime, fontWeight = FontWeight.Bold, modifier = Modifier.padding(bottom = 8.dp))
        }
        state.height?.let { Text("Block ${"%,d".format(it)}", color = Brand.muted, style = MaterialTheme.typography.bodySmall) }
        Spacer(Modifier.height(8.dp))
        Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            PrimaryButton("Send", Modifier.weight(1f), onClick = onSend)
            SecondaryButton("Receive", Modifier.weight(1f), onClick = onReceive)
        }
    }
}

@Composable
private fun ActivityRow(item: HistoryItem, me: String, onOpen: () -> Unit) {
    val context = LocalContext.current
    val outgoing = item.from == me
    val tint = if (outgoing) Brand.text else Brand.mint
    Row(
        Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(16.dp))
            .background(Brand.card)
            .clickable {
                onOpen()
                context.startActivity(Intent(Intent.ACTION_VIEW, explorerTx(item.hash)))
            }
            .padding(14.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(Modifier.size(38.dp).clip(CircleShape).background(tint.copy(alpha = 0.12f)), contentAlignment = Alignment.Center) {
            Icon(
                if (outgoing) Icons.AutoMirrored.Filled.CallMade else Icons.AutoMirrored.Filled.CallReceived,
                null, tint = tint, modifier = Modifier.size(18.dp),
            )
        }
        Spacer(Modifier.width(12.dp))
        Column(Modifier.weight(1f)) {
            Text(
                if (outgoing) "To ${shortAddress(item.to)}" else "From ${shortAddress(item.from)}",
                color = Brand.text, fontWeight = FontWeight.SemiBold, fontSize = 15.sp, maxLines = 1,
            )
            Text(
                listOfNotNull(relativeTime(item.timestamp), item.memo?.takeIf { it.isNotBlank() }).joinToString(" · "),
                color = Brand.muted, fontSize = 12.sp, maxLines = 1,
            )
        }
        Text(
            (if (outgoing) "−" else "+") + Amount.format(item.amount),
            color = tint, fontWeight = FontWeight.Bold, fontSize = 15.sp,
        )
    }
}

@Composable
private fun SendSheet(model: AppModel, state: AppModel.State, onClose: () -> Unit) {
    val scope = rememberCoroutineScope()
    var to by remember { mutableStateOf("") }
    var amountText by remember { mutableStateOf("") }
    var memo by remember { mutableStateOf("") }
    var fee by remember { mutableStateOf<Long?>(null) }
    var reviewing by remember { mutableStateOf(false) }
    var busy by remember { mutableStateOf(false) }
    var problem by remember { mutableStateOf<String?>(null) }
    var sent by remember { mutableStateOf<String?>(null) }
    var waiting by remember { mutableStateOf(false) }
    val context = LocalContext.current
    val amount = Amount.parse(amountText)
    val recipient = to.trim()
    val recipientOK = model.isAddress(recipient)
    val memoOK = memo.toByteArray().size <= Transactions.MAX_MEMO_BYTES
    val scan = rememberLauncherForActivityResult(ScanContract()) { result ->
        result.contents?.let { to = it.trim().removePrefix("ego:").substringBefore("?") }
    }
    LaunchedEffect(Unit) { fee = model.networkFee() }

    Column(Modifier.fillMaxWidth().padding(horizontal = 20.dp).padding(bottom = 28.dp), verticalArrangement = Arrangement.spacedBy(14.dp)) {
        Text(
            when { sent != null -> "On its way"; waiting -> "Waiting to send"; reviewing -> "Review"; else -> "Send EGOC" },
            style = MaterialTheme.typography.headlineSmall, color = Brand.text,
        )
        val hash = sent
        when {
            hash != null -> {
                Text("It shows as pending until the network confirms it, usually within seconds.", color = Brand.muted)
                EgoCard {
                    SectionLabel("Transaction")
                    Text(hash, fontFamily = Mono, fontSize = 12.sp, color = Brand.text)
                    TextButton(onClick = {
                        model.stepOut()
                        context.startActivity(Intent(Intent.ACTION_VIEW, explorerTx(hash)))
                    }) {
                        Text("View on EgoScan", color = Brand.lime)
                    }
                }
                PrimaryButton("Done", onClick = onClose)
            }
            waiting -> {
                Text("No Ego node can be reached right now. Your payment is kept on this phone and sent automatically as soon as one answers.", color = Brand.muted)
                PrimaryButton("Done", onClick = onClose)
            }
            reviewing && amount != null -> {
                EgoCard {
                    SummaryRow("To", shortAddress(recipient), mono = true)
                    SummaryRow("Amount", "${Amount.format(amount)} EGOC")
                    SummaryRow("Network fee", fee?.let { "${Amount.format(it)} EGOC" } ?: "—")
                    if (memo.isNotBlank()) SummaryRow("Memo", memo)
                    SummaryRow("Total", "${Amount.format(amount + (fee ?: 0L))} EGOC", bold = true)
                }
                NoteCard("A payment can't be reversed once it's sent.")
                problem?.let { ProblemBanner(it) }
                PrimaryButton(if (busy) "Sending…" else "Send ${Amount.format(amount)} EGOC", enabled = !busy) {
                    busy = true
                    problem = null
                    scope.launch {
                        when (val r = model.send(recipient, amount, memo)) {
                            is AppModel.SendOutcome.Sent -> sent = r.hash
                            is AppModel.SendOutcome.Failed -> problem = r.message.ifEmpty { null }
                            AppModel.SendOutcome.Queued -> waiting = true
                        }
                        busy = false
                    }
                }
                SecondaryButton("Change something", enabled = !busy) { reviewing = false }
            }
            else -> {
                EgoField(
                    to, { to = it }, "To (${EgoNetwork.current.prefix}…)", mono = true,
                    trailing = { IconButton(onClick = {
                        model.stepOut()
                        scan.launch(scanOptions())
                    }) { Icon(Icons.Filled.QrCodeScanner, "Scan", tint = Brand.lime) } },
                )
                if (recipient.isNotEmpty() && !recipientOK) Text("That isn't an Ego address.", color = Brand.danger, fontSize = 12.sp)
                EgoField(amountText, { amountText = it.replace(',', '.') }, "Amount (EGOC)", number = true)
                state.balance?.let { bal ->
                    val max = (bal - (fee ?: 0L)).coerceAtLeast(0L)
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text("You have ${Amount.format(bal)} EGOC", color = Brand.muted, fontSize = 12.sp, modifier = Modifier.weight(1f))
                        listOf("25%" to max / 4, "50%" to max / 2, "Max" to max).forEach { (label, v) ->
                            TextButton(onClick = { amountText = Amount.format(v).replace(",", "") }) { Text(label, color = Brand.lime, fontSize = 12.sp) }
                        }
                    }
                }
                if (amountText.isNotEmpty() && (amount ?: 0L) == 0L) Text("Enter an amount with up to 6 decimals.", color = Brand.danger, fontSize = 12.sp)
                EgoField(memo, { memo = it }, "Memo (optional)")
                if (!memoOK) Text("The memo is too long.", color = Brand.danger, fontSize = 12.sp)
                PrimaryButton("Review", enabled = recipientOK && (amount ?: 0L) > 0L && memoOK) { reviewing = true }
            }
        }
    }
}

private fun scanOptions() = ScanOptions()
    .setDesiredBarcodeFormats(ScanOptions.QR_CODE)
    .setPrompt("Scan an Ego address")
    .setBeepEnabled(false)
    .setOrientationLocked(false)

@Composable
private fun SummaryRow(label: String, value: String, mono: Boolean = false, bold: Boolean = false) {
    Row(Modifier.fillMaxWidth()) {
        Text(label, color = Brand.muted, modifier = Modifier.weight(1f))
        Text(
            value, color = Brand.text, textAlign = TextAlign.End,
            fontFamily = if (mono) Mono else null,
            fontWeight = if (bold) FontWeight.Bold else FontWeight.Medium,
        )
    }
}

@Composable
private fun ReceiveSheet(address: String) {
    val context = LocalContext.current
    var copied by remember { mutableStateOf(false) }
    val qr = remember(address) { qrBitmap(address)?.asImageBitmap() }
    Column(
        Modifier.fillMaxWidth().padding(horizontal = 20.dp).padding(bottom = 28.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(16.dp),
    ) {
        Text("Receive EGOC", style = MaterialTheme.typography.headlineSmall, color = Brand.text)
        if (qr != null) {
            Box(Modifier.clip(RoundedCornerShape(24.dp)).background(Color.White).padding(16.dp)) {
                Image(qr, "QR code of your address", Modifier.size(220.dp), filterQuality = FilterQuality.None)
            }
        }
        Text(address, fontFamily = Mono, fontSize = 13.sp, color = Brand.text, textAlign = TextAlign.Center)
        PrimaryButton(if (copied) "Copied" else "Copy address") {
            copyText(context, "Ego address", address)
            copied = true
        }
        Text(
            "Only send EGOC on ${EgoNetwork.current.title} to this address.",
            color = Brand.muted, fontSize = 12.sp, textAlign = TextAlign.Center,
        )
    }
}
