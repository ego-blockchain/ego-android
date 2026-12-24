@file:OptIn(ExperimentalMaterial3Api::class, ExperimentalFoundationApi::class)

package com.egoblockchain.wallet.ui

import android.content.Context
import android.content.Intent
import android.net.Uri
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.relocation.BringIntoViewRequester
import androidx.compose.foundation.relocation.bringIntoViewRequester
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.CallMade
import androidx.compose.material.icons.automirrored.filled.CallReceived
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowLeft
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowRight
import androidx.compose.material.icons.filled.AttachMoney
import androidx.compose.material.icons.filled.CardGiftcard
import androidx.compose.material.icons.filled.SwapHoriz
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.SegmentedButton
import androidx.compose.material3.SegmentedButtonDefaults
import androidx.compose.material3.SingleChoiceSegmentedButtonRow
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.egoblockchain.egokit.Activity
import com.egoblockchain.egokit.ActivityDirection
import com.egoblockchain.egokit.Amount
import com.egoblockchain.egokit.EGUSD
import com.egoblockchain.egokit.HistoryItem
import com.egoblockchain.egokit.direction
import com.egoblockchain.egokit.isNetworkRecord
import com.egoblockchain.egokit.isReward
import com.egoblockchain.wallet.AppModel
import kotlinx.coroutines.launch
import java.text.DateFormat
import java.util.Date

private enum class ActivityFilter(val key: String, val title: String, val empty: String) {
    ALL("all", "All", "No transactions yet."),
    SENT("sent", "Sent", "Nothing sent yet."),
    RECEIVED("received", "Received", "Nothing received yet."),
    REWARDS("rewards", "Rewards", "No rewards yet. Running Ego Desktop earns them.");

    val kind: String? get() = if (this == ALL) null else key

    fun includes(item: HistoryItem, me: String): Boolean = when (this) {
        ALL -> !item.isNetworkRecord
        SENT -> item.direction(me) == ActivityDirection.SENT
        RECEIVED -> item.direction(me) == ActivityDirection.RECEIVED
        REWARDS -> item.direction(me) == ActivityDirection.REWARD
    }
}

private val activityPageSizes = listOf(5, 10, 50)

private class ActivityKind(item: HistoryItem, me: String) {
    val title: String
    val counterparty: String?
    val amount: String
    val incoming: Boolean
    val icon: ImageVector

    init {
        val inbound = item.to == me && item.from != me
        when {
            item.txType == "credits_mint" -> {
                val credits = EGUSD.credits(item.amount, Activity.memoNumber(item.memo, "credits_mint:") ?: 0L)
                title = "Converted to EGUSD"
                counterparty = if (credits > 0) "Got ${EGUSD.format(credits)}" else null
                amount = "−" + Amount.format(item.amount, 4)
                incoming = false
                icon = Icons.Filled.SwapHoriz
            }
            item.txType == "credits_pay" -> {
                val credits = Activity.memoNumber(item.memo, "credits_pay:") ?: 0L
                title = if (inbound) "Received EGUSD" else "Paid EGUSD"
                counterparty = if (inbound) "From ${shortAddress(item.from)}" else "To ${shortAddress(item.to)}"
                amount = (if (inbound) "+" else "−") + EGUSD.format(credits)
                incoming = inbound
                icon = Icons.Filled.AttachMoney
            }
            item.isReward(me) -> {
                title = Activity.rewardTitle(item.txType)
                counterparty = "From the Ego network"
                amount = "+" + Amount.format(item.amount, 4)
                incoming = true
                icon = Icons.Filled.CardGiftcard
            }
            else -> {
                title = if (inbound) "Received" else "Sent"
                counterparty = if (inbound) "From ${shortAddress(item.from)}" else "To ${shortAddress(item.to)}"
                amount = (if (inbound) "+" else "−") + Amount.format(item.amount, 4)
                incoming = inbound
                icon = if (inbound) Icons.AutoMirrored.Filled.CallReceived else Icons.AutoMirrored.Filled.CallMade
            }
        }
    }
}

private fun egoScan(vararg query: Pair<String, String>): Uri {
    val b = Uri.parse("https://egoblockchain.com/egoscan").buildUpon()
    for ((k, v) in query) b.appendQueryParameter(k, v)
    return b.build()
}

private fun scanTx(hash: String, height: Long?): Uri =
    if (height != null) egoScan("tx" to hash, "h" to height.toString()) else egoScan("tx" to hash)

private fun scanAddress(address: String): Uri? = if (address.startsWith("ego")) egoScan("address" to address) else null

