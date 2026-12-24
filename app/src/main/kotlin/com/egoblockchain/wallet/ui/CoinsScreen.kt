package com.egoblockchain.wallet.ui

import android.content.Context
import android.content.Intent
import android.net.Uri
import androidx.activity.compose.BackHandler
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
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowRight
import androidx.compose.material.icons.filled.KeyboardArrowDown
import androidx.compose.material.icons.filled.KeyboardArrowUp
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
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
import androidx.compose.ui.graphics.FilterQuality
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.egoblockchain.egokit.ExternalAsset
import com.egoblockchain.egokit.ExternalSend
import com.egoblockchain.egokit.PreparedTransfer
import com.egoblockchain.wallet.AppModel
import com.egoblockchain.wallet.Authenticator
import kotlinx.coroutines.launch

private val coinColors = mapOf(
    "BTC" to 0xF7931A, "ETH" to 0x627EEA, "BNB" to 0xF3BA2F, "SOL" to 0x9945FF, "ADA" to 0x3CC8C8,
    "XRP" to 0x00AAE4, "TRX" to 0xEF0027, "LTC" to 0xA5A5A5, "DOGE" to 0xC2A633, "USDT" to 0x26A17B, "USDC" to 0x2775CA,
)

private fun coinColor(asset: String): Color {
    val v = coinColors[asset] ?: 0x888888
    return Color((v shr 16 and 0xff) / 255f, (v shr 8 and 0xff) / 255f, (v and 0xff) / 255f)
}

@Composable
private fun CoinBadge(asset: String, size: Int = 36) {
    val c = coinColor(asset)
    Box(Modifier.size(size.dp).clip(CircleShape).background(c.copy(alpha = 0.18f)), contentAlignment = Alignment.Center) {
        Text(asset.take(4), color = c, fontWeight = FontWeight.Black, fontSize = (size / 3.6).sp)
    }
}

private const val COLLAPSED = 3

private fun coinPrefs(context: Context) = context.getSharedPreferences("ego.coins", Context.MODE_PRIVATE)

@Composable
fun OtherCoinsCard(model: AppModel, onOpen: (String) -> Unit) {
    val context = LocalContext.current
    val store = model.external
    var expanded by remember { mutableStateOf(coinPrefs(context).getBoolean("expanded", false)) }
    LaunchedEffect(Unit) { store.refresh() }
    val held = store.assets.filter { a -> store.balances[a.id]?.let { !it.isZero } ?: false }
    val ordered = held + store.assets.filter { it !in held }
    val shown = if (expanded) ordered else ordered.take(COLLAPSED)
    EgoCard {
        SectionLabel("Other coins")
        val all = store.problems["*"]
        if (all != null) Text(all, color = Brand.danger, fontSize = 12.sp)
        else if (store.assets.isEmpty()) Text("Loading…", color = Brand.muted, fontSize = 12.sp)
        shown.forEachIndexed { i, asset ->
            Row(
                Modifier.fillMaxWidth().clickable { onOpen(asset.id) }.padding(vertical = 8.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                CoinBadge(asset.asset)
                Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                    Text(asset.asset, color = Brand.text, fontWeight = FontWeight.SemiBold)
                    Text(asset.networkLabel, color = Brand.muted, fontSize = 12.sp)
                }
                val balance = store.balances[asset.id]
                when {
                    balance != null -> Text(balance.formatted(), color = Brand.text, fontFamily = Mono, fontSize = 14.sp)
                    store.problems[asset.id] != null -> Text("—", color = Brand.muted)
                    else -> CircularProgressIndicator(color = Brand.lime, modifier = Modifier.size(14.dp), strokeWidth = 2.dp)
                }
                Icon(Icons.AutoMirrored.Filled.KeyboardArrowRight, null, tint = Brand.muted, modifier = Modifier.size(18.dp))
            }
            if (i != shown.lastIndex) HorizontalDivider(color = Brand.line)
        }
        if (store.assets.size > COLLAPSED) {
            Row(
                Modifier.clickable {
                    expanded = !expanded
                    coinPrefs(context).edit().putBoolean("expanded", expanded).apply()
                }.padding(vertical = 4.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(if (expanded) "Show less" else "Show all ${store.assets.size}", color = Brand.lime, fontSize = 13.sp, fontWeight = FontWeight.SemiBold)
                Icon(if (expanded) Icons.Filled.KeyboardArrowUp else Icons.Filled.KeyboardArrowDown, null, tint = Brand.lime, modifier = Modifier.size(18.dp))
            }
        }
    }
}

@Composable
fun CoinScreen(model: AppModel, id: String, onBack: () -> Unit) {
    val context = LocalContext.current
    val store = model.external
    val asset = store.assets.firstOrNull { it.id == id }
    var page by remember { mutableStateOf<String?>(null) }
    if (asset == null) {
        BackHandler(onBack = onBack)
        Column(Modifier.fillMaxSize().padding(16.dp)) { BackTitle(id, onBack) }
        return
    }
    when (page) {
        "send" -> { CoinSendPage(model, asset) { page = null }; return }
        "receive" -> { CoinReceivePage(asset) { page = null }; return }
    }
    BackHandler(onBack = onBack)
    Column(
        Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(18.dp),
    ) {
        BackTitle(asset.asset, onBack)
        Column(Modifier.fillMaxWidth(), horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(6.dp)) {
            CoinBadge(asset.asset, 56)
            Text(store.balances[asset.id]?.let { "${it.formatted(8)} ${asset.asset}" } ?: "…", color = Brand.text, fontSize = 26.sp, fontWeight = FontWeight.Black, fontFamily = Mono)
            Text(asset.networkLabel, color = Brand.muted)
            store.problems[asset.id]?.let { Text(it, color = Brand.danger, fontSize = 12.sp, textAlign = TextAlign.Center) }
        }
        Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            PrimaryButton("Send", Modifier.weight(1f)) { page = "send" }
            SecondaryButton("Receive", Modifier.weight(1f)) { page = "receive" }
        }
        EgoCard {
            SectionLabel("Your ${asset.asset} address")
            Text(asset.address, color = Brand.text, fontFamily = Mono, fontSize = 12.sp)
            TextButton(onClick = {
                model.stepOut()
                runCatching { context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(asset.explorerUrl))) }
            }) { Text("View on explorer", color = Brand.lime) }
        }
    }
}

