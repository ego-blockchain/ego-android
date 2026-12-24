@file:OptIn(ExperimentalLayoutApi::class)

package com.egoblockchain.wallet.ui

import android.content.Context
import android.content.Intent
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.AddCircle
import androidx.compose.material.icons.filled.ArrowDownward
import androidx.compose.material.icons.filled.ArrowUpward
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.ExpandMore
import androidx.compose.material.icons.filled.Storefront
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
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
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.egoblockchain.egokit.Amount
import com.egoblockchain.egokit.Fiat
import com.egoblockchain.egokit.MakerProfile
import com.egoblockchain.egokit.MarketAsset
import com.egoblockchain.egokit.MarketAssets
import com.egoblockchain.egokit.MarketOffer
import com.egoblockchain.egokit.MarketOps
import com.egoblockchain.egokit.MarketParams
import com.egoblockchain.egokit.MarketPrice
import com.egoblockchain.egokit.MarketSide
import com.egoblockchain.egokit.OfferListing
import com.egoblockchain.egokit.PaymentMethods
import com.egoblockchain.egokit.egocPriceUsd
import com.egoblockchain.egokit.marketOffers
import com.egoblockchain.egokit.marketParams
import com.egoblockchain.egokit.paymentWindowLabel
import com.egoblockchain.wallet.AppModel
import com.egoblockchain.wallet.ExplorerSecurity
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

private val buyColor = Brand.mint
private val sellColor = Color(1f, 0.478f, 0.349f)
private val amber = Brand.warning

private object MarketCache {
    var price = 0.0
    var params: MarketParams? = null
    val offers = mutableMapOf<String, List<OfferListing>>()
}

private fun marketPrefs(context: Context) = context.getSharedPreferences("ego.market", Context.MODE_PRIVATE)

private fun shortAddress(a: String) = ExplorerSecurity.short(a)

private fun unitPriceText(offer: MarketOffer, egocUsd: Double): String =
    offer.unitPriceMicro(egocUsd)?.let { Fiat.formatUnitPrice(it, offer.fiat) } ?: "—"

private fun usdMicro(egocUsd: Double): Long = Math.round(egocUsd * 1_000_000)

