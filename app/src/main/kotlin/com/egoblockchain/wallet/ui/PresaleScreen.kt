@file:OptIn(androidx.compose.foundation.layout.ExperimentalLayoutApi::class)

package com.egoblockchain.wallet.ui

import android.content.Intent
import android.net.Uri
import androidx.activity.compose.BackHandler
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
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
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowForward
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.ContentCopy
import androidx.compose.material.icons.filled.Share
import androidx.compose.material.icons.filled.Verified
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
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
import androidx.compose.ui.draw.scale
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.egoblockchain.egokit.Presale
import com.egoblockchain.egokit.PresaleIOU
import com.egoblockchain.wallet.AppModel
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import java.text.DateFormat
import java.util.Date
import java.util.Locale

private fun dollars(v: Double, digits: Int = 3) = "$" + String.format(Locale.US, "%.${digits}f", v)

private fun decimal(v: Double, digits: Int) = String.format(Locale.US, "%.${digits}f", v)

@Composable
fun PresaleCard(onOpen: () -> Unit) {
    var config by remember { mutableStateOf<Presale.Config?>(null) }
    LaunchedEffect(Unit) { if (config == null) config = runCatching { Presale.config() }.getOrNull() }
    Column(
        Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(22.dp))
            .background(Brush.linearGradient(listOf(Brand.lime.copy(alpha = 0.16f), Brand.card, Brand.mint.copy(alpha = 0.10f))))
            .border(1.dp, Brush.linearGradient(listOf(Brand.lime, Brand.mint)), RoundedCornerShape(22.dp))
            .clickable(onClick = onOpen)
            .padding(18.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        val c = config
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Text(
                c?.let { "${it.tierLabel} round open" } ?: "Pre-sale open",
                color = Brand.ink, fontSize = 12.sp, fontWeight = FontWeight.Black,
                modifier = Modifier.clip(RoundedCornerShape(50)).background(Brand.lime).padding(horizontal = 10.dp, vertical = 5.dp),
            )
            if (c != null && c.discountPercent > 0) Text("${c.discountPercent}% below launch price", color = Brand.lime, fontSize = 12.sp, fontWeight = FontWeight.Bold)
        }
        Text("Get EGOC before the Genesis Block", color = Brand.text, fontSize = 20.sp, fontWeight = FontWeight.Black)
        if (c != null) {
            Row(verticalAlignment = Alignment.Bottom, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                Text(dollars(c.priceUsd), color = Brand.lime, fontSize = 30.sp, fontWeight = FontWeight.Black)
                Text("per EGOC", color = Brand.muted, modifier = Modifier.padding(bottom = 5.dp))
                if (c.launchUsd > c.priceUsd) {
                    Text(dollars(c.launchUsd), color = Brand.muted.copy(alpha = 0.7f), textDecoration = TextDecoration.LineThrough, modifier = Modifier.padding(bottom = 5.dp))
                }
            }
        } else {
            Text("Quantum-safe from block one. Credited at mainnet launch.", color = Brand.muted, fontSize = 14.sp)
        }
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text("Pay with card or crypto", color = Brand.muted, fontSize = 12.sp, modifier = Modifier.weight(1f))
            Row(
                Modifier.clip(RoundedCornerShape(50)).background(Brand.lime).padding(horizontal = 14.dp, vertical = 9.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(4.dp),
            ) {
                Text("Buy EGOC", color = Brand.ink, fontWeight = FontWeight.Black, fontSize = 14.sp)
                Icon(Icons.AutoMirrored.Filled.ArrowForward, null, tint = Brand.ink, modifier = Modifier.size(16.dp))
            }
        }
    }
}

private data class LadderStep(val label: String, val price: Double, val detail: String, val state: Int)