@Composable
private fun SegmentRow(options: List<String>, selected: Int, modifier: Modifier = Modifier, onPick: (Int) -> Unit) {
    SingleChoiceSegmentedButtonRow(modifier) {
        options.forEachIndexed { i, label ->
            SegmentedButton(
                selected = i == selected,
                onClick = { onPick(i) },
                shape = SegmentedButtonDefaults.itemShape(i, options.size),
                icon = {},
                colors = SegmentedButtonDefaults.colors(
                    activeContainerColor = Brand.lime,
                    activeContentColor = Brand.ink,
                    inactiveContainerColor = Brand.raised,
                    inactiveContentColor = Brand.text,
                ),
            ) { Text(label, fontSize = 12.sp, maxLines = 1) }
        }
    }
}

@Composable
fun ActivitySection(model: AppModel, state: AppModel.State) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val prefs = remember { context.getSharedPreferences("ego.activity", Context.MODE_PRIVATE) }
    var pageSize by remember { mutableIntStateOf(prefs.getInt("pageSize", 10).takeIf { it in activityPageSizes } ?: 10) }
    var filter by remember { mutableStateOf(ActivityFilter.entries.firstOrNull { it.key == prefs.getString("filter", "all") } ?: ActivityFilter.ALL) }
    var page by remember { mutableIntStateOf(0) }
    var loadingOlder by remember { mutableStateOf(false) }
    var selected by remember { mutableStateOf<HistoryItem?>(null) }
    var fetched by remember { mutableStateOf<List<HistoryItem>>(emptyList()) }
    var fetchedLimit by remember { mutableIntStateOf(AppModel.HISTORY_STEP) }
    var fetching by remember { mutableStateOf(false) }
    var followTab by remember { mutableStateOf(false) }
    val end = remember { BringIntoViewRequester() }
    val me = state.address

    val items = remember(state.history, fetched, filter, me) {
        val seen = HashSet<String>()
        val source = if (filter == ActivityFilter.ALL) state.history else state.history + fetched
        source.filter { filter.includes(it, me) && seen.add(it.hash) }.sortedByDescending { it.timestamp }
    }
    val mayHaveOlder = if (filter == ActivityFilter.ALL) state.mayHaveOlderHistory
        else fetched.size >= fetchedLimit && fetchedLimit < AppModel.HISTORY_MAX
    val pageCount = maxOf(1, (items.size + pageSize - 1) / pageSize)
    val current = minOf(page, pageCount - 1)
    val start = minOf(current * pageSize, items.size)
    val shown = items.subList(start, minOf(start + pageSize, items.size))
    val hasOlder = current + 1 < pageCount || mayHaveOlder

    fun count(s: AppModel.State): Int {
        val seen = HashSet<String>()
        val source = if (filter == ActivityFilter.ALL) s.history else s.history + fetched
        return source.count { filter.includes(it, me) && seen.add(it.hash) }
    }

    suspend fun fetch() {
        val kind = filter.kind
        if (kind == null) {
            fetched = emptyList()
            return
        }
        if (fetched.isEmpty()) model.savedHistory(kind)?.let { fetched = it }
        fetching = true
        try {
            val list = runCatching { model.history(kind, fetchedLimit) }.getOrNull()
            if (list != null && filter.kind == kind) fetched = list
        } finally {
            fetching = false
        }
        if (followTab) {
            followTab = false
            end.bringIntoView()
        }
    }

    fun older() {
        if (current + 1 < pageCount) {
            page = current + 1
            return
        }
        scope.launch {
            loadingOlder = true
            try {
                if (filter == ActivityFilter.ALL) {
                    model.loadOlderHistory()
                } else {
                    fetchedLimit = minOf(fetchedLimit + AppModel.HISTORY_STEP, AppModel.HISTORY_MAX)
                    fetch()
                }
            } finally {
                loadingOlder = false
            }
            if (count(model.state.value) > (current + 1) * pageSize) page = current + 1
        }
    }

    LaunchedEffect(filter, state.updatedAt) { fetch() }
    LaunchedEffect(pageCount) { if (page > pageCount - 1) page = pageCount - 1 }

    Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            Box(Modifier.weight(1f)) { SectionLabel("Activity") }
            SegmentRow(activityPageSizes.map { it.toString() }, activityPageSizes.indexOf(pageSize), Modifier.width(150.dp)) { i ->
                pageSize = activityPageSizes[i]
                prefs.edit().putInt("pageSize", pageSize).apply()
                page = 0
            }
        }
        SegmentRow(ActivityFilter.entries.map { it.title }, filter.ordinal, Modifier.fillMaxWidth()) { i ->
            val picked = ActivityFilter.entries[i]
            if (picked == filter) return@SegmentRow
            filter = picked
            prefs.edit().putString("filter", picked.key).apply()
            page = 0
            fetched = emptyList()
            fetchedLimit = AppModel.HISTORY_STEP
            followTab = picked.kind != null
            scope.launch { end.bringIntoView() }
        }
        if (items.isEmpty()) {
            EgoCard {
                Text(
                    if (state.refreshing || loadingOlder || fetching) "Loading…" else filter.empty,
                    color = Brand.muted, fontSize = 14.sp,
                )
            }
        } else {
            Column(
                Modifier.fillMaxWidth().clip(RoundedCornerShape(18.dp)).background(Brand.card).padding(horizontal = 14.dp),
            ) {
                shown.forEachIndexed { i, item ->
                    ActivityLine(item, me) { selected = item }
                    if (i != shown.lastIndex) HorizontalDivider(color = Brand.line)
                }
            }
        }
        if (current > 0 || (hasOlder && !(items.isEmpty() && filter == ActivityFilter.ALL))) {
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                TextButton(onClick = { page = current - 1 }, enabled = current > 0) {
                    Icon(Icons.AutoMirrored.Filled.KeyboardArrowLeft, null, tint = if (current > 0) Brand.lime else Brand.muted)
                    Text("Newer", color = if (current > 0) Brand.lime else Brand.muted, fontWeight = FontWeight.SemiBold)
                }
                Text(
                    if (shown.isEmpty()) "None loaded" else "${start + 1}–${start + shown.size} of ${items.size}${if (mayHaveOlder) "+" else ""}",
                    color = Brand.muted, fontSize = 12.sp, modifier = Modifier.weight(1f), textAlign = androidx.compose.ui.text.style.TextAlign.Center,
                )
                if (loadingOlder) {
                    Box(Modifier.padding(horizontal = 20.dp)) { CircularProgressIndicator(Modifier.size(18.dp), color = Brand.lime, strokeWidth = 2.dp) }
                } else {
                    TextButton(onClick = { older() }, enabled = hasOlder) {
                        Text("Older", color = if (hasOlder) Brand.lime else Brand.muted, fontWeight = FontWeight.SemiBold)
                        Icon(Icons.AutoMirrored.Filled.KeyboardArrowRight, null, tint = if (hasOlder) Brand.lime else Brand.muted)
                    }
                }
            }
        }
        Spacer(Modifier.height(1.dp).bringIntoViewRequester(end))
    }

    selected?.let { item ->
        ModalBottomSheet(
            onDismissRequest = { selected = null },
            sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true),
            containerColor = Brand.ink,
        ) {
            TransactionDetail(model, item, me) { selected = null }
        }
    }
}