@Composable
fun MarketScreen(model: AppModel, state: AppModel.State, onBack: () -> Unit) {
    val context = LocalContext.current
    val prefs = remember { marketPrefs(context) }
    var fiat by remember { mutableStateOf(prefs.getString("fiat", "USD") ?: "USD") }
    var asset by remember { mutableStateOf(prefs.getString("asset", "EGOC") ?: "EGOC") }
    var takerSide by remember { mutableStateOf(MarketSide.BUY) }
    var method by remember { mutableStateOf("") }
    var amountText by remember { mutableStateOf("") }
    var offers by remember { mutableStateOf<List<OfferListing>?>(null) }
    var next by remember { mutableStateOf<String?>(null) }
    var egocUsd by remember { mutableStateOf(MarketCache.price) }
    var params by remember { mutableStateOf(MarketCache.params) }
    var problem by remember { mutableStateOf<String?>(null) }
    var loadingMore by remember { mutableStateOf(false) }
    var posting by remember { mutableStateOf<MarketSide?>(null) }
    var opened by remember { mutableStateOf<OfferListing?>(null) }
    var loadedKey by remember { mutableStateOf<String?>(null) }
    val scope = rememberCoroutineScope()

    val makerSide = if (takerSide == MarketSide.BUY) MarketSide.SELL else MarketSide.BUY
    val meta = MarketAssets.meta(asset)
    val amountMicro = Amount.parse(amountText)?.takeIf { it > 0 }
    val reloadKey = "${takerSide.raw}-$asset-$fiat-$method-${amountMicro ?: 0}"
    val sideColor = if (takerSide == MarketSide.BUY) buyColor else sellColor

    suspend fun load() {
        val key = reloadKey
        val side = makerSide
        val a = asset
        val f = fiat
        val m = method.ifEmpty { null }
        val amount = amountMicro
        coroutineScope {
            val price = async { runCatching { model.perform { it.egocPriceUsd() } }.getOrNull() }
            val market = async { runCatching { model.perform { it.marketParams() } }.getOrNull() }
            val fetched = runCatching { model.perform { it.marketOffers(side, a, f, m, amount) } }
            val p = price.await()
            val mk = market.await()
            fetched.onSuccess { page ->
                if (key != reloadKey) return@onSuccess
                if (p != null) {
                    egocUsd = p
                    MarketCache.price = p
                }
                if (mk != null) {
                    params = mk
                    MarketCache.params = mk
                }
                val open = page.offers.filter { it.open }
                offers = open
                MarketCache.offers[key] = open
                next = page.next
                problem = null
            }.onFailure { e ->
                if (offers == null) offers = emptyList()
                problem = model.message(e)
            }
        }
    }

    suspend fun loadMore() {
        val cursor = next ?: return
        val key = reloadKey
        loadingMore = true
        try {
            val page = model.perform { it.marketOffers(makerSide, asset, fiat, method.ifEmpty { null }, amountMicro, cursor = cursor) }
            if (key != reloadKey) return
            val seen = (offers ?: emptyList()).map { it.id }.toSet()
            offers = (offers ?: emptyList()) + page.offers.filter { it.open && it.id !in seen }
            next = page.next
            problem = null
        } catch (e: Exception) {
            problem = model.message(e)
        } finally {
            loadingMore = false
        }
    }

    LaunchedEffect(reloadKey) {
        if (loadedKey == null) {
            offers = MarketCache.offers[reloadKey]
        } else if (loadedKey != reloadKey) {
            offers = null
            next = null
            delay(250)
        }
        loadedKey = reloadKey
        load()
        while (true) {
            delay(20_000)
            load()
        }
    }

    posting?.let { side ->
        PostOfferScreen(model, state, egocUsd, side, fiat, onFiat = {
            fiat = it
            prefs.edit().putString("fiat", it).apply()
        }) {
            posting = null
            scope.launch { load() }
        }
        return
    }
    opened?.let { listing ->
        OfferDetail(model, listing, egocUsd, listing.offer.maker == state.address) { opened = null }
        return
    }
    BackHandler(onBack = onBack)

    Column(
        Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(16.dp),
    ) {
        BackTitle("P2P Trade", onBack)
        MarketHero(params, egocUsd)
        SideSwitch(takerSide) { takerSide = it }
        EgoCard {
            SectionLabel(if (takerSide == MarketSide.BUY) "I want to buy" else "I want to sell")
            Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                MarketAssets.ordered(params?.readyAssets).forEach { a ->
                    AssetChip(a, a.id == asset, sideColor, params?.isComingSoon(a.id) == true) {
                        asset = a.id
                        prefs.edit().putString("asset", a.id).apply()
                    }
                }
            }
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                PickerPill(fiat, Fiat.all.map { it.code to "${it.code} · ${it.name}" }, Modifier.weight(1f)) {
                    fiat = it
                    prefs.edit().putString("fiat", it).apply()
                }
                PickerPill(
                    if (method.isEmpty()) "Any method" else PaymentMethods.label(method),
                    listOf("" to "Any method") + PaymentMethods.all.map { it.id to it.label },
                    Modifier.weight(1f),
                ) { method = it }
            }
            EgoField(amountText, { amountText = it }, "Any amount (${meta.symbol})", number = true)
            if (params?.isComingSoon(asset) == true) {
                Text("${meta.label} trading is coming soon. You can look at offers, but trades in it open once its escrow is set up.", color = Brand.warning, fontSize = 12.sp)
            } else if (meta.group != MarketAsset.Group.EGO) {
                Text(
                    "${meta.symbol} trades settle on ${meta.chain}: the seller locks the coins in an escrow there, and they go to the buyer only when the seller confirms the payment or an arbiter decides.",
                    color = Brand.muted, fontSize = 12.sp,
                )
            }
        }
        problem?.let { ProblemBanner(it) }
        Row(verticalAlignment = Alignment.CenterVertically) {
            SectionLabel(if (takerSide == MarketSide.BUY) "Sellers" else "Buyers")
            Spacer(Modifier.weight(1f))
            val list = offers
            if (!list.isNullOrEmpty()) {
                Text(
                    "${list.size}${if (next != null) "+" else ""} offer${if (list.size == 1) "" else "s"}",
                    color = sideColor, fontSize = 12.sp, fontWeight = FontWeight.Bold,
                )
            }
        }
        val list = offers
        if (list == null) {
            repeat(3) { OfferPlaceholder() }
        } else {
            if (list.isEmpty() && problem == null) {
                Column(Modifier.fillMaxWidth().padding(vertical = 24.dp), horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    Box(Modifier.size(70.dp).clip(CircleShape).background(amber.copy(alpha = 0.1f)), contentAlignment = Alignment.Center) {
                        Icon(Icons.Filled.Storefront, null, tint = amber, modifier = Modifier.size(30.dp))
                    }
                    Text(
                        "Nobody is ${if (makerSide == MarketSide.SELL) "selling" else "buying"} ${meta.label} for $fiat${if (method.isEmpty()) "" else " by ${PaymentMethods.label(method)}"} yet.",
                        color = Brand.muted, textAlign = TextAlign.Center, style = MaterialTheme.typography.bodyMedium,
                    )
                }
            }
            list.forEach { listing ->
                OfferRow(listing, egocUsd, listing.offer.maker == state.address) { opened = listing }
            }
            if (next != null) {
                SecondaryButton(if (loadingMore) "Loading…" else "Show more offers", enabled = !loadingMore) { scope.launch { loadMore() } }
            }
        }
        if (params?.active != false) {
            SecondaryButton("Post your own ${if (takerSide == MarketSide.BUY) "buy" else "sell"} offer", color = sideColor) { posting = takerSide }
        }
        val p = params
        if (p != null && !p.active) {
            NoteCard("The P2P market isn't switched on for this network yet. You can look around; posting offers and trading open when the network activates it.")
        }
        NoteCard("P2P Trade is in beta and its escrows are not audited yet, so start with small amounts. The coins wait in escrow until the seller confirms the payment, and an arbiter chosen by the DAO settles disputes. You can post EGOC offers here; to take an offer and trade, open P2P Trade in Ego Desktop with the same wallet.")
    }
}

