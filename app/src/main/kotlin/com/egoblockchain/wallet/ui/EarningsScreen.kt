package com.egoblockchain.wallet.ui

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowRight
import androidx.compose.material.icons.filled.Bolt
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.egoblockchain.egokit.EarningsData
import com.egoblockchain.egokit.EgoNetwork
import com.egoblockchain.egokit.NodeEarnings
import com.egoblockchain.egokit.NodeWatch
import com.egoblockchain.egokit.RewardsSummary
import com.egoblockchain.wallet.AppModel
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import java.text.DateFormat
import java.text.NumberFormat
import java.util.Date
import java.util.Locale

private val cyan = Color(0.35f, 0.85f, 0.95f)
private val indigo = Color(0.45f, 0.50f, 1f)
private val purple = Color(0.70f, 0.45f, 1f)
private val blue = Color(0.30f, 0.60f, 1f)
private val green = Color(0.30f, 0.85f, 0.45f)
private val orange = Color(1f, 0.60f, 0.20f)

private fun egoc(uegoc: Double, digits: Int): String {
    val f = NumberFormat.getNumberInstance(Locale.US)
    f.minimumFractionDigits = digits
    f.maximumFractionDigits = digits
    return f.format(uegoc / 1_000_000)
}

private fun duration(secs: Long): String = when {
    secs < 60 -> "${secs}s"
    secs < 3_600 -> "${secs / 60}m ${secs % 60}s"
    else -> "${secs / 3_600}h ${(secs % 3_600) / 60}m"
}

@Composable
fun EarningsCard(model: AppModel, onOpen: () -> Unit) {
    var chain by remember { mutableStateOf<RewardsSummary?>(null) }
    LaunchedEffect(Unit) { chain = runCatching { model.rewards() }.getOrNull() }
    Row(
        Modifier.fillMaxWidth().clip(RoundedCornerShape(18.dp)).background(Brand.card).clickable(onClick = onOpen).padding(16.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Box(Modifier.size(36.dp).clip(RoundedCornerShape(10.dp)).background(Brand.mint.copy(alpha = 0.15f)), contentAlignment = Alignment.Center) {
            Icon(Icons.Filled.Bolt, null, tint = Brand.mint)
        }
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(3.dp)) {
            Text("Earnings", color = Brand.text, fontWeight = FontWeight.Bold)
            val c = chain
            Text(
                if (c != null) "${egoc(c.totalUegoc.toDouble(), 4)} EGOC all time · ${egoc(c.last24hUegoc.toDouble(), 4)} today" else "Rewards from your Ego Desktop",
                color = Brand.muted, fontSize = 12.sp,
            )
        }
        Icon(Icons.AutoMirrored.Filled.KeyboardArrowRight, null, tint = Brand.muted)
    }
}