@Composable
private fun ActivityLine(item: HistoryItem, me: String, onOpen: () -> Unit) {
    val kind = ActivityKind(item, me)
    val tint = if (kind.incoming) Brand.mint else Brand.lime
    Row(
        Modifier.fillMaxWidth().clickable(onClick = onOpen).padding(vertical = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(Modifier.size(34.dp).clip(CircleShape).background(tint.copy(alpha = 0.15f)), contentAlignment = Alignment.Center) {
            Icon(kind.icon, null, tint = tint, modifier = Modifier.size(16.dp))
        }
        Spacer(Modifier.width(12.dp))
        Column(Modifier.weight(1f)) {
            Text(kind.title, color = Brand.text, fontWeight = FontWeight.SemiBold, fontSize = 14.sp, maxLines = 1)
            kind.counterparty?.let { Text(it, color = Brand.muted, fontSize = 12.sp, maxLines = 1) }
        }
        Column(horizontalAlignment = Alignment.End) {
            Text(kind.amount, color = if (kind.incoming) Brand.mint else Brand.text, fontWeight = FontWeight.SemiBold, fontSize = 14.sp)
            Text(
                if (item.blockHeight == null) "Pending" else relativeTime(item.timestamp),
                color = if (item.blockHeight == null) Brand.warning else Brand.muted, fontSize = 12.sp,
            )
        }
        Icon(Icons.AutoMirrored.Filled.KeyboardArrowRight, null, tint = Brand.muted.copy(alpha = 0.6f), modifier = Modifier.size(18.dp))
    }
}

@Composable
private fun TransactionDetail(model: AppModel, item: HistoryItem, me: String, onDone: () -> Unit) {
    val context = LocalContext.current
    val kind = ActivityKind(item, me)
    val tint = if (kind.incoming) Brand.mint else Brand.lime
    var check by remember(item.hash) { mutableStateOf<AppModel.BlockCheck?>(null) }
    var copied by remember { mutableStateOf<String?>(null) }
    LaunchedEffect(item.hash) { check = model.blockCheck(item) }

    val height = item.blockHeight
    val checkText = when (val c = check) {
        null -> if (height == null) "Pending" else "In block ${"%,d".format(height)}, checking with a second Ego Desktop"
        AppModel.BlockCheck.Pending -> "Pending"
        is AppModel.BlockCheck.Confirmed -> "Confirmed in block ${"%,d".format(c.height)}"
        is AppModel.BlockCheck.OneSource -> "In block ${"%,d".format(c.height)}, so far seen by one Ego Desktop only"
    }
    val checkTint: Color = when (check) {
        is AppModel.BlockCheck.Confirmed -> Brand.mint
        null -> if (height != null) Brand.muted else Brand.warning
        else -> Brand.warning
    }

    fun open(uri: Uri) {
        model.stepOut()
        runCatching { context.startActivity(Intent(Intent.ACTION_VIEW, uri)) }
    }

    Column(
        Modifier.fillMaxWidth().verticalScroll(rememberScrollState()).padding(horizontal = 20.dp).navigationBarsPadding(),
        verticalArrangement = Arrangement.spacedBy(12.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Box(Modifier.size(56.dp).clip(CircleShape).background(tint.copy(alpha = 0.15f)), contentAlignment = Alignment.Center) {
            Icon(kind.icon, null, tint = tint, modifier = Modifier.size(26.dp))
        }
        Text(kind.amount + (if (item.txType == "credits_pay") "" else " EGOC"), color = Brand.text, fontSize = 26.sp, fontWeight = FontWeight.ExtraBold)
        Text(kind.title, color = Brand.muted, fontSize = 14.sp)
        if (item.txType == "credits_mint") kind.counterparty?.let { Text(it, color = Brand.muted, fontSize = 12.sp) }
        Row(
            Modifier
                .clip(RoundedCornerShape(50))
                .background(checkTint.copy(alpha = 0.12f))
                .clickable(enabled = height != null) { height?.let { open(egoScan("block" to it.toString())) } }
                .padding(horizontal = 14.dp, vertical = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Box(Modifier.size(8.dp).clip(CircleShape).background(checkTint))
            Spacer(Modifier.width(8.dp))
            Text(checkText, color = checkTint, fontSize = 13.sp, fontWeight = FontWeight.SemiBold)
        }
        EgoCard(Modifier.fillMaxWidth()) {
            DetailLine("Date", DateFormat.getDateTimeInstance(DateFormat.MEDIUM, DateFormat.MEDIUM).format(Date(item.timestamp * 1000)))
            item.feeUegoc?.let { DetailLine("Network fee", "${Amount.format(it)} EGOC") }
            val memo = item.memo
            if (!memo.isNullOrEmpty() && item.txType != "credits_mint" && item.txType != "credits_pay") DetailLine("Memo", memo)
        }
        for ((label, value, link) in listOf(
            Triple("From", item.from, scanAddress(item.from)),
            Triple("To", item.to, scanAddress(item.to)),
            Triple("Transaction", item.hash, scanTx(item.hash, height)),
        )) {
            val mine = label != "Transaction" && value == me
            EgoCard(Modifier.fillMaxWidth()) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(label + if (mine) " (you)" else "", color = Brand.muted, fontSize = 12.sp, modifier = Modifier.weight(1f))
                    if (link != null) {
                        Text("Open", color = Brand.lime, fontSize = 12.sp, fontWeight = FontWeight.SemiBold, modifier = Modifier.clickable { open(link) }.padding(6.dp))
                    }
                    Text(
                        if (copied == label) "Copied" else "Copy",
                        color = Brand.lime, fontSize = 12.sp, fontWeight = FontWeight.SemiBold,
                        modifier = Modifier.clickable {
                            copyText(context, label, value)
                            copied = label
                        }.padding(6.dp),
                    )
                }
                Text(value.ifEmpty { "—" }, color = Brand.text, fontSize = 13.sp, fontFamily = Mono)
            }
        }
        PrimaryButton("Done", Modifier.fillMaxWidth(), onClick = onDone)
        Spacer(Modifier.height(12.dp))
    }
}

@Composable
private fun DetailLine(label: String, value: String) {
    Row(Modifier.fillMaxWidth().padding(vertical = 2.dp)) {
        Text(label, color = Brand.muted, fontSize = 13.sp, modifier = Modifier.weight(1f))
        Text(value, color = Brand.text, fontSize = 13.sp, fontWeight = FontWeight.SemiBold, textAlign = androidx.compose.ui.text.style.TextAlign.End, modifier = Modifier.weight(1.4f))
    }
}