@Composable
fun BackTitle(title: String, onBack: () -> Unit) {
    Row(verticalAlignment = Alignment.CenterVertically) {
        IconButton(onClick = onBack) { Icon(Icons.AutoMirrored.Filled.ArrowBack, "Back", tint = Brand.text) }
        Text(title, fontSize = 28.sp, fontWeight = FontWeight.ExtraBold, color = Brand.text)
    }
}

@Composable
private fun MarketHero(params: MarketParams?, egocUsd: Double) {
    val live = params?.active == true
    Column(
        Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(24.dp))
            .background(Brand.card)
            .border(1.2.dp, Brush.linearGradient(listOf(amber.copy(alpha = 0.6f), sellColor.copy(alpha = 0.15f))), RoundedCornerShape(24.dp))
            .padding(18.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Box(Modifier.size(8.dp).clip(CircleShape).background(if (live) buyColor else amber))
            Text(
                params?.let { if (it.active) "Market live" else "Not live yet" } ?: "Connecting…",
                color = if (live) buyColor else amber, fontSize = 12.sp, fontWeight = FontWeight.Black,
            )
            Text(
                "BETA", color = amber, fontSize = 10.sp, fontWeight = FontWeight.Black,
                modifier = Modifier.border(1.dp, amber.copy(alpha = 0.6f), RoundedCornerShape(50)).padding(horizontal = 7.dp, vertical = 2.dp),
            )
        }
        Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
            Text("1 EGOC", color = Brand.muted, fontSize = 12.sp, fontWeight = FontWeight.Bold)
            Text(
                if (egocUsd > 0) Fiat.formatUnitPrice(usdMicro(egocUsd), "USD") else "—",
                fontSize = 34.sp, fontWeight = FontWeight.Black,
                style = MaterialTheme.typography.headlineLarge.copy(brush = Brush.linearGradient(listOf(amber, sellColor))),
            )
        }
        Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            HeroStat("In escrow", params?.let { "${Amount.format(it.escrowHeldUegoc, 2)} EGOC" } ?: "—", Modifier.weight(1f))
            HeroStat("Open trades", params?.let { "${it.activeTrades}" } ?: "—", Modifier.weight(1f))
        }
    }
}

@Composable
private fun HeroStat(label: String, value: String, modifier: Modifier) {
    Column(
        modifier.clip(RoundedCornerShape(14.dp)).background(Color.White.copy(alpha = 0.05f)).padding(12.dp),
        verticalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        Text(label, color = Brand.muted, fontSize = 11.sp, fontWeight = FontWeight.Bold)
        Text(value, color = Brand.text, fontWeight = FontWeight.Black, maxLines = 1)
    }
}

@Composable
private fun SideSwitch(side: MarketSide, onChange: (MarketSide) -> Unit) {
    Row(
        Modifier.fillMaxWidth().clip(RoundedCornerShape(50)).background(Brand.card).border(1.dp, Color.White.copy(alpha = 0.1f), RoundedCornerShape(50)).padding(4.dp),
        horizontalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        SideOption("Buy", Icons.Filled.ArrowDownward, side == MarketSide.BUY, listOf(buyColor, Brand.lime), Modifier.weight(1f)) { onChange(MarketSide.BUY) }
        SideOption("Sell", Icons.Filled.ArrowUpward, side == MarketSide.SELL, listOf(sellColor, amber), Modifier.weight(1f)) { onChange(MarketSide.SELL) }
    }
}

