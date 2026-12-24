@file:OptIn(androidx.compose.foundation.layout.ExperimentalLayoutApi::class)

package com.egoblockchain.wallet.ui

import android.content.Intent
import android.net.Uri
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowForward
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.ContentCopy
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
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.egoblockchain.egokit.Amount
import com.egoblockchain.egokit.Buy
import com.egoblockchain.egokit.EgoChain
import com.egoblockchain.egokit.EgoNetwork
import com.egoblockchain.wallet.AppModel
import kotlinx.coroutines.launch
import java.util.Locale

private val buyCoins = listOf("BTC", "ETH", "USDT", "USDC", "SOL", "BNB", "TRX", "XRP", "LTC", "DOGE")

private fun usd(v: Double, digits: Int = 2) = "$" + String.format(Locale.US, "%.${digits}f", v)

@Composable
fun BuyCard(onOpen: () -> Unit) {
    val mainnet = EgoNetwork.current == EgoChain.MAINNET
    var config by remember { mutableStateOf<Buy.Config?>(null) }
    LaunchedEffect(mainnet) { if (mainnet && config == null) config = runCatching { Buy.config() }.getOrNull() }
    Column(
        Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(22.dp))
            .background(Brand.card)
            .border(1.dp, Brand.lime.copy(alpha = 0.5f), RoundedCornerShape(22.dp))
            .clickable(enabled = mainnet, onClick = onOpen)
            .padding(18.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        val c = config
        Text(
            if (mainnet) c?.let { "${it.tierLabel} price" } ?: "Buy EGOC" else "Opens January 1, 2027",
            color = Brand.ink, fontSize = 12.sp, fontWeight = FontWeight.Black,
            modifier = Modifier.clip(RoundedCornerShape(50)).background(Brand.lime).padding(horizontal = 10.dp, vertical = 5.dp),
        )
        Text(if (mainnet) "Buy EGOC" else "Buy opens with the mainnet", color = Brand.text, fontSize = 20.sp, fontWeight = FontWeight.Black)
        if (mainnet && c != null) {
            Row(verticalAlignment = Alignment.Bottom, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                Text(usd(c.priceUsd, 3), color = Brand.lime, fontSize = 28.sp, fontWeight = FontWeight.Black)
                Text("per EGOC", color = Brand.muted, modifier = Modifier.padding(bottom = 4.dp))
            }
        } else if (!mainnet) {
            Text("On January 1, 2027 you can buy EGOC here and get them in your mainnet wallet right away.", color = Brand.muted, fontSize = 14.sp)
        }
        if (mainnet) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text("Pay with card or crypto. The coins arrive in your wallet.", color = Brand.muted, fontSize = 12.sp, modifier = Modifier.weight(1f))
                Icon(Icons.AutoMirrored.Filled.ArrowForward, null, tint = Brand.lime)
            }
        }
    }
}

private fun statusText(s: String) = when (s) {
    "pending" -> "Waiting for payment"
    "paid" -> "Paid, sending your coins"
    "claiming" -> "Coins on the way"
    "received" -> "In your wallet"
    "expired" -> "Not paid"
    "failed" -> "Payment failed"
    "refunded" -> "Refunded"
    else -> s
}

private fun statusTint(s: String): Color = when (s) {
    "received" -> Brand.mint
    "paid", "claiming" -> Brand.lime
    "pending" -> Brand.warning
    else -> Brand.muted
}