@Composable
fun EarningsScreen(model: AppModel, onBack: () -> Unit) {
    var node by remember { mutableStateOf<NodeEarnings?>(null) }
    var nodeNote by remember { mutableStateOf<String?>(null) }
    var fetchedAt by remember { mutableLongStateOf(System.currentTimeMillis() / 1000) }
    var chain by remember { mutableStateOf<RewardsSummary?>(null) }
    var chainProblem by remember { mutableStateOf<String?>(null) }
    var loaded by remember { mutableStateOf(false) }
    var watch by remember { mutableStateOf<NodeWatch.Summary?>(null) }
    var now by remember { mutableLongStateOf(System.currentTimeMillis() / 1000) }

    LaunchedEffect(Unit) {
        while (true) {
            coroutineScope {
                val lookup = async { model.myNodeEarnings() }
                val paid = async { runCatching { model.rewards() } }
                val status = async { runCatching { model.nodeStatus() }.getOrNull() }
                when (val l = lookup.await()) {
                    is AppModel.NodeLookup.Found -> {
                        node = l.node
                        fetchedAt = System.currentTimeMillis() / 1000
                        nodeNote = null
                    }
                    AppModel.NodeLookup.NotFound -> {
                        node = null
                        nodeNote = null
                    }
                    is AppModel.NodeLookup.Unreachable -> if (node == null) nodeNote = l.why
                }
                paid.await().onSuccess {
                    chain = it
                    chainProblem = null
                }.onFailure { chainProblem = model.message(it) }
                loaded = true
                status.await()?.let { watch = it }
            }
            delay(30_000)
        }
    }
    LaunchedEffect(Unit) {
        while (true) {
            now = System.currentTimeMillis() / 1000
            delay(1_000)
        }
    }

    BackHandler(onBack = onBack)
    Column(
        Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(16.dp),
    ) {
        BackTitle("Earnings", onBack)
        watch?.takeIf { it.known }?.let { ComputerCard(model, it, node != null) }
        val n = node
        if (n != null) {
            val offset = n.now - fetchedAt
            val nodeNow = now + offset
            val until = n.earnings.rewardSuspendedUntil
            if (until != null && until > now) {
                ProblemBanner(
                    "Rewards suspended: storage reduction penalty. Your computer reduced its storage allocation, so all rewards are paused for 14 days. They resume on " +
                        DateFormat.getDateInstance(DateFormat.MEDIUM).format(Date(until * 1000)) + ".",
                )
            }
            Counters(n.earnings, nodeNow)
            Summary(n.earnings, nodeNow)
            Breakdown(n.earnings)
            NodeStatus(n, nodeNow, fetchedAt)
        } else if (loaded) {
            EgoCard {
                SectionLabel("Live numbers")
                Text(
                    if (nodeNote == null) "No Ego Desktop using this wallet is serving phones right now." else "Your Ego Desktop didn't answer.",
                    color = Brand.text, fontWeight = FontWeight.SemiBold,
                )
                nodeNote?.let { Text(it, color = Brand.muted, fontSize = 12.sp) }
                Text(
                    "The live rate, the reward breakdown and the node status come straight from your computer. Keep Ego Desktop open with this same recovery phrase, and use the same Wi-Fi or let phones reach it from the internet. What the chain has paid you is below either way.",
                    color = Brand.muted, fontSize = 12.sp,
                )
            }
        } else {
            EgoCard { Box(Modifier.fillMaxWidth(), contentAlignment = Alignment.Center) { CircularProgressIndicator(color = Brand.lime) } }
        }
        EgoCard {
            SectionLabel("Paid to this wallet")
            val c = chain
            when {
                c != null -> {
                    StatusLine("All time", "${egoc(c.totalUegoc.toDouble(), 4)} EGOC", Brand.text)
                    StatusLine("Last 24 hours", "${egoc(c.last24hUegoc.toDouble(), 4)} EGOC", Brand.text)
                    StatusLine("Last 7 days", "${egoc(c.last7dUegoc.toDouble(), 4)} EGOC", Brand.text)
                    StatusLine("Reward payments", "${c.count}", Brand.text)
                    c.lastAt?.let { StatusLine("Last payment", relativeTime(it), Brand.muted) }
                }
                chainProblem != null -> Text(chainProblem ?: "", color = Brand.danger, fontSize = 12.sp)
                else -> CircularProgressIndicator(color = Brand.lime, modifier = Modifier.size(20.dp), strokeWidth = 2.dp)
            }
            Text("Confirmed reward transactions on the chain, the same ones Ego Desktop adds up for All time.", color = Brand.muted, fontSize = 12.sp)
        }
        Spacer(Modifier.height(8.dp))
    }
}