@Composable
private fun PriceLadder(config: Presale.Config) {
    val steps = buildList {
        config.tiers.forEachIndexed { i, t ->
            add(LadderStep(t.label, t.priceUsd, if (t.cap > 0) "${(t.cap / 1_000_000).toInt()}M EGOC" else "", if (i < config.tierIndex) -1 else if (i == config.tierIndex) 0 else 1))
        }
        if (isEmpty()) add(LadderStep(config.tierLabel.ifEmpty { "Now" }, config.priceUsd, "", 0))
        if (config.launchUsd > 0) add(LadderStep("Launch", config.launchUsd, "Planned", 1))
    }
    val top = steps.maxOfOrNull { it.price }?.takeIf { it > 0 } ?: 1.0
    val pulse by rememberInfiniteTransition(label = "pulse").animateFloat(1f, 1.08f, infiniteRepeatable(tween(1100), RepeatMode.Reverse), label = "now")
    EgoCard {
        SectionLabel("Price by round")
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.Bottom, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            steps.forEach { s ->
                Column(Modifier.weight(1f), horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    if (s.state == 0) {
                        Text(
                            "NOW", color = Brand.ink, fontSize = 10.sp, fontWeight = FontWeight.Black,
                            modifier = Modifier.scale(pulse).clip(RoundedCornerShape(50)).background(Brand.lime).padding(horizontal = 7.dp, vertical = 3.dp),
                        )
                    }
                    Text(dollars(s.price), color = if (s.state == 0) Brand.lime else Brand.text, fontSize = 13.sp, fontWeight = FontWeight.Black)
                    Box(
                        Modifier
                            .fillMaxWidth()
                            .height(maxOf(18.0, 90 * s.price / top).dp)
                            .clip(RoundedCornerShape(8.dp))
                            .background(if (s.state == 0) Brand.lime else Color.White.copy(alpha = if (s.state < 0) 0.06f else 0.12f)),
                    )
                    Text(s.label, color = if (s.state == 0) Brand.text else Brand.muted, fontSize = 12.sp, fontWeight = FontWeight.Bold)
                    if (s.detail.isNotEmpty()) Text(s.detail, color = Brand.muted, fontSize = 10.sp)
                }
            }
        }
        Text("Each round has a fixed price, set by the pre-sale. The next round starts when this one's allocation is gone.", color = Brand.muted, fontSize = 12.sp)
    }
}

@Composable
private fun WhyEgo() {
    EgoCard {
        SectionLabel("Why Ego")
        listOf(
            "Quantum-safe from block one" to "Dilithium and Kyber keys alongside Ed25519, at genesis, not a migration later.",
            "Three resources, one chain" to "Storage, wireless coverage and compute, proven and settled natively.",
            "Built in the open" to "Written in Rust, with the full source history on GitHub.",
        ).forEach { (title, body) ->
            Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                Icon(Icons.Filled.Verified, null, tint = Brand.lime, modifier = Modifier.size(18.dp))
                Column(verticalArrangement = Arrangement.spacedBy(3.dp)) {
                    Text(title, color = Brand.text, fontWeight = FontWeight.Bold, fontSize = 14.sp)
                    Text(body, color = Brand.muted, fontSize = 12.sp)
                }
            }
        }
    }
}

@Composable
private fun PresaleSteps() {
    EgoCard {
        SectionLabel("How it works")
        listOf(
            "Pay" to "With a card, or BTC, ETH, BNB, SOL, ADA, TRX and USDT.",
            "Keep your IOU" to "An encrypted proof of purchase, saved on this phone. Share a copy somewhere safe.",
            "Receive at genesis" to "Your EGOC is credited in the Genesis Block when mainnet launches.",
        ).forEachIndexed { i, (title, body) ->
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                Box(Modifier.size(30.dp).clip(CircleShape).background(Brand.lime), contentAlignment = Alignment.Center) {
                    Text("${i + 1}", color = Brand.ink, fontWeight = FontWeight.Black)
                }
                Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                    Text(title, color = Brand.text, fontWeight = FontWeight.Bold, fontSize = 14.sp)
                    Text(body, color = Brand.muted, fontSize = 12.sp)
                }
            }
        }
    }
}

@Composable
private fun Chips(options: List<String>, selected: String, onPick: (String) -> Unit) {
    FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        options.forEach { k ->
            Text(
                k, color = if (k == selected) Brand.ink else Brand.text, fontWeight = FontWeight.Bold,
                modifier = Modifier.clip(RoundedCornerShape(50)).background(if (k == selected) Brand.lime else Color.White.copy(alpha = 0.06f)).clickable { onPick(k) }.padding(horizontal = 12.dp, vertical = 7.dp),
            )
        }
    }
}