@Composable
fun BuyScreen(model: AppModel, state: AppModel.State, onBack: () -> Unit) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var config by remember { mutableStateOf<Buy.Config?>(null) }
    var card by remember { mutableStateOf(true) }
    var usdText by remember { mutableStateOf("") }
    var coin by remember { mutableStateOf("ETH") }
    var coinText by remember { mutableStateOf("") }
    var busy by remember { mutableStateOf(false) }
    var problem by remember { mutableStateOf<String?>(null) }
    var purchases by remember { mutableStateOf<List<Buy.Purchase>>(emptyList()) }
    var copied by remember { mutableStateOf("") }
    val mainnet = EgoNetwork.current == EgoChain.MAINNET
    val address = state.address

    fun mine() = model.buyBook.all().filter { it.address == address }
    fun open(url: String) {
        model.stepOut()
        runCatching { context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(url))) }
    }

    suspend fun follow(p: Buy.Purchase, quiet: Boolean = false) {
        if (!quiet) busy = true
        try {
            model.followPurchase(p)
            if (!quiet) problem = null
        } catch (e: Exception) {
            if (!quiet) problem = model.message(e)
        } finally {
            if (!quiet) busy = false
        }
        purchases = mine()
    }

    LaunchedEffect(Unit) {
        purchases = mine()
        if (!mainnet) return@LaunchedEffect
        try {
            config = Buy.config()
        } catch (e: Exception) {
            problem = model.message(e)
        }
        val now = System.currentTimeMillis() / 1000
        for (p in purchases) {
            if (!p.received && (p.voucher != null || (p.status == "pending" && now - p.created < 3 * 86_400))) follow(p, quiet = true)
        }
    }

    val usd = usdText.replace(',', '.').toDoubleOrNull() ?: 0.0
    val coinAmount = coinText.replace(',', '.').toDoubleOrNull() ?: 0.0
    val price = config?.priceUsd ?: 0.0
    val egocForUsd = if (price > 0) Math.floor(usd / price * 100) / 100 else 0.0

    androidx.activity.compose.BackHandler(onBack = onBack)
    Column(
        Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(16.dp),
    ) {
        BackTitle("Buy EGOC", onBack)
        Text("The coins go to ${shortAddress(address)}", color = Brand.muted, fontSize = 13.sp)
        if (!mainnet) {
            ProblemBanner(Buy.Failure.closed.message ?: "")
        } else {
            val c = config
            if (c != null) {
                EgoCard {
                    SectionLabel("Price now")
                    Text("${usd(c.priceUsd, 3)} per EGOC, ${c.tierLabel} price", color = Brand.text, fontWeight = FontWeight.Bold)
                    Text("${Amount.format(maxOf(0.0, c.availableEgoc).toLong() * Amount.UNITS_PER_EGOC, 0)} EGOC for sale right now", color = Brand.muted, fontSize = 12.sp)
                }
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
                        Text("From ${usd(c.minUsd, 0)} to ${usd(c.maxUsd, 0)}", color = Brand.muted, fontSize = 12.sp)
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            listOf("50", "100", "500").forEach { v ->
                                Text(
                                    "$$v", color = Brand.text, fontWeight = FontWeight.Bold,
                                    modifier = Modifier.clip(RoundedCornerShape(50)).background(Color.White.copy(alpha = 0.06f)).clickable { usdText = v }.padding(horizontal = 14.dp, vertical = 8.dp),
                                )
                            }
                        }
                    }
                    EgoCard {
                        SectionLabel("You get about")
                        Text("${String.format(Locale.US, "%.2f", egocForUsd)} EGOC", color = Brand.text, fontWeight = FontWeight.Bold)
                    }
                    NoteCard("Checkout runs on Stripe in your browser. Come back here after paying.")
                } else {
                    EgoCard {
                        SectionLabel("Pay with")
                        androidx.compose.foundation.layout.FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                            buyCoins.forEach { k ->
                                Text(
                                    k, color = if (k == coin) Brand.ink else Brand.text, fontWeight = FontWeight.Bold,
                                    modifier = Modifier.clip(RoundedCornerShape(50)).background(if (k == coin) Brand.lime else Color.White.copy(alpha = 0.06f)).clickable { coin = k }.padding(horizontal = 12.dp, vertical = 7.dp),
                                )
                            }
                        }
                        EgoField(coinText, { coinText = it }, "Amount in $coin", number = true)
                        Text("Swapped to dollars, then your EGOC are sent at the price then.", color = Brand.muted, fontSize = 12.sp)
                    }
                    if (!c.crypto) ProblemBanner("Paying with crypto is not open yet. Use a card for now.")
                }
            }
            ProblemBanner("EGOC is new and its price can go down as well as up. Only spend what you can afford to lose.")
        }
        problem?.let { ProblemBanner(it) }
        if (purchases.isNotEmpty()) {
            EgoCard {
                SectionLabel("Your purchases")
                purchases.forEach { p ->
                    Column(Modifier.padding(vertical = 6.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        Row {
                            Text("${Amount.format(p.egocMicro, 2)} EGOC", color = Brand.text, fontWeight = FontWeight.Bold, modifier = Modifier.weight(1f))
                            Text(statusText(p.status), color = statusTint(p.status), fontSize = 12.sp, fontWeight = FontWeight.SemiBold)
                        }
                        Text(if (p.method == "card") "Card, ${usd(p.usd)}" else "${p.payCoin} ${p.payAmount}", color = Brand.muted, fontSize = 12.sp)
                        if (p.method == "crypto" && p.status == "pending") {
                            Text("Send exactly ${p.payAmount} ${p.payCoin} to:", color = Brand.muted, fontSize = 12.sp)
                            CopyRow(p.depositAddress, copied == p.depositAddress) {
                                copyText(context, "Deposit address", p.depositAddress)
                                copied = p.depositAddress
                            }
                            if (p.depositExtraId.isNotEmpty()) {
                                Text("With this memo or tag:", color = Brand.muted, fontSize = 12.sp)
                                CopyRow(p.depositExtraId, copied == p.depositExtraId) {
                                    copyText(context, "Memo", p.depositExtraId)
                                    copied = p.depositExtraId
                                }
                            }
                        }
                        Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                            if (p.method == "card" && p.status == "pending" && p.checkoutURL.startsWith("https://")) {
                                SecondaryButton("Open checkout", Modifier.weight(1f)) { open(p.checkoutURL) }
                            }
                            if (!p.received) SecondaryButton("Check", Modifier.weight(1f), enabled = !busy) { scope.launch { follow(p) } }
                        }
                    }
                }
            }
        }
        val c = config
        when {
            !mainnet || c == null -> SecondaryButton("Close", onClick = onBack)
            busy -> Box(Modifier.fillMaxWidth().height(54.dp), contentAlignment = Alignment.Center) { CircularProgressIndicator(color = Brand.lime) }
            card -> PrimaryButton("Pay by card", enabled = usd >= c.minUsd && usd <= c.maxUsd && address.isNotEmpty()) {
                busy = true
                scope.launch {
                    try {
                        val p = Buy.card(usd, address)
                        model.buyBook.save(p)
                        purchases = mine()
                        problem = null
                        if (p.checkoutURL.startsWith("https://")) open(p.checkoutURL)
                    } catch (e: Exception) {
                        problem = model.message(e)
                    } finally {
                        busy = false
                    }
                }
            }
            else -> PrimaryButton("Get deposit address", enabled = coinAmount > 0 && c.crypto && address.isNotEmpty()) {
                busy = true
                scope.launch {
                    try {
                        val p = Buy.crypto(coin, coinAmount, address)
                        model.buyBook.save(p)
                        purchases = mine()
                        problem = null
                    } catch (e: Exception) {
                        problem = model.message(e)
                    } finally {
                        busy = false
                    }
                }
            }
        }
        Spacer(Modifier.height(8.dp))
    }
}

@Composable
private fun CopyRow(text: String, done: Boolean, onCopy: () -> Unit) {
    Row(
        Modifier.fillMaxWidth().clip(RoundedCornerShape(10.dp)).background(Color.Black.copy(alpha = 0.3f)).clickable(onClick = onCopy).padding(10.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(text, color = Brand.text, fontFamily = Mono, fontSize = 12.sp, maxLines = 2, modifier = Modifier.weight(1f))
        Icon(if (done) Icons.Filled.Check else Icons.Filled.ContentCopy, "Copy", tint = Brand.lime, modifier = Modifier.size(18.dp))
    }
}