@Composable
private fun ComputerCard(model: AppModel, w: NodeWatch.Summary, answered: Boolean) {
    val owner = remember { model.state.value.address }
    var alert by remember { mutableStateOf(model.alerts.nodeAlertOn(owner)) }
    val quiet = w.quietFor
    val nowSecs = System.currentTimeMillis() / 1000
    EgoCard {
        SectionLabel("Your computer")
        when {
            answered || w.online -> StatusLine("Status", "Online", Brand.mint)
            quiet == null -> StatusLine("Status", "Not heard from", Brand.muted)
            w.verdict == NodeWatch.Verdict.OFFLINE -> StatusLine("Status", "Offline, last seen ${relativeTime(nowSecs - quiet)}", Brand.danger)
            else -> StatusLine("Status", "Last seen ${relativeTime(nowSecs - quiet)}", Brand.warning)
        }
        w.version?.let { StatusLine("Version", it, Brand.text) }
        StatusLine("Blocks made, last 24 hours", "${w.blocks24h}", Brand.text)
        StatusLine("Blocks made, last 7 days", "${w.blocks7d}", Brand.text)
        val height = w.lastBlockHeight
        val ago = w.lastBlockAgo
        if (height != null && ago != null) StatusLine("Last block", "#$height, ${relativeTime(nowSecs - ago)}", Brand.muted)
        HorizontalDivider(color = Brand.line)
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text("Alert me when it goes offline", color = Brand.text, fontSize = 14.sp, modifier = Modifier.weight(1f))
            Switch(
                alert,
                {
                    alert = it
                    model.alerts.setNodeAlert(owner, it)
                },
                colors = SwitchDefaults.colors(checkedTrackColor = Brand.lime, checkedThumbColor = Brand.ink),
            )
        }
        Text("Your computer makes the blocks. This phone checks on it about every 15 minutes, and alerts after 30 minutes without a sign of it.", color = Brand.muted, fontSize = 12.sp)
    }
}

@Composable
private fun Counters(e: EarningsData, nodeNow: Long) {
    val elapsed = maxOf(0L, nodeNow - e.sessionStarted)
    EgoCard {
        CounterBlock("This session", egoc(elapsed.toDouble() * e.dailyRewards / 86_400, 6), "EGOC since app start", Brand.mint)
        HorizontalDivider(color = Brand.line)
        Row(Modifier.fillMaxWidth()) {
            CounterBlock("Per day", egoc(e.dailyRewards.toDouble(), 4), "EGOC / 24h at current rate", cyan, Modifier.weight(1f))
            CounterBlock("All time", egoc(e.totalEarned.toDouble(), 4), "EGOC settled, all sessions", indigo, Modifier.weight(1f))
        }
        Text("Session accrual is a live projection from your current rate. All time reflects rewards settled on chain and persists across restarts.", color = Brand.muted, fontSize = 12.sp)
    }
}

@Composable
private fun CounterBlock(label: String, value: String, caption: String, color: Color, modifier: Modifier = Modifier) {
    Column(modifier, verticalArrangement = Arrangement.spacedBy(4.dp)) {
        Text(label.uppercase(), color = Brand.muted, fontSize = 10.sp, fontWeight = FontWeight.Black, letterSpacing = 1.5.sp)
        Text(value, color = color, fontSize = 24.sp, fontWeight = FontWeight.Black, fontFamily = Mono)
        Text(caption.uppercase(), color = Brand.muted.copy(alpha = 0.7f), fontSize = 9.sp, fontWeight = FontWeight.Bold)
    }
}

@Composable
private fun Summary(e: EarningsData, nodeNow: Long) {
    val uptime = maxOf(0L, nodeNow - e.sessionStarted)
    Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
        Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            SummaryTile("Settlement rate", egoc(e.dailyRewards.toDouble(), 4), "EGOC / 24H", Brand.mint, Modifier.weight(1f))
            SummaryTile("Epoch target", egoc(e.epochRewards.toDouble(), 4), "EGOC / 7D", cyan, Modifier.weight(1f))
        }
        Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            SummaryTile("Pending payout", egoc(e.pendingRewards.toDouble(), 4), "UEGOC UNCONFIRMED", Brand.warning, Modifier.weight(1f))
            SummaryTile("Uptime this session", duration(uptime), "NODE ACTIVE", indigo, Modifier.weight(1f))
        }
    }
}

@Composable
private fun SummaryTile(label: String, value: String, unit: String, color: Color, modifier: Modifier) {
    EgoCard(modifier) {
        Text(label.uppercase(), color = Brand.muted, fontSize = 10.sp, fontWeight = FontWeight.Black)
        Text(value, color = color, fontSize = 18.sp, fontWeight = FontWeight.Black, fontFamily = Mono, maxLines = 1)
        Text(unit, color = Brand.muted.copy(alpha = 0.7f), fontSize = 9.sp, fontWeight = FontWeight.Bold)
    }
}