@Composable
private fun SideOption(title: String, icon: ImageVector, on: Boolean, colors: List<Color>, modifier: Modifier, onClick: () -> Unit) {
    Row(
        modifier
            .height(44.dp)
            .clip(RoundedCornerShape(50))
            .background(if (on) Brush.horizontalGradient(colors) else Brush.horizontalGradient(listOf(Color.Transparent, Color.Transparent)))
            .clickable(onClick = onClick),
        horizontalArrangement = Arrangement.Center,
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(icon, null, tint = if (on) Brand.ink else Brand.muted, modifier = Modifier.size(18.dp))
        Spacer(Modifier.width(6.dp))
        Text(title, color = if (on) Brand.ink else Brand.muted, fontWeight = FontWeight.Black, fontSize = 16.sp)
    }
}

@Composable
private fun AssetChip(asset: MarketAsset, on: Boolean, tint: Color, soon: Boolean, onClick: () -> Unit) {
    Column(
        Modifier
            .heightIn(min = 40.dp)
            .clip(RoundedCornerShape(50))
            .background(if (on) tint else Color.White.copy(alpha = 0.06f))
            .border(1.dp, if (on) Color.Transparent else Color.White.copy(alpha = 0.12f), RoundedCornerShape(50))
            .clickable(onClick = onClick)
            .padding(horizontal = 14.dp, vertical = 6.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.Center,
    ) {
        Text(asset.symbol, color = if (on) Brand.ink else Brand.text, fontWeight = FontWeight.Black, fontSize = 14.sp)
        if (asset.group != MarketAsset.Group.EGO) {
            Text(asset.chain, color = (if (on) Brand.ink else Brand.text).copy(alpha = 0.7f), fontSize = 9.sp, fontWeight = FontWeight.Bold)
        }
        if (soon) Text("Soon", color = if (on) Brand.ink else Brand.warning, fontSize = 9.sp, fontWeight = FontWeight.Black)
    }
}

@Composable
private fun <T> PickerPill(text: String, options: List<Pair<T, String>>, modifier: Modifier = Modifier, onPick: (T) -> Unit) {
    var open by remember { mutableStateOf(false) }
    Box(modifier) {
        Row(
            Modifier
                .fillMaxWidth()
                .height(40.dp)
                .clip(RoundedCornerShape(50))
                .background(Color.White.copy(alpha = 0.05f))
                .border(1.dp, Color.White.copy(alpha = 0.1f), RoundedCornerShape(50))
                .clickable { open = true }
                .padding(horizontal = 12.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(text, color = Brand.text, fontWeight = FontWeight.Bold, fontSize = 14.sp, maxLines = 1, modifier = Modifier.weight(1f))
            Icon(Icons.Filled.ExpandMore, null, tint = Brand.muted, modifier = Modifier.size(16.dp))
        }
        DropdownMenu(expanded = open, onDismissRequest = { open = false }, containerColor = Brand.raised) {
            options.forEach { (value, label) ->
                DropdownMenuItem(text = { Text(label, color = Brand.text) }, onClick = {
                    open = false
                    onPick(value)
                })
            }
        }
    }
}

@Composable
private fun TrustRing(profile: MakerProfile, size: Dp = 40.dp) {
    val share = profile.goodShare
    val color = when {
        share == null -> Brand.muted
        share >= 0.9 -> buyColor
        share >= 0.7 -> amber
        else -> sellColor
    }
    Box(Modifier.size(size), contentAlignment = Alignment.Center) {
        Canvas(Modifier.fillMaxSize()) {
            val w = 3.dp.toPx()
            val inset = w / 2
            val arcSize = Size(this.size.width - w, this.size.height - w)
            drawArc(Color.White.copy(alpha = 0.1f), 0f, 360f, false, Offset(inset, inset), arcSize, style = Stroke(w))
            if (share != null) drawArc(color, -90f, (share * 360).toFloat(), false, Offset(inset, inset), arcSize, style = Stroke(w, cap = StrokeCap.Round))
        }
        Text(
            share?.let { "${Math.round(it * 100)}" } ?: "new",
            color = Brand.text, fontSize = if (share == null) 9.sp else 11.sp, fontWeight = FontWeight.Black,
        )
    }
}

@Composable
private fun Tag(text: String, tint: Color) {
    Text(
        text, color = tint, fontSize = 11.sp, fontWeight = FontWeight.Bold,
        modifier = Modifier.clip(RoundedCornerShape(50)).background(tint.copy(alpha = 0.12f)).padding(horizontal = 9.dp, vertical = 4.dp),
    )
}

@Composable
private fun YouBadge() {
    Text(
        "YOU", color = Brand.ink, fontSize = 10.sp, fontWeight = FontWeight.Black,
        modifier = Modifier.clip(RoundedCornerShape(50)).background(Brand.lime).padding(horizontal = 7.dp, vertical = 3.dp),
    )
}

@Composable
private fun OfferRow(listing: OfferListing, egocUsd: Double, mine: Boolean, onOpen: () -> Unit) {
    val offer = listing.offer
    val symbol = MarketAssets.meta(offer.asset).symbol
    val tint = if (offer.side == MarketSide.SELL) buyColor else sellColor
    Row(
        Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(20.dp))
            .background(Brand.card)
            .border(1.dp, Color.White.copy(alpha = 0.08f), RoundedCornerShape(20.dp))
            .clickable(onClick = onOpen),
    ) {
        Box(Modifier.padding(vertical = 14.dp).width(4.dp).height(110.dp).clip(RoundedCornerShape(2.dp)).background(tint))
        Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                    Text(unitPriceText(offer, egocUsd), color = Brand.text, fontSize = 20.sp, fontWeight = FontWeight.Black)
                    Text("per $symbol · ${offer.price.marginLabel ?: "Fixed price"}", color = Brand.muted, fontSize = 11.sp, fontWeight = FontWeight.SemiBold)
                }
                if (mine) {
                    YouBadge()
                    Spacer(Modifier.width(8.dp))
                }
                TrustRing(listing.makerProfile)
            }
            Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                Text("${MarketAssets.number(offer.minMicro, offer.asset)} – ${MarketAssets.amount(offer.maxMicro, offer.asset)}", color = Brand.text, fontSize = 12.sp, fontWeight = FontWeight.SemiBold)
                Text(paymentWindowLabel(offer.paymentWindowSecs), color = Brand.text, fontSize = 12.sp, fontWeight = FontWeight.SemiBold)
            }
            Text("${shortAddress(offer.maker)} · ${listing.makerProfile.summary}", color = Brand.muted, fontSize = 12.sp)
            val tags = offer.methods.map { PaymentMethods.label(it) } + listOfNotNull(offer.country)
            if (tags.isNotEmpty()) {
                FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    tags.forEach { Tag(it, tint) }
                }
            }
        }
    }
}