@Composable
fun PresaleScreen(model: AppModel, onBack: () -> Unit) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var config by remember { mutableStateOf<Presale.Config?>(null) }
    var configProblem by remember { mutableStateOf<String?>(null) }
    var prices by remember { mutableStateOf<Map<String, Double>>(emptyMap()) }
    var card by remember { mutableStateOf(true) }
    var coin by remember { mutableStateOf("ETH") }
    var payText by remember { mutableStateOf("") }
    var usdText by remember { mutableStateOf("") }
    var password by remember { mutableStateOf("") }
    var password2 by remember { mutableStateOf("") }
    var session by remember { mutableStateOf<Presale.CardSession?>(null) }
    var cardPaid by remember { mutableStateOf(false) }
    var resumeOpen by remember { mutableStateOf(false) }
    var resumeId by remember { mutableStateOf("") }
    var busy by remember { mutableStateOf(false) }
    var problem by remember { mutableStateOf<String?>(null) }
    var made by remember { mutableStateOf<PresaleIOU?>(null) }
    var ious by remember { mutableStateOf<List<PresaleIOU>>(emptyList()) }
    var opening by remember { mutableStateOf<PresaleIOU?>(null) }
    var copied by remember { mutableStateOf(false) }
    var paying by remember { mutableStateOf<com.egoblockchain.egokit.ExternalAsset?>(null) }

    LaunchedEffect(Unit) {
        ious = withContext(Dispatchers.IO) { PresaleIOU.all(model.presaleFolder) }
        if (model.external.assets.isEmpty()) launch { model.external.refresh() }
        try {
            config = Presale.config()
        } catch (e: Exception) {
            configProblem = model.message(e)
        }
        prices = runCatching { Presale.coinPrices() }.getOrDefault(emptyMap())
    }

    paying?.let { asset ->
        CoinSendPage(model, asset, made?.depositAddress, made?.payAmount?.let { java.math.BigDecimal.valueOf(it).stripTrailingZeros().toPlainString() }) { paying = null }
        return
    }

    opening?.let { iou ->
        OpenIouScreen(model, iou) { opening = null }
        return
    }

    val payAmount = payText.replace(',', '.').toDoubleOrNull() ?: 0.0
    val usdAmount = usdText.replace(',', '.').toDoubleOrNull() ?: 0.0
    val coinUsd = prices[coin] ?: 0.0
    val price = config?.priceUsd ?: 0.0
    val egocForCrypto = if (price > 0 && coinUsd > 0) payAmount * coinUsd / price else 0.0
    val egocForCard = if (price > 0) Math.floor(usdAmount / price * 100) / 100 else 0.0
    val passwordsOk = password.isNotBlank() && password == password2

    fun share(iou: PresaleIOU) = sendFileExternally(context, model, iou.file, iou.file.name)

    fun keep(data: String) {
        val iou = PresaleIOU.save(model.presaleFolder, data)
        made = iou
        ious = PresaleIOU.all(model.presaleFolder)
        password = ""
        password2 = ""
    }

    fun makeCrypto() {
        val c = config ?: return
        val (mainnet, testnet) = model.presaleAddresses ?: return
        busy = true
        problem = null
        scope.launch {
            try {
                val data = withContext(Dispatchers.IO) {
                    Presale.makeIOU(Presale.cryptoRequest(mainnet, testnet, coin, payAmount, coinUsd, c.priceUsd, password))
                }
                keep(data)
            } catch (e: Exception) {
                problem = model.message(e)
            } finally {
                busy = false
            }
        }
    }

    fun startCard() {
        busy = true
        problem = null
        scope.launch {
            try {
                val s = Presale.startCardCheckout(usdAmount)
                session = s
                model.stepOut()
                runCatching { context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(s.checkoutUrl))) }
            } catch (e: Exception) {
                problem = model.message(e)
            } finally {
                busy = false
            }
        }
    }

    fun checkCard() {
        val s = session ?: return
        busy = true
        problem = null
        scope.launch {
            try {
                val status = Presale.checkCard(s.sessionId)
                cardPaid = status.paid
                if (!status.paid) problem = "Payment not confirmed yet (${status.status}). Try again in a moment."
            } catch (e: Exception) {
                problem = model.message(e)
            } finally {
                busy = false
            }
        }
    }

    fun makeCard() {
        val s = session ?: return
        val (mainnet, testnet) = model.presaleAddresses ?: return
        busy = true
        problem = null
        scope.launch {
            try {
                val egoc = if (s.egocAmount > 0) s.egocAmount else egocForCard
                val usd = if (s.usdAmount > 0) s.usdAmount else usdAmount
                val data = withContext(Dispatchers.IO) { Presale.makeIOU(Presale.cardRequest(mainnet, testnet, s.sessionId, egoc, usd, password)) }
                keep(data)
            } catch (e: Exception) {
                problem = model.message(e)
            } finally {
                busy = false
            }
        }
    }

    BackHandler(onBack = onBack)
    Column(
        Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(16.dp),
    ) {
        val done = made
        BackTitle(if (done == null) "EGOC pre-sale" else "IOU saved", onBack)
        if (done == null) Text("Credited in the Genesis Block when mainnet launches", color = Brand.muted, fontSize = 13.sp)
        if (done != null) {
            EgoCard {
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    Icon(Icons.Filled.Verified, null, tint = Brand.mint, modifier = Modifier.size(28.dp))
                    Text("${decimal(done.egocAmount, 4)} EGOC", color = Brand.text, fontSize = 24.sp, fontWeight = FontWeight.Black)
                }
                Text("Keep the file and its password; together they're your proof of purchase. Share a copy to a place you trust, like your email or a drive.", color = Brand.muted, fontSize = 13.sp)
            }
            SecondaryButton("Save or share the IOU file") { share(done) }
            val deposit = done.depositAddress
            val amount = done.payAmount
            val payCoin = done.payCoin
            if (deposit != null && amount != null && payCoin != null) {
                EgoCard {
                    SectionLabel("Now pay $amount $payCoin")
                    Text("Send it to the pre-sale treasury:", color = Brand.muted, fontSize = 12.sp)
                    Row(
                        Modifier.fillMaxWidth().clip(RoundedCornerShape(10.dp)).background(Color.Black.copy(alpha = 0.3f)).clickable {
                            copyText(context, "Pre-sale treasury", deposit)
                            copied = true
                        }.padding(10.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Text(deposit, color = Brand.text, fontFamily = Mono, fontSize = 12.sp, modifier = Modifier.weight(1f))
                        Icon(if (copied) Icons.Filled.Check else Icons.Filled.ContentCopy, "Copy", tint = Brand.lime, modifier = Modifier.size(18.dp))
                    }
                    Text(if (payCoin == "USDT") "Send USDT on Ethereum (ERC-20)." else "Send it on ${Presale.networkName(payCoin)}.", color = Brand.warning, fontSize = 12.sp)
                    model.external.assets.firstOrNull { it.asset == payCoin }?.let { asset -> SecondaryButton("Send now") { paying = asset } }
                }
            }
        } else {
            Row(Modifier.fillMaxWidth().clip(RoundedCornerShape(50)).background(Brand.card).padding(3.dp), horizontalArrangement = Arrangement.spacedBy(3.dp)) {
                listOf(true to "Card", false to "Crypto").forEach { (v, label) ->
                    Box(
                        Modifier.weight(1f).height(38.dp).clip(RoundedCornerShape(50)).background(if (card == v) Brand.lime else Color.Transparent).clickable { card = v },
                        contentAlignment = Alignment.Center,
                    ) { Text(label, color = if (card == v) Brand.ink else Brand.muted, fontWeight = FontWeight.Bold) }
                }
            }
            if (card) {
                EgoCard {
                    SectionLabel("Dollars")
                    EgoField(usdText, { usdText = it }, "USD", number = true)
                    Text("At least ${dollars(Presale.MINIMUM_CARD_USD, 0)}", color = Brand.muted, fontSize = 12.sp)
                    Chips(listOf("50", "100", "500"), usdText) { usdText = it }
                }
                EgoCard {
                    SectionLabel("You receive")
                    Text(if (egocForCard > 0) "${decimal(egocForCard, 2)} EGOC" else "None yet", color = Brand.text, fontWeight = FontWeight.Bold)
                }
                if (session == null) {
                    NoteCard("Checkout runs on Stripe in your browser.")
                    EgoCard {
                        Text(
                            "Already paid? Resume with the checkout session ID", color = Brand.lime, fontWeight = FontWeight.SemiBold, fontSize = 14.sp,
                            modifier = Modifier.clickable { resumeOpen = !resumeOpen },
                        )
                        if (resumeOpen) {
                            EgoField(resumeId, { resumeId = it }, "cs_live_…", mono = true)
                            SecondaryButton("Resume", enabled = resumeId.isNotBlank() && usdAmount > 0) {
                                session = Presale.CardSession(resumeId.trim(), "", egocForCard, usdAmount)
                            }
                        }
                    }
                } else if (cardPaid) {
                    NoteCard("Payment confirmed. Set your IOU password below.")
                } else {
                    ProblemBanner("Finish paying in the browser, then come back and check.")
                }
            } else {
                EgoCard {
                    SectionLabel("Pay with")
                    Chips(Presale.coins, coin) { coin = it }
                    EgoField(payText, { payText = it }, "Amount in $coin", number = true)
                    if (coinUsd > 0 && payAmount > 0) Text("About ${dollars(payAmount * coinUsd, 2)}", color = Brand.muted, fontSize = 12.sp)
                }
                EgoCard {
                    SectionLabel("You receive")
                    Text(if (egocForCrypto > 0) "${decimal(egocForCrypto, 4)} EGOC" else "None yet", color = Brand.text, fontWeight = FontWeight.Bold)
                }
            }
            if (!card || cardPaid) {
                EgoCard {
                    SectionLabel("IOU password")
                    EgoField(password, { password = it }, "Password", password = true)
                    EgoField(password2, { password2 = it }, "Confirm password", password = true)
                    if (password2.isNotEmpty() && password != password2) Text("The passwords don't match.", color = Brand.danger, fontSize = 12.sp)
                    Text("Encrypts your proof of purchase. Keep it: without it the IOU can't be opened.", color = Brand.muted, fontSize = 12.sp)
                }
            }
            val c = config
            when {
                c != null -> PriceLadder(c)
                configProblem != null -> ProblemBanner(configProblem ?: "")
                else -> EgoCard {
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                        CircularProgressIndicator(color = Brand.lime, modifier = Modifier.size(18.dp), strokeWidth = 2.dp)
                        Text("Getting the price…", color = Brand.muted)
                    }
                }
            }
            WhyEgo()
            PresaleSteps()
            ProblemBanner("Ego is on public testnet until mainnet on January 1, 2027, and the security audit is still planned. EGOC has no market price, so only spend what you can afford to lose.")
        }
        problem?.let { ProblemBanner(it) }
        if (ious.isNotEmpty()) {
            EgoCard {
                SectionLabel("Your IOUs")
                ious.forEach { iou ->
                    Row(Modifier.fillMaxWidth().padding(vertical = 4.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                            Text("${decimal(iou.egocAmount, 2)} EGOC", color = Brand.text, fontWeight = FontWeight.SemiBold)
                            Text("${iou.payment} · ${DateFormat.getDateInstance(DateFormat.MEDIUM).format(Date(iou.issuedAt * 1000))}", color = Brand.muted, fontSize = 12.sp)
                        }
                        Text("Open", color = Brand.lime, fontWeight = FontWeight.Bold, modifier = Modifier.clip(RoundedCornerShape(50)).clickable { opening = iou }.padding(horizontal = 10.dp, vertical = 6.dp))
                        Icon(Icons.Filled.Share, "Share", tint = Brand.muted, modifier = Modifier.size(20.dp).clickable { share(iou) })
                    }
                }
            }
        }
        val c = config
        when {
            done != null -> PrimaryButton("Done", onClick = onBack)
            busy -> Box(Modifier.fillMaxWidth().height(54.dp), contentAlignment = Alignment.Center) { CircularProgressIndicator(color = Brand.lime) }
            !card -> PrimaryButton("Make IOU", enabled = c != null && egocForCrypto > 0 && passwordsOk) { makeCrypto() }
            session == null -> PrimaryButton("Pay by card", enabled = c != null && usdAmount >= Presale.MINIMUM_CARD_USD) { startCard() }
            !cardPaid -> PrimaryButton("Check payment") { checkCard() }
            else -> PrimaryButton("Make IOU", enabled = passwordsOk) { makeCard() }
        }
        Spacer(Modifier.height(8.dp))
    }
}