@Composable
private fun Breakdown(e: EarningsData) {
    val b = e.rewardBreakdown
    val total = maxOf(1L, b.storageRewards + b.consensusRewards + b.coverageRewards + b.retrievalRewards)
    val rows = listOf(
        Triple("Storage", b.storageRewards, blue) to "~$0.002/GB/day, paid in EGOC",
        Triple("Consensus", b.consensusRewards, purple) to "~$0.20/day, paid in EGOC",
        Triple("Coverage", b.coverageRewards, green) to (if (e.coverageOnline) "~$0.15/day, paid in EGOC" else "Offline: criteria not met"),
        Triple("Retrieval", b.retrievalRewards, orange) to "~$0.003/GB served, paid in EGOC",
    )
    EgoCard {
        Text("Potential reward breakdown", color = Brand.text, fontWeight = FontWeight.Bold)
        Text("Maximum rates at the current price. Amounts change as the EGOC price moves or the node pool depletes.", color = Brand.muted, fontSize = 12.sp)
        rows.forEach { (r, desc) ->
            val (label, value, color) = r
            val pct = Math.round(value.toDouble() / total * 100).toInt()
            Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                Row(verticalAlignment = Alignment.Bottom, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    Text(label, color = Brand.text, fontWeight = FontWeight.Medium, modifier = Modifier.weight(1f))
                    Text(egoc(value.toDouble(), 2), color = color, fontWeight = FontWeight.SemiBold)
                    Text("$pct%", color = Brand.muted, fontSize = 12.sp)
                }
                Text(desc, color = Brand.muted, fontSize = 11.sp)
                Box(Modifier.fillMaxWidth().height(6.dp).clip(RoundedCornerShape(50)).background(Brand.raised)) {
                    Box(Modifier.fillMaxWidth(pct / 100f).fillMaxHeight().clip(RoundedCornerShape(50)).background(color))
                }
            }
        }
    }
}

@Composable
private fun NodeStatus(n: NodeEarnings, nodeNow: Long, fetchedAt: Long) {
    val gb = n.storageAllocatedBytes / 1e9
    val uptime = maxOf(0L, nodeNow - n.earnings.sessionStarted)
    EgoCard {
        Text("Node status", color = Brand.text, fontWeight = FontWeight.Bold)
        StatusLine("App / Node", "Running", Brand.mint)
        StatusLine("Coverage beacon", if (n.earnings.coverageOnline) "Online" else "Offline", if (n.earnings.coverageOnline) Brand.mint else Brand.danger)
        StatusLine("Storage", if (gb > 0) String.format(Locale.US, "%.1f GB active", gb) else "Not configured", if (gb > 0) Brand.mint else Brand.warning)
        StatusLine("Compute sharing", if (n.computeEnabled) "Active" else "Off", if (n.computeEnabled) purple else Brand.muted)
        val compute = n.compute
        if (compute != null && compute.last24hUegoc > 0) StatusLine("Compute earned (24h)", "${egoc(compute.last24hUegoc.toDouble(), 4)} EGOC", purple)
        StatusLine("DRS score (${EgoNetwork.current.name.lowercase()})", String.format(Locale.US, "%.2f", n.drsScore), if (n.drsScore > 0) Brand.mint else Brand.muted)
        StatusLine("Validator", if (n.isValidator) "Yes" else "No", Brand.text)
        StatusLine("Session uptime", duration(uptime), Brand.text)
        Text(
            "From ${shortAddress(n.address)} · updated ${DateFormat.getTimeInstance(DateFormat.SHORT).format(Date(fetchedAt * 1000))}",
            color = Brand.muted, fontSize = 11.sp,
        )
    }
}

@Composable
private fun StatusLine(label: String, value: String, color: Color) {
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        Text(label, color = Brand.muted, fontSize = 14.sp, modifier = Modifier.weight(1f))
        Text(value, color = color, fontSize = 14.sp, fontWeight = FontWeight.Medium)
    }
}