@Composable
private fun OfferPlaceholder() {
    Column(
        Modifier.fillMaxWidth().clip(RoundedCornerShape(20.dp)).background(Brand.card.copy(alpha = 0.5f)).padding(18.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        Box(Modifier.width(120.dp).height(20.dp).clip(RoundedCornerShape(6.dp)).background(Color.White.copy(alpha = 0.06f)))
        Box(Modifier.width(200.dp).height(12.dp).clip(RoundedCornerShape(5.dp)).background(Color.White.copy(alpha = 0.06f)))
        Box(Modifier.width(160.dp).height(12.dp).clip(RoundedCornerShape(5.dp)).background(Color.White.copy(alpha = 0.06f)))
    }
}

@Composable
private fun SummaryRows(rows: List<Pair<String, String>>) {
    EgoCard {
        rows.forEach { (label, value) ->
            Row(Modifier.fillMaxWidth()) {
                Text(label, color = Brand.muted, style = MaterialTheme.typography.bodyMedium)
                Spacer(Modifier.weight(1f))
                Text(value, color = Brand.text, fontWeight = FontWeight.SemiBold, style = MaterialTheme.typography.bodyMedium)
            }
        }
    }
}

@Composable
fun TxHashCard(hash: String, model: AppModel) {
    val context = LocalContext.current
    EgoCard {
        SectionLabel("Transaction")
        SelectionContainer { Text(hash, color = Brand.text, fontFamily = Mono, fontSize = 12.sp) }
        TextButton(onClick = {
            model.stepOut()
            runCatching { context.startActivity(Intent(Intent.ACTION_VIEW, explorerTx(hash))) }
        }) { Text("View on EgoScan", color = Brand.lime) }
    }
}

@Composable
private fun OfferDetail(model: AppModel, listing: OfferListing, egocUsd: Double, mine: Boolean, onBack: () -> Unit) {
    val offer = listing.offer
    val profile = listing.makerProfile
    val meta = MarketAssets.meta(offer.asset)
    val buying = offer.side == MarketSide.SELL
    val tint = if (buying) buyColor else sellColor
    val scope = rememberCoroutineScope()
    var confirmClose by remember { mutableStateOf(false) }
    var closing by remember { mutableStateOf(false) }
    var closeProblem by remember { mutableStateOf<String?>(null) }
    var closedHash by remember { mutableStateOf<String?>(null) }
    BackHandler(onBack = onBack)
    Column(
        Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(16.dp),
    ) {
        BackTitle(if (buying) "Buy ${meta.symbol}" else "Sell ${meta.symbol}", onBack)
        Column(Modifier.fillMaxWidth().padding(vertical = 8.dp), horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Text(unitPriceText(offer, egocUsd), fontSize = 34.sp, fontWeight = FontWeight.Black, textAlign = TextAlign.Center,
                style = MaterialTheme.typography.headlineLarge.copy(brush = Brush.linearGradient(listOf(tint, amber))))
            Text("per ${meta.symbol} · ${offer.price.marginLabel ?: "Fixed price"}", color = Brand.muted, fontSize = 13.sp)
        }
        SummaryRows(
            listOf(
                "Limits" to "${MarketAssets.number(offer.minMicro, offer.asset)} – ${MarketAssets.amount(offer.maxMicro, offer.asset)}",
                "Pay within" to paymentWindowLabel(offer.paymentWindowSecs),
            ) + (if (meta.group != MarketAsset.Group.EGO) listOf("Escrow on" to meta.chain) else emptyList()) +
                (offer.country?.takeIf { it.isNotEmpty() }?.let { listOf("Country" to it) } ?: emptyList()),
        )
        EgoCard {
            SectionLabel("Payment methods")
            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                offer.methods.forEach { Tag(PaymentMethods.label(it), tint) }
            }
        }
        if (offer.terms.isNotEmpty()) {
            EgoCard {
                SectionLabel(if (buying) "Seller's terms" else "Buyer's terms")
                SelectionContainer { Text(offer.terms, color = Brand.text, style = MaterialTheme.typography.bodyMedium) }
            }
        }
        EgoCard {
            SectionLabel(if (buying) "Seller" else "Buyer")
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                TrustRing(profile, 48.dp)
                Column(verticalArrangement = Arrangement.spacedBy(3.dp)) {
                    Text(shortAddress(offer.maker), color = Brand.text, fontFamily = Mono, fontSize = 14.sp)
                    Text(profile.summary, color = Brand.muted, style = MaterialTheme.typography.bodyMedium)
                }
            }
            Row(horizontalArrangement = Arrangement.spacedBy(14.dp)) {
                Text("${profile.positive} good", color = Brand.mint, fontWeight = FontWeight.Bold)
                Text("${profile.neutral} neutral", color = Brand.muted, fontWeight = FontWeight.Bold)
                Text("${profile.negative} bad", color = Brand.danger, fontWeight = FontWeight.Bold)
            }
        }
        if (profile.disputesLost > 0) ProblemBanner("Lost ${profile.disputesLost} dispute${if (profile.disputesLost == 1L) "" else "s"}.")
        if (mine) {
            val hash = closedHash
            if (hash != null) {
                NoteCard("Closing the offer. It leaves the list once the network confirms it.")
                TxHashCard(hash, model)
            } else {
                closeProblem?.let { ProblemBanner(it) }
                if (closing) {
                    Box(Modifier.fillMaxWidth(), contentAlignment = Alignment.Center) { CircularProgressIndicator(color = Brand.danger) }
                } else {
                    SecondaryButton("Close offer", color = Brand.danger) { confirmClose = true }
                }
            }
        } else {
            NoteCard("To ${if (buying) "buy from" else "sell to"} this trader, open P2P Trade in Ego Desktop with the same wallet.")
        }
    }
    if (confirmClose) {
        AlertDialog(
            onDismissRequest = { confirmClose = false },
            title = { Text("Close this offer?") },
            text = { Text("It leaves P2P Trade. Trades already open on it carry on.") },
            confirmButton = {
                TextButton(onClick = {
                    confirmClose = false
                    closing = true
                    closeProblem = null
                    scope.launch {
                        try {
                            closedHash = model.marketOperation(MarketOps.CLOSE_OFFER, MarketOps.offerRef(offer.id))
                        } catch (e: Exception) {
                            closeProblem = model.message(e)
                        } finally {
                            closing = false
                        }
                    }
                }) { Text("Close offer", color = Brand.danger) }
            },
            dismissButton = { TextButton(onClick = { confirmClose = false }) { Text("Cancel", color = Brand.muted) } },
            containerColor = Brand.card,
            titleContentColor = Brand.text,
            textContentColor = Brand.muted,
        )
    }
}