@Composable
private fun CoinReceivePage(asset: ExternalAsset, onBack: () -> Unit) {
    val context = LocalContext.current
    var copied by remember { mutableStateOf(false) }
    val qr = remember(asset.address) { qrBitmap(asset.address)?.asImageBitmap() }
    BackHandler(onBack = onBack)
    Column(
        Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(16.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(16.dp),
    ) {
        BackTitle("Receive ${asset.asset}", onBack)
        Text(asset.networkLabel, color = Brand.muted)
        if (qr != null) {
            Box(Modifier.clip(RoundedCornerShape(24.dp)).background(Color.White).padding(16.dp)) {
                Image(qr, "QR code of your ${asset.asset} address", Modifier.size(220.dp), filterQuality = FilterQuality.None)
            }
        }
        Text(asset.address, fontFamily = Mono, fontSize = 13.sp, color = Brand.text, textAlign = TextAlign.Center)
        PrimaryButton(if (copied) "Copied" else "Copy address") {
            copyText(context, "${asset.asset} address", asset.address)
            copied = true
        }
        ProblemBanner("Only send ${asset.asset} on ${ExternalAsset.networkName(asset.chain)} to this address. Coins sent on another network can be lost.")
    }
}

@Composable
fun CoinSendPage(model: AppModel, asset: ExternalAsset, prefilledTo: String? = null, prefilledAmount: String? = null, onBack: () -> Unit) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val store = model.external
    var recipient by remember { mutableStateOf(prefilledTo ?: "") }
    var amount by remember { mutableStateOf(prefilledAmount ?: "") }
    var tag by remember { mutableStateOf("") }
    var prepared by remember { mutableStateOf<PreparedTransfer?>(null) }
    var busy by remember { mutableStateOf(false) }
    var problem by remember { mutableStateOf<String?>(null) }
    var sentHash by remember { mutableStateOf<String?>(null) }

    val to = recipient.trim()
    val recipientOk = ExternalSend.isValidAddress(to, asset) && !to.equals(asset.address, ignoreCase = true)
    val destinationTag = tag.trim().toLongOrNull()?.takeIf { it in 0..0xFFFF_FFFFL }
    val tagOk = tag.isBlank() || destinationTag != null
    val t = amount.trim()
    val parts = t.split(".")
    val amountOk = t.isNotEmpty() && parts.size <= 2 && parts.all { p -> p.all { it.isDigit() } } &&
        (parts.size < 2 || parts[1].length <= asset.decimals) && t.any { it != '0' && it != '.' }
    val network = ExternalAsset.networkName(asset.chain)

    BackHandler(enabled = !busy, onBack = onBack)
    Column(
        Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(16.dp),
    ) {
        BackTitle(if (sentHash != null) "On its way" else "Send ${asset.asset}", onBack)
        if (sentHash == null) Text(asset.networkLabel, color = Brand.muted, fontSize = 13.sp)
        val hash = sentHash
        val p = prepared
        when {
            !ExternalSend.canSend(asset) -> {
                NoteCard("Sending ${asset.asset} from the phone is coming soon. For now, send it from Ego Desktop. You can already receive ${asset.asset} here.")
                PrimaryButton("Done", onClick = onBack)
            }
            hash != null -> {
                EgoCard {
                    Text("Sent", color = Brand.mint, fontSize = 22.sp, fontWeight = FontWeight.Black)
                    Text("Your balance updates once the network confirms it.", color = Brand.muted, fontSize = 13.sp)
                    Text(hash, color = Brand.text, fontFamily = Mono, fontSize = 11.sp)
                    ExternalSend.explorerTxUrl(asset, hash)?.let { url ->
                        TextButton(onClick = {
                            model.stepOut()
                            runCatching { context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(url))) }
                        }) { Text("View on explorer", color = Brand.lime) }
                    }
                }
                PrimaryButton("Done", onClick = onBack)
            }
            p != null -> {
                EgoCard {
                    CoinLine("To", shortAddress(p.to), mono = true)
                    CoinLine("Network", network)
                    CoinLine("Network fee", ExternalSend.feeNote(asset) ?: "${p.feeText} ${p.feeSymbol}")
                    destinationTag?.let { CoinLine("Destination tag", "$it") }
                    HorizontalDivider(color = Brand.line)
                    CoinLine("Amount", "${p.amountText} ${asset.asset}", strong = true)
                }
                ProblemBanner("A payment can't be reversed once it's sent. Check the address is on $network.")
                problem?.let { ProblemBanner(it) }
                if (busy) {
                    Box(Modifier.fillMaxWidth(), contentAlignment = Alignment.Center) { CircularProgressIndicator(color = Brand.lime) }
                } else {
                    PrimaryButton("Send ${p.amountText} ${asset.asset}") {
                        busy = true
                        problem = null
                        scope.launch {
                            if (!model.codeGate.require(Authenticator.Action.SEND)) {
                                busy = false
                                return@launch
                            }
                            try {
                                sentHash = ExternalSend.broadcast(p)
                                model.launch { store.refresh() }
                            } catch (e: Exception) {
                                problem = model.message(e)
                            }
                            busy = false
                        }
                    }
                    SecondaryButton("Change something") {
                        prepared = null
                        problem = null
                    }
                }
            }
            else -> {
                EgoField(recipient, { recipient = it }, if (asset.chain == "ETH" || asset.chain == "BNB") "To (0x…)" else "To (${asset.asset} address)", mono = true)
                if (to.isNotEmpty() && !recipientOk) {
                    Text(if (to.equals(asset.address, ignoreCase = true)) "That's your own address." else "That isn't a $network address.", color = Brand.danger, fontSize = 12.sp)
                }
                if (asset.chain == "XRP") {
                    EgoField(tag, { tag = it }, "Destination tag (optional)", number = true)
                    Text("Exchanges give one with their address.", color = Brand.muted, fontSize = 12.sp)
                    if (!tagOk) Text("A tag is a whole number.", color = Brand.danger, fontSize = 12.sp)
                }
                EgoField(amount, { amount = it.replace(',', '.') }, "Amount (${asset.asset})", number = true)
                val balance = store.balances[asset.id]
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(balance?.let { "You have ${it.formatted(8)} ${asset.asset}" } ?: "", color = Brand.muted, fontSize = 12.sp, modifier = Modifier.weight(1f))
                    if (asset.contract != null && balance != null) {
                        TextButton(onClick = { amount = balance.formatted(asset.decimals).replace(",", "") }) { Text("Max", color = Brand.lime, fontSize = 12.sp) }
                    }
                }
                if (amount.isNotEmpty() && !amountOk) Text("Enter an amount with up to ${asset.decimals} decimals.", color = Brand.danger, fontSize = 12.sp)
                problem?.let { ProblemBanner(it) }
                if (busy) {
                    Box(Modifier.fillMaxWidth(), contentAlignment = Alignment.Center) { CircularProgressIndicator(color = Brand.lime) }
                } else {
                    PrimaryButton("Review", enabled = recipientOk && amountOk && tagOk) {
                        busy = true
                        problem = null
                        scope.launch {
                            try {
                                prepared = store.prepare(asset, to, t, destinationTag)
                            } catch (e: Exception) {
                                problem = model.message(e)
                            }
                            busy = false
                        }
                    }
                }
            }
        }
        Spacer(Modifier.height(8.dp))
    }
}

@Composable
private fun CoinLine(label: String, value: String, strong: Boolean = false, mono: Boolean = false) {
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        Text(label, color = Brand.muted, fontSize = 13.sp, modifier = Modifier.weight(1f))
        Text(
            value, color = if (strong) Brand.lime else Brand.text, fontWeight = if (strong) FontWeight.ExtraBold else FontWeight.SemiBold,
            fontSize = if (strong) 18.sp else 14.sp, fontFamily = if (mono) Mono else null, maxLines = 2, textAlign = TextAlign.End,
        )
    }
}