@Composable
private fun OpenIouScreen(model: AppModel, iou: PresaleIOU, onBack: () -> Unit) {
    val scope = rememberCoroutineScope()
    var password by remember { mutableStateOf("") }
    var record by remember { mutableStateOf<JsonObject?>(null) }
    var problem by remember { mutableStateOf<String?>(null) }

    fun open() {
        if (password.isEmpty()) return
        scope.launch {
            try {
                record = withContext(Dispatchers.IO) { Presale.open(iou.file.readText(), password) }
                problem = null
            } catch (e: Exception) {
                problem = model.message(e)
            }
        }
    }

    BackHandler(onBack = onBack)
    Column(
        Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(16.dp),
    ) {
        BackTitle(if (record == null) "Open IOU" else "Allocation", onBack)
        Text("${decimal(iou.egocAmount, 2)} EGOC · ${iou.payment}", color = Brand.muted, fontSize = 13.sp)
        val r = record
        if (r != null) {
            EgoCard {
                r.keys.sorted().forEach { k ->
                    val v = r[k]
                    Row(Modifier.fillMaxWidth().padding(vertical = 3.dp), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                        Text(k.replace('_', ' ').replaceFirstChar { it.titlecase(Locale.US) }, color = Brand.muted, fontSize = 12.sp, modifier = Modifier.weight(0.4f))
                        Text((v as? JsonPrimitive)?.content ?: v.toString(), color = Brand.text, fontSize = 12.sp, fontFamily = Mono, modifier = Modifier.weight(0.6f))
                    }
                }
            }
            PrimaryButton("Done", onClick = onBack)
        } else {
            EgoCard {
                SectionLabel("IOU password")
                EgoField(password, { password = it }, "Password", password = true)
            }
            problem?.let { ProblemBanner(it) }
            PrimaryButton("Open", enabled = password.isNotEmpty()) { open() }
        }
    }
}