private val windows: List<Long> = listOf(15L, 30, 60, 120, 180, 360, 720, 1_440).map { it * 60 }

@Composable
private fun PostOfferScreen(
    model: AppModel,
    state: AppModel.State,
    egocUsd: Double,
    startSide: MarketSide,
    fiat: String,
    onFiat: (String) -> Unit,
    onDone: () -> Unit,
) {
    val scope = rememberCoroutineScope()
    var side by remember { mutableStateOf(startSide) }
    var followMarket by remember { mutableStateOf(false) }
    var priceText by remember { mutableStateOf(if (egocUsd > 0 && fiat == "USD") String.format(java.util.Locale.ROOT, "%.4f", egocUsd) else "") }
    var marginText by remember { mutableStateOf("0") }
    var minText by remember { mutableStateOf("10") }
    var maxText by remember { mutableStateOf("1000") }
    var methods by remember { mutableStateOf<List<String>>(emptyList()) }
    var windowSecs by remember { mutableStateOf(3_600L) }
    var country by remember { mutableStateOf("") }
    var terms by remember { mutableStateOf("") }
    var busy by remember { mutableStateOf(false) }
    var problem by remember { mutableStateOf<String?>(null) }
    var postedHash by remember { mutableStateOf<String?>(null) }
    BackHandler(onBack = onDone)

    val tint = if (side == MarketSide.SELL) sellColor else buyColor
    val marginAllowed = fiat == "USD"
    val marginBps = marginText.replace(',', '.').toDoubleOrNull()?.let { Math.round(it * 100).toInt() }
    val priceMicro = priceText.replace(',', '.').toDoubleOrNull()?.takeIf { it > 0 && it.isFinite() }?.let { Math.round(it * 1_000_000) }
    val todayMicro = if (followMarket && marginAllowed) {
        if (marginBps == null || egocUsd <= 0) null else Math.round(egocUsd * 1_000_000 * (1 + marginBps / 10_000.0))
    } else {
        priceMicro
    }
    val place = country.trim().uppercase()
    val body = MarketOps.OfferBody(
        side = side, fiat = fiat,
        price = if (followMarket && marginAllowed) MarketPrice.MarginBps(marginBps ?: 0) else MarketPrice.Fixed(priceMicro ?: 0),
        minMicro = Amount.parse(minText) ?: 0, maxMicro = Amount.parse(maxText) ?: 0,
        methods = methods, country = place.ifEmpty { null }, terms = terms.trim(), paymentWindowSecs = windowSecs,
    )
    val issue = if (followMarket && marginAllowed && marginBps == null) "Set the margin, like 2 or -1.5." else MarketOps.problem(body, state.balance)

    Column(
        Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(16.dp),
    ) {
        BackTitle("Post an offer", onDone)
        val hash = postedHash
        if (hash != null) {
            Column(Modifier.fillMaxWidth().padding(vertical = 16.dp), horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Icon(Icons.Filled.CheckCircle, null, tint = Brand.mint, modifier = Modifier.size(64.dp))
                Text("Offer posted", color = Brand.text, fontSize = 22.sp, fontWeight = FontWeight.Black)
                Text(
                    "It shows on P2P Trade as soon as the network confirms it, usually within seconds, and stays listed for 30 days or until you close it.",
                    color = Brand.muted, textAlign = TextAlign.Center, style = MaterialTheme.typography.bodyMedium,
                )
            }
            TxHashCard(hash, model)
            PrimaryButton("Done", onClick = onDone)
            return@Column
        }
        Row(
            Modifier.fillMaxWidth().clip(RoundedCornerShape(50)).background(Brand.card).padding(4.dp),
            horizontalArrangement = Arrangement.spacedBy(4.dp),
        ) {
            listOf(MarketSide.SELL to "I sell EGOC", MarketSide.BUY to "I buy EGOC").forEach { (s, label) ->
                val on = side == s
                Box(
                    Modifier.weight(1f).height(40.dp).clip(RoundedCornerShape(50)).background(if (on) tint else Color.Transparent).clickable { side = s },
                    contentAlignment = Alignment.Center,
                ) { Text(label, color = if (on) Brand.ink else Brand.muted, fontWeight = FontWeight.Bold) }
            }
        }
        Text(
            if (side == MarketSide.SELL) "Buyers pay you in $fiat, and your EGOC waits in escrow until you confirm the payment."
            else "Sellers lock their EGOC in escrow and you pay them in $fiat; the coins come to you when they confirm.",
            color = Brand.muted, fontSize = 12.sp,
        )
        EgoCard {
            SectionLabel("Price per EGOC")
            PickerPill(fiat, Fiat.all.map { it.code to "${it.code} · ${it.name}" }) { onFiat(it) }
            if (marginAllowed) {
                Row(
                    Modifier.fillMaxWidth().clip(RoundedCornerShape(50)).background(Brand.raised).padding(3.dp),
                    horizontalArrangement = Arrangement.spacedBy(3.dp),
                ) {
                    listOf(false to "Fixed price", true to "Follow the market").forEach { (v, label) ->
                        Box(
                            Modifier.weight(1f).height(36.dp).clip(RoundedCornerShape(50)).background(if (followMarket == v) Brand.lime else Color.Transparent).clickable { followMarket = v },
                            contentAlignment = Alignment.Center,
                        ) { Text(label, color = if (followMarket == v) Brand.ink else Brand.muted, fontWeight = FontWeight.SemiBold, fontSize = 13.sp) }
                    }
                }
            }
            if (followMarket && marginAllowed) {
                EgoField(marginText, { marginText = it }, "% over the network price")
            } else {
                EgoField(priceText, { priceText = it }, "Price in $fiat", number = true)
            }
            if (egocUsd > 0) {
                Text(
                    "Network price now: ${Fiat.formatUnitPrice(usdMicro(egocUsd), "USD")}" +
                        if (followMarket && marginAllowed) " · yours today: ${todayMicro?.let { Fiat.formatUnitPrice(it, "USD") } ?: "—"}" else "",
                    color = Brand.muted, fontSize = 12.sp,
                )
            }
        }
        EgoCard {
            SectionLabel("Per trade")
            Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                EgoField(minText, { minText = it }, "Minimum EGOC", Modifier.weight(1f), number = true)
                EgoField(maxText, { maxText = it }, "Maximum EGOC", Modifier.weight(1f), number = true)
            }
            val have = state.balance
            if (side == MarketSide.SELL && have != null) {
                Text("You hold ${Amount.format(have)} EGOC. The maximum can't be more than that.", color = Brand.muted, fontSize = 12.sp)
            }
        }
        EgoCard {
            SectionLabel("Payment methods (${methods.size}/${MarketOps.MAX_METHODS})")
            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                PaymentMethods.all.forEach { m ->
                    val on = m.id in methods
                    Text(
                        m.label, color = if (on) Brand.text else Brand.muted, fontSize = 12.sp, fontWeight = FontWeight.Bold,
                        modifier = Modifier
                            .clip(RoundedCornerShape(50))
                            .background(if (on) tint.copy(alpha = 0.22f) else Color.White.copy(alpha = 0.05f))
                            .border(1.dp, if (on) tint else Color.White.copy(alpha = 0.12f), RoundedCornerShape(50))
                            .clickable {
                                methods = if (on) methods - m.id else if (methods.size < MarketOps.MAX_METHODS) methods + m.id else methods
                            }
                            .padding(horizontal = 12.dp, vertical = 7.dp),
                    )
                }
            }
        }
        EgoCard {
            SectionLabel("Time the buyer has to pay")
            PickerPill(paymentWindowLabel(windowSecs), windows.map { it to paymentWindowLabel(it) }) { windowSecs = it }
        }
        EgoCard {
            SectionLabel("Country (optional)")
            EgoField(country, { country = it.take(2) }, "e.g. DE")
        }
        EgoCard {
            SectionLabel("Terms (optional) · ${terms.toByteArray(Charsets.UTF_8).size}/${MarketOps.MAX_TERMS_BYTES}")
            EgoField(terms, { terms = it }, "Anything the other side should know", singleLine = false, minLines = 3)
        }
        NoteCard("P2P Trade is in beta, so start with small amounts. An arbiter chosen by the DAO settles disputes. Posting costs only the network fee; trades on it are opened and run from Ego Desktop for now.")
        (problem ?: issue)?.let { ProblemBanner(it) }
        if (busy) {
            Box(Modifier.fillMaxWidth().height(54.dp), contentAlignment = Alignment.Center) { CircularProgressIndicator(color = Brand.lime) }
        } else {
            PrimaryButton(if (side == MarketSide.SELL) "Post sell offer" else "Post buy offer", enabled = issue == null) {
                busy = true
                problem = null
                scope.launch {
                    try {
                        postedHash = model.marketOperation(MarketOps.POST_OFFER, body.json)
                    } catch (e: Exception) {
                        problem = model.message(e)
                    } finally {
                        busy = false
                    }
                }
            }
        }
    }
}
