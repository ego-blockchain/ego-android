@file:OptIn(ExperimentalLayoutApi::class)

package com.egoblockchain.wallet.ui

import android.text.format.DateUtils
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.ExperimentalLayoutApi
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
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowRight
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.EmojiEvents
import androidx.compose.material.icons.filled.Lock
import androidx.compose.material.icons.filled.PanTool
import androidx.compose.material.icons.filled.RadioButtonChecked
import androidx.compose.material.icons.filled.RadioButtonUnchecked
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.egoblockchain.egokit.Amount
import com.egoblockchain.egokit.Dao
import com.egoblockchain.egokit.Holds
import com.egoblockchain.egokit.Staking
import com.egoblockchain.wallet.AppModel
import com.egoblockchain.wallet.ExplorerSecurity
import com.egoblockchain.wallet.appealHold
import com.egoblockchain.wallet.createProposal
import com.egoblockchain.wallet.daoBanStatus
import com.egoblockchain.wallet.daoLimits
import com.egoblockchain.wallet.daoProposal
import com.egoblockchain.wallet.daoProposals
import com.egoblockchain.wallet.holdsStatus
import com.egoblockchain.wallet.knowledgeVote
import com.egoblockchain.wallet.openReturnVote
import com.egoblockchain.wallet.reportProposer
import com.egoblockchain.wallet.sendDueDaoReveals
import com.egoblockchain.wallet.stake
import com.egoblockchain.wallet.stakeVote
import com.egoblockchain.wallet.stakingStatus
import com.egoblockchain.wallet.unstake
import com.egoblockchain.wallet.voteOnHold
import com.egoblockchain.wallet.withdrawProposal
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.launch
import java.text.DateFormat
import java.text.NumberFormat
import java.util.Date

private val sky = Color(0.38f, 0.72f, 1f)
private val violet = Color(0.66f, 0.55f, 1f)

private fun dateTime(ts: Long): String = DateFormat.getDateTimeInstance(DateFormat.MEDIUM, DateFormat.SHORT).format(Date(ts * 1000))
private fun dateOnly(ts: Long): String = DateFormat.getDateInstance(DateFormat.MEDIUM).format(Date(ts * 1000))
private fun percent(v: Double, maxDigits: Int = 0): String =
    NumberFormat.getPercentInstance().apply { maximumFractionDigits = maxDigits; minimumFractionDigits = 0 }.format(v)
private fun rate(apr: Double): String = NumberFormat.getNumberInstance().apply { maximumFractionDigits = 2 }.format(apr) + "% a year"
private fun short(a: String) = ExplorerSecurity.short(a)
private fun titled(s: String) = s.replace('_', ' ').split(' ').joinToString(" ") { w -> w.replaceFirstChar { it.uppercase() } }

@Composable
private fun Chip(text: String, tint: Color) {
    Text(
        text, color = tint, fontSize = 11.sp, fontWeight = FontWeight.Bold,
        modifier = Modifier.clip(RoundedCornerShape(50)).background(tint.copy(alpha = 0.14f)).padding(horizontal = 8.dp, vertical = 4.dp),
    )
}

@Composable
private fun StatTile(label: String, value: String, modifier: Modifier = Modifier) {
    Column(
        modifier.clip(RoundedCornerShape(14.dp)).background(Color.White.copy(alpha = 0.05f)).padding(12.dp),
        verticalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        Text(label, color = Brand.muted, fontSize = 11.sp, fontWeight = FontWeight.Bold)
        Text(value, color = Brand.text, fontWeight = FontWeight.Black, maxLines = 1)
    }
}

@Composable
private fun Page(title: String, subtitle: String?, onBack: () -> Unit, content: @Composable ColumnScope.() -> Unit) {
    BackHandler(onBack = onBack)
    Column(
        Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(16.dp),
    ) {
        BackTitle(title, onBack)
        if (subtitle != null) Text(subtitle, color = Brand.muted, style = MaterialTheme.typography.bodyMedium)
        content()
    }
}

@Composable
private fun Loading() {
    Box(Modifier.fillMaxWidth().padding(top = 40.dp), contentAlignment = Alignment.Center) { CircularProgressIndicator(color = Brand.lime) }
}

@Composable
private fun Confirm(title: String, text: String?, action: String, onConfirm: () -> Unit, onDismiss: () -> Unit) {
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(title) },
        text = text?.let { { Text(it) } },
        confirmButton = { TextButton(onClick = { onDismiss(); onConfirm() }) { Text(action, color = Brand.danger) } },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Cancel", color = Brand.muted) } },
        containerColor = Brand.card,
        titleContentColor = Brand.text,
        textContentColor = Brand.muted,
    )
}

private class Runner {
    var busy by mutableStateOf(false)
    var note by mutableStateOf<String?>(null)
    var problem by mutableStateOf<String?>(null)
}

private suspend fun Runner.run(model: AppModel, success: String, reload: suspend () -> Unit, work: suspend () -> Unit) {
    busy = true
    try {
        work()
        note = success
        problem = null
        reload()
    } catch (e: Exception) {
        note = null
        problem = model.message(e)
    } finally {
        busy = false
    }
}

@Composable
fun GovernanceScreen(model: AppModel, onOpen: (String) -> Unit, onBack: () -> Unit) {
    var proposals by remember { mutableStateOf<List<Dao.Proposal>?>(null) }
    var limits by remember { mutableStateOf<Dao.Limits?>(null) }
    var showActive by remember { mutableStateOf(true) }
    var creating by remember { mutableStateOf(false) }
    var opened by remember { mutableStateOf<String?>(null) }
    val r = remember { Runner() }
    val scope = rememberCoroutineScope()
    val me = model.walletKey?.address ?: ""

    suspend fun load() {
        if (model.sendDueDaoReveals() > 0) r.note = "Voting ended on a proposal, so this phone revealed your hidden answers."
        try {
            coroutineScope {
                val list = async { model.daoProposals() }
                val l = async { model.daoLimits() }
                proposals = list.await()
                limits = l.await()
            }
            r.problem = null
        } catch (e: Exception) {
            r.problem = model.message(e)
        }
    }

    LaunchedEffect(Unit) { load() }

    val lim = limits
    if (creating && lim != null) {
        NewProposalScreen(model, lim, onDone = { id ->
            creating = false
            r.note = "Proposal sent. It appears here once the next block includes it ($id)."
            scope.launch { load() }
        }) { creating = false }
        return
    }
    opened?.let { id ->
        ProposalScreen(model, id) {
            opened = null
            scope.launch { load() }
        }
        return
    }

    Page("Governance", "Holders decide what changes in Ego", onBack) {
        r.note?.let { NoteCard(it) }
        r.problem?.let { ProblemBanner(it) }
        Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            Shortcut("Staking", Icons.Filled.Lock, Modifier.weight(1f)) { onOpen("staking") }
            Shortcut("Theft holds", Icons.Filled.PanTool, Modifier.weight(1f)) { onOpen("holds") }
        }
        if (lim != null && !lim.active) ProblemBanner("DAO voting isn't on the chain yet.")
        if (lim != null && lim.active) {
            val off = lim.left == 0 || lim.banned
            Row(
                Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(22.dp))
                    .background(Brand.card)
                    .border(1.dp, Brand.lime.copy(alpha = 0.35f), RoundedCornerShape(22.dp))
                    .clickable(enabled = !off) { creating = true }
                    .padding(16.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(14.dp),
            ) {
                Box(Modifier.size(46.dp).clip(RoundedCornerShape(14.dp)).background(Brand.lime.copy(alpha = if (off) 0.4f else 1f)), contentAlignment = Alignment.Center) {
                    Icon(Icons.Filled.Add, null, tint = Brand.ink)
                }
                Column {
                    Text("New proposal", color = Brand.text.copy(alpha = if (off) 0.5f else 1f), fontWeight = FontWeight.Bold)
                    Text(
                        if (lim.banned) "Staked holders reported this wallet, so it can't propose for now." else "${lim.left} of ${lim.max} left this month",
                        color = if (lim.banned) Brand.warning else Brand.muted, fontSize = 12.sp,
                    )
                }
            }
        }
        Segments(listOf(true to "Open", false to "Ended"), showActive) { showActive = it }
        val shown = (proposals ?: emptyList()).filter { if (showActive) it.isActive else !it.isActive }
        if (proposals == null && r.problem == null) {
            Loading()
        } else if (shown.isEmpty()) {
            Text(
                if (showActive) "No open proposals right now." else "No ended proposals yet.",
                color = Brand.muted, modifier = Modifier.fillMaxWidth().padding(vertical = 30.dp), textAlign = androidx.compose.ui.text.style.TextAlign.Center,
            )
        }
        shown.forEach { p -> ProposalRow(p, p.creator == me) { opened = p.id } }
        NoteCard("A stake vote counts your staked EGOC. A knowledge vote counts how well you answer the proposal's questions; your answers stay hidden until voting ends, and this phone reveals them for you.")
    }
}

@Composable
private fun Shortcut(title: String, icon: ImageVector, modifier: Modifier, onClick: () -> Unit) {
    Row(
        modifier
            .clip(RoundedCornerShape(18.dp))
            .background(Brand.card)
            .border(1.dp, Color.White.copy(alpha = 0.1f), RoundedCornerShape(18.dp))
            .clickable(onClick = onClick)
            .padding(14.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        Icon(icon, null, tint = Brand.lime, modifier = Modifier.size(18.dp))
        Text(title, color = Brand.text, fontWeight = FontWeight.Bold, fontSize = 14.sp, modifier = Modifier.weight(1f))
        Icon(Icons.AutoMirrored.Filled.KeyboardArrowRight, null, tint = Brand.muted, modifier = Modifier.size(16.dp))
    }
}

@Composable
private fun <T> Segments(options: List<Pair<T, String>>, selected: T, onPick: (T) -> Unit) {
    Row(Modifier.fillMaxWidth().clip(RoundedCornerShape(50)).background(Brand.card).padding(3.dp), horizontalArrangement = Arrangement.spacedBy(3.dp)) {
        options.forEach { (v, label) ->
            val on = v == selected
            Box(
                Modifier.weight(1f).height(38.dp).clip(RoundedCornerShape(50)).background(if (on) Brand.lime else Color.Transparent).clickable { onPick(v) },
                contentAlignment = Alignment.Center,
            ) { Text(label, color = if (on) Brand.ink else Brand.muted, fontWeight = FontWeight.Bold) }
        }
    }
}

@Composable
private fun ProposalRow(p: Dao.Proposal, mine: Boolean, onOpen: () -> Unit) {
    Column(
        Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(22.dp))
            .background(Brand.card)
            .border(1.dp, Color.White.copy(alpha = 0.1f), RoundedCornerShape(22.dp))
            .clickable(onClick = onOpen)
            .padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            Chip(p.kindLabel, sky)
            if (p.hasKnowledgeTest) Chip("Knowledge test", violet)
            if (mine) Chip("Yours", Brand.warning)
            Spacer(Modifier.weight(1f))
            if (p.hasVoted) Text("Voted", color = Brand.lime, fontSize = 12.sp, fontWeight = FontWeight.Bold)
        }
        Text(p.title, color = Brand.text, fontWeight = FontWeight.Bold, maxLines = 2)
        Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            Text(
                if (p.isActive) "Ends ${DateUtils.getRelativeTimeSpanString(p.endsAt * 1000)}" else titled(p.status),
                color = Brand.muted, fontSize = 12.sp,
            )
            Text("${p.stakeVoteCount + p.knowledgeVoteCount} votes", color = Brand.muted, fontSize = 12.sp)
        }
    }
}

@Composable
private fun Choice(text: String, on: Boolean, compact: Boolean = false, onPick: () -> Unit) {
    Row(
        Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(14.dp))
            .background((if (on) Brand.lime else Color.White).copy(alpha = if (on) 0.1f else 0.04f))
            .border(1.dp, if (on) Brand.lime.copy(alpha = 0.6f) else Color.White.copy(alpha = 0.08f), RoundedCornerShape(14.dp))
            .clickable(onClick = onPick)
            .padding(horizontal = 14.dp, vertical = if (compact) 10.dp else 14.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Icon(if (on) Icons.Filled.RadioButtonChecked else Icons.Filled.RadioButtonUnchecked, null, tint = if (on) Brand.lime else Brand.muted, modifier = Modifier.size(if (compact) 16.dp else 20.dp))
        Text(text, color = Brand.text, fontSize = if (compact) 13.sp else 15.sp, fontWeight = if (compact) FontWeight.Normal else FontWeight.SemiBold)
    }
}

@Composable
private fun ProposalScreen(model: AppModel, id: String, onBack: () -> Unit) {
    var detail by remember { mutableStateOf<Dao.Detail?>(null) }
    var ban by remember { mutableStateOf<Dao.BanStatus?>(null) }
    var option by remember { mutableStateOf<Int?>(null) }
    val answers = remember { mutableStateListOf<Int?>() }
    var confirmReport by remember { mutableStateOf(false) }
    var confirmWithdraw by remember { mutableStateOf(false) }
    val r = remember { Runner() }
    val scope = rememberCoroutineScope()
    val me = model.walletKey?.address ?: ""

    suspend fun load() {
        try {
            val d = model.daoProposal(id)
            detail = d
            if (d.proposal.creator != me) ban = runCatching { model.daoBanStatus(d.proposal.creator) }.getOrNull()
            r.problem = null
        } catch (e: Exception) {
            r.problem = model.message(e)
        }
    }
    LaunchedEffect(id) { load() }

    Page("Proposal", null, onBack) {
        r.note?.let { NoteCard(it) }
        r.problem?.let { ProblemBanner(it) }
        val p = detail?.proposal
        if (p == null) {
            if (r.problem == null) Loading()
            return@Page
        }
        EgoCard {
            FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                Chip(p.kindLabel, sky)
                Chip(if (p.isActive) "Open" else titled(p.status), if (p.isActive) Brand.lime else Brand.muted)
                if (p.hasKnowledgeTest) Chip("Knowledge test", violet)
            }
            Text(p.title, color = Brand.text, fontSize = 22.sp, fontWeight = FontWeight.Black)
            val target = p.target
            if (p.isArbiterVote && !target.isNullOrEmpty()) {
                Column(Modifier.fillMaxWidth().clip(RoundedCornerShape(12.dp)).background(Color.White.copy(alpha = 0.05f)).padding(10.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    Text(if (p.kind == "arbiter_add") "Address that would become a P2P arbiter" else "Arbiter address that would be removed", color = Brand.muted, fontSize = 12.sp)
                    SelectionContainer { Text(target, color = Brand.text, fontFamily = Mono, fontSize = 12.sp) }
                }
            }
            Text(p.description, color = Brand.text.copy(alpha = 0.85f), style = MaterialTheme.typography.bodyMedium)
            Text("${if (p.isActive) "Ends" else "Ended"} ${dateTime(p.endsAt)} · ${short(p.creator)}", color = Brand.muted, fontSize = 12.sp)
        }
        if (p.isActive && !p.hasVoted) {
            EgoCard {
                SectionLabel("Your choice")
                p.options.forEachIndexed { i, o -> Choice(o, option == i) { option = i } }
                PrimaryButton("Vote with my stake", enabled = !r.busy && option != null) {
                    val o = option ?: return@PrimaryButton
                    scope.launch { r.run(model, "Voted. Your stake stays locked until voting ends.", { load() }) { model.stakeVote(p, o) } }
                }
            }
            val questions = p.questions.orEmpty()
            if (questions.isNotEmpty()) {
                if (answers.size != questions.size) {
                    answers.clear()
                    repeat(questions.size) { answers.add(null) }
                }
                EgoCard {
                    SectionLabel("Or vote by knowledge")
                    Text("Pick your choice above, then answer the questions. Your answers stay hidden until voting ends.", color = Brand.muted, fontSize = 12.sp)
                    questions.forEachIndexed { qi, q ->
                        Column(Modifier.padding(top = 4.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                            Text("${qi + 1}. ${q.question}", color = Brand.text, fontWeight = FontWeight.SemiBold)
                            q.options.forEachIndexed { oi, text -> Choice(text, answers.getOrNull(qi) == oi, compact = true) { answers[qi] = oi } }
                        }
                    }
                    SecondaryButton(
                        "Vote with my answers", color = violet,
                        enabled = !r.busy && option != null && answers.size == questions.size && answers.none { it == null },
                    ) {
                        val o = option ?: return@SecondaryButton
                        val picked = answers.filterNotNull()
                        if (picked.size != p.questionCount) return@SecondaryButton
                        scope.launch {
                            r.run(model, "Voted. This phone keeps your answers and reveals them after voting ends; open Governance then.", { load() }) {
                                model.knowledgeVote(p, o, picked)
                            }
                        }
                    }
                }
            }
        } else if (p.hasVoted) {
            EgoCard {
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Icon(Icons.Filled.CheckCircle, null, tint = Brand.lime)
                    Text("You voted", color = Brand.lime, fontWeight = FontWeight.Bold)
                }
                p.myStakeVote?.takeIf { it < p.options.size }?.let { Text("With your stake: ${p.options[it]}", color = Brand.text) }
                p.myKnowledgeVote?.takeIf { it < p.options.size }?.let { Text("By knowledge: ${p.options[it]}", color = Brand.text) }
                val score = p.myTestScore
                if (score != null) {
                    Text("Your test score: ${percent(score)}", color = Brand.text)
                } else if (p.myKnowledgeVote != null) {
                    Text(
                        if (p.answersRevealed) "This phone reveals your answers next time you open Governance." else "Your answers stay hidden until the creator reveals the right ones after voting ends.",
                        color = Brand.muted, fontSize = 12.sp,
                    )
                }
            }
        }
        detail?.results?.let { res -> Results(p, res) }
        if (p.creator == me) {
            if (p.isActive) SecondaryButton("Withdraw proposal", color = Brand.danger, enabled = !r.busy) { confirmWithdraw = true }
        } else {
            EgoCard {
                SectionLabel("Proposer")
                ban?.let {
                    Text(
                        if (it.banned) "Reported by enough staked holders; can't create proposals for now." else "${it.voteCount} of ${it.threshold} reports needed to stop this proposer.",
                        color = Brand.muted, fontSize = 12.sp,
                    )
                }
                if (ban?.myVote == true) {
                    Text("You reported this proposer.", color = Brand.text, fontSize = 12.sp)
                } else {
                    SecondaryButton("Report as spam", color = Brand.danger, enabled = !r.busy) { confirmReport = true }
                }
            }
        }
    }
    val p = detail?.proposal
    if (confirmReport && p != null) {
        Confirm(
            "Report this proposer for spam?",
            "Your stake stays locked for 30 days. Enough reports from staked holders stop this address creating proposals.",
            "Report", { scope.launch { r.run(model, "Reported.", { load() }) { model.reportProposer(p.creator) } } },
        ) { confirmReport = false }
    }
    if (confirmWithdraw && p != null) {
        Confirm("Withdraw your proposal?", null, "Withdraw", { scope.launch { r.run(model, "Withdrawn.", { load() }) { model.withdrawProposal(p) } } }) { confirmWithdraw = false }
    }
}

@Composable
private fun Results(p: Dao.Proposal, r: Dao.Results) {
    EgoCard {
        SectionLabel(if (p.isActive) "Results so far" else "Results")
        val total = maxOf(r.options.sumOf { it.combinedPower }, Double.MIN_VALUE)
        r.options.forEachIndexed { i, o ->
            val share = o.combinedPower / total
            val wins = r.winningOptionIndex == i
            Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(o.option, color = Brand.text, fontWeight = if (wins) FontWeight.Bold else FontWeight.Medium)
                    if (wins) {
                        Spacer(Modifier.width(4.dp))
                        Icon(Icons.Filled.EmojiEvents, null, tint = Brand.lime, modifier = Modifier.size(14.dp))
                    }
                    Spacer(Modifier.weight(1f))
                    Text(percent(share), color = if (wins) Brand.lime else Brand.muted, fontWeight = FontWeight.Bold)
                }
                Box(Modifier.fillMaxWidth().height(8.dp).clip(RoundedCornerShape(50)).background(Color.White.copy(alpha = 0.08f))) {
                    Box(Modifier.fillMaxWidth(share.toFloat().coerceIn(0f, 1f)).height(8.dp).clip(RoundedCornerShape(50)).background(if (wins) Brand.lime else Brand.muted.copy(alpha = 0.5f)))
                }
            }
        }
        Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            StatTile("Stake votes", "${r.totalStakeVoters}", Modifier.weight(1f))
            StatTile("Knowledge votes", "${r.totalKnowledgeVoters}", Modifier.weight(1f))
        }
        Text(
            if (r.quorumReached) "Enough stake has voted for the result to count. ${Amount.format(r.totalStakedInVotes)} EGOC voted."
            else "Not enough stake has voted yet for the result to count. ${Amount.format(r.totalStakedInVotes)} EGOC so far.",
            color = if (r.quorumReached) Brand.muted else Brand.warning, fontSize = 12.sp,
        )
    }
}

private class Draft {
    var question by mutableStateOf("")
    val options = mutableStateListOf("", "")
    var right by mutableStateOf(0)
}

@Composable
private fun NewProposalScreen(model: AppModel, limits: Dao.Limits, onDone: (String) -> Unit, onBack: () -> Unit) {
    var title by remember { mutableStateOf("") }
    var description by remember { mutableStateOf("") }
    var kind by remember { mutableStateOf(limits.kinds.firstOrNull { it == "feature" } ?: limits.kinds.firstOrNull() ?: "feature") }
    val options = remember { mutableStateListOf("Yes", "No") }
    var days by remember { mutableStateOf(limits.defaultDays.coerceIn(limits.minDays, maxOf(limits.minDays, limits.maxDays))) }
    val questions = remember { mutableStateListOf<Draft>() }
    var problem by remember { mutableStateOf<String?>(null) }
    var busy by remember { mutableStateOf(false) }
    val scope = rememberCoroutineScope()

    fun bytes(s: String) = s.toByteArray(Charsets.UTF_8).size
    fun check(): String? {
        val opts = options.map { it.trim() }
        if (title.isBlank() || bytes(title) > limits.maxTitleBytes) return "Give it a title of up to ${limits.maxTitleBytes} characters."
        if (description.isBlank() || bytes(description) > limits.maxDescriptionBytes) return "Describe it in up to ${limits.maxDescriptionBytes} characters."
        if (opts.any { it.isEmpty() || bytes(it) > limits.maxOptionBytes }) return "Fill in every option, up to ${limits.maxOptionBytes} characters each."
        if (opts.toSet().size != opts.size) return "Each option has to be different."
        for (q in questions) {
            if (q.question.isBlank() || bytes(q.question) > limits.maxQuestionBytes) return "Fill in every question, up to ${limits.maxQuestionBytes} characters."
            if (q.options.any { it.isBlank() }) return "Fill in every answer of every question."
        }
        return null
    }

    Page("New proposal", null, onBack) {
        EgoCard {
            SectionLabel("Proposal")
            EgoField(title, { title = it }, "Title")
            EgoField(description, { description = it }, "What should change, and why", singleLine = false, minLines = 4)
            Text("Kind", color = Brand.muted, fontSize = 12.sp)
            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                limits.kinds.forEach { k ->
                    val on = k == kind
                    Text(
                        titled(k), color = if (on) Brand.ink else Brand.text, fontSize = 13.sp, fontWeight = FontWeight.Bold,
                        modifier = Modifier.clip(RoundedCornerShape(50)).background(if (on) Brand.lime else Color.White.copy(alpha = 0.06f)).clickable { kind = k }.padding(horizontal = 12.dp, vertical = 7.dp),
                    )
                }
            }
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text("Voting lasts", color = Brand.muted, modifier = Modifier.weight(1f))
                IconButton(onClick = { if (days > limits.minDays) days-- }) { Text("−", color = Brand.text, fontSize = 20.sp) }
                Text("$days day${if (days == 1) "" else "s"}", color = Brand.text, fontWeight = FontWeight.Bold)
                IconButton(onClick = { if (days < limits.maxDays) days++ }) { Text("+", color = Brand.text, fontSize = 20.sp) }
            }
        }
        EgoCard {
            SectionLabel("Options")
            options.forEachIndexed { i, o -> EgoField(o, { options[i] = it }, "Option ${i + 1}") }
            Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                if (options.size < limits.maxOptions) SecondaryButton("Add", Modifier.weight(1f)) { options.add("") }
                if (options.size > 2) SecondaryButton("Remove", Modifier.weight(1f), color = Brand.danger) { options.removeAt(options.size - 1) }
            }
        }
        EgoCard {
            SectionLabel("Knowledge test (optional)")
            Text(
                "Tick the right answer of each question. It stays on this phone until voting ends; open Governance in the week after, so it can reveal the answers. If it doesn't, knowledge votes on this proposal don't count.",
                color = Brand.muted, fontSize = 12.sp,
            )
            questions.forEach { q ->
                Column(
                    Modifier.fillMaxWidth().clip(RoundedCornerShape(16.dp)).background(Color.White.copy(alpha = 0.03f)).padding(12.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    EgoField(q.question, { q.question = it }, "Question")
                    q.options.forEachIndexed { i, a ->
                        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                            Icon(
                                if (q.right == i) Icons.Filled.CheckCircle else Icons.Filled.RadioButtonUnchecked, "Right answer",
                                tint = if (q.right == i) Brand.lime else Brand.muted,
                                modifier = Modifier.size(22.dp).clickable { q.right = i },
                            )
                            EgoField(a, { q.options[i] = it }, "Answer ${i + 1}", Modifier.weight(1f))
                        }
                    }
                    if (q.options.size < limits.maxQuestionOptions) {
                        TextButton(onClick = { q.options.add("") }) { Text("Add answer", color = Brand.lime, fontWeight = FontWeight.Bold) }
                    }
                }
            }
            Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                if (questions.size < limits.maxQuestions) SecondaryButton("Add a question", Modifier.weight(1f), color = violet) { questions.add(Draft()) }
                if (questions.isNotEmpty()) SecondaryButton("Remove", Modifier.weight(1f), color = Brand.danger) { questions.removeAt(questions.size - 1) }
            }
        }
        problem?.let { ProblemBanner(it) }
        PrimaryButton(if (busy) "Sending…" else "Create proposal", enabled = !busy) {
            val issue = check()
            if (issue != null) {
                problem = issue
                return@PrimaryButton
            }
            busy = true
            scope.launch {
                try {
                    val id = model.createProposal(
                        title.trim(), description, kind, options.map { it.trim() }, days,
                        questions.map { Dao.Question(it.question.trim(), it.options.map { o -> o.trim() }) },
                        questions.map { it.right },
                    )
                    onDone(id)
                } catch (e: Exception) {
                    problem = model.message(e)
                } finally {
                    busy = false
                }
            }
        }
    }
}

@Composable
fun StakingScreen(model: AppModel, state: AppModel.State, onBack: () -> Unit) {
    var status by remember { mutableStateOf<Staking.Status?>(null) }
    var amount by remember { mutableStateOf("") }
    var lockDays by remember { mutableStateOf(90) }
    var confirmUnstake by remember { mutableStateOf(false) }
    val r = remember { Runner() }
    val scope = rememberCoroutineScope()

    suspend fun load() {
        try {
            val s = model.stakingStatus()
            status = s
            if (s.lockOptions.none { it.days == lockDays }) s.lockOptions.firstOrNull()?.let { lockDays = it.days }
            r.problem = null
        } catch (e: Exception) {
            r.problem = model.message(e)
        }
    }
    LaunchedEffect(Unit) { load() }

    Page("Staking", "Help secure the network and vote in the DAO", onBack) {
        r.note?.let { NoteCard(it) }
        r.problem?.let { ProblemBanner(it) }
        val s = status
        if (s == null) {
            if (r.problem == null) Loading()
            return@Page
        }
        if (s.staked > 0) {
            EgoCard {
                SectionLabel("Your stake")
                Row(verticalAlignment = Alignment.Bottom, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    Text(Amount.format(s.staked), color = Brand.lime, fontSize = 38.sp, fontWeight = FontWeight.Black, maxLines = 1)
                    Text("EGOC", color = Brand.muted, fontWeight = FontWeight.Bold, modifier = Modifier.padding(bottom = 8.dp))
                }
                Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    StatTile("Rate", rate(s.apr), Modifier.weight(1f))
                    StatTile("Reward so far", "${Amount.format(s.accrued)} EGOC", Modifier.weight(1f))
                }
                Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    StatTile("Locked until", if (s.locked) dateOnly(s.unlockAt) else "Unlocked", Modifier.weight(1f))
                    StatTile("Share of all", percent(s.share, 2), Modifier.weight(1f))
                }
                if (s.voteLockedUntil > System.currentTimeMillis() / 1000) {
                    ProblemBanner("A DAO vote or report keeps this stake in place until ${dateTime(s.voteLockedUntil)}.")
                }
                SecondaryButton("Unstake everything", color = Brand.danger, enabled = !r.busy && s.canUnstake) { confirmUnstake = true }
            }
        }
        EgoCard {
            SectionLabel(if (s.staked > 0) "Stake more" else "Stake EGOC")
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text("Amount", color = Brand.muted, fontSize = 12.sp, modifier = Modifier.weight(1f))
                TextButton(onClick = {
                    val balance = state.balance ?: 0L
                    amount = Amount.format(if (balance > 1_000_000) balance - 1_000_000 else 0).replace(",", "")
                }) { Text("Max", color = Brand.lime, fontWeight = FontWeight.Bold) }
            }
            EgoField(amount, { amount = it }, "EGOC", number = true)
            Text("Available: ${Amount.format(state.balance ?: 0L)} EGOC", color = Brand.muted, fontSize = 12.sp)
            Text("Lock for", color = Brand.muted, fontSize = 12.sp)
            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                s.lockOptions.forEach { o ->
                    val on = o.days == lockDays
                    Column(
                        Modifier
                            .width(96.dp)
                            .clip(RoundedCornerShape(14.dp))
                            .background(if (on) Brand.lime else Color.White.copy(alpha = 0.05f))
                            .border(1.dp, if (on) Color.Transparent else Color.White.copy(alpha = 0.1f), RoundedCornerShape(14.dp))
                            .clickable { lockDays = o.days }
                            .padding(vertical = 10.dp),
                        horizontalAlignment = Alignment.CenterHorizontally,
                    ) {
                        Text("${o.days} days", color = if (on) Brand.ink else Brand.text, fontWeight = FontWeight.Bold, fontSize = 14.sp)
                        Text(rate(o.apr), color = if (on) Brand.ink else Brand.text, fontSize = 10.sp)
                    }
                }
            }
            val boost = s.activityBoost
            Text(
                if (s.budgetLive == true) {
                    "Staking pays from a fixed budget that lasts 120 years. Rates never go above today's, and they fall when more people stake. Running an online node and sharing storage raise your share" +
                        (if (boost > 1) ": yours counts ${NumberFormat.getNumberInstance().apply { maximumFractionDigits = 1 }.format(boost)}×" else "") + "."
                } else {
                    "Rates never go above today's. Once the new staking budget starts they can fall when more people stake, and running an online node or sharing storage raises your share."
                },
                color = Brand.muted, fontSize = 12.sp,
            )
            if (s.staked > 0) {
                ProblemBanner("Adding to a stake starts its lock and its reward again from today, so the ${Amount.format(s.accrued)} EGOC reward so far is not paid. Unstake first to collect it.")
            }
            PrimaryButton(if (r.busy) "Staking…" else "Stake", enabled = !r.busy && Amount.parse(amount) != null) {
                val value = Amount.parse(amount) ?: return@PrimaryButton
                scope.launch {
                    if (!model.codeGate.require(com.egoblockchain.wallet.Authenticator.Action.SEND)) return@launch
                    r.run(model, "Staked. It counts once the next block includes it.", { load() }) {
                        model.stake(value, lockDays)
                        amount = ""
                    }
                }
            }
        }
        NoteCard("Staked EGOC stays locked for the period you choose on the Ego test network. Leaving early costs 10% of the stake.")
    }
    val s = status
    if (confirmUnstake && s != null) {
        Confirm(
            "Unstake everything?",
            if (s.locked) "Your lock runs until ${dateTime(s.unlockAt)}. Leaving now costs 10% of the stake." else null,
            if (s.locked) "Unstake and pay ${Amount.format(s.earlyFee)} EGOC" else "Unstake",
            {
                scope.launch {
                    if (!model.codeGate.require(com.egoblockchain.wallet.Authenticator.Action.SEND)) return@launch
                    r.run(model, "Unstaked. Your EGOC and its reward come back once the next block includes it.", { load() }) { model.unstake(s) }
                }
            },
        ) { confirmUnstake = false }
    }
}

@Composable
fun HoldsScreen(model: AppModel, onBack: () -> Unit) {
    var status by remember { mutableStateOf<Holds.Status?>(null) }
    var appealing by remember { mutableStateOf<Holds.Hold?>(null) }
    var appealText by remember { mutableStateOf("") }
    val r = remember { Runner() }
    val scope = rememberCoroutineScope()
    val me = model.walletKey?.address ?: ""

    suspend fun load() {
        try {
            status = model.holdsStatus()
            r.problem = null
        } catch (e: Exception) {
            r.problem = model.message(e)
        }
    }
    LaunchedEffect(Unit) { load() }

    Page("Theft holds", "Stop stolen EGOC where it went", onBack) {
        r.note?.let { NoteCard(it) }
        r.problem?.let { ProblemBanner(it) }
        EgoCard {
            Step("A victim asks for a hold", "on the addresses the stolen EGOC went to.")
            Step("Staked holders and nodes vote", "to confirm it. A held address can appeal.")
            Step("The victim asks for it back", "and a second vote returns the funds.")
        }
        val s = status
        if (s == null) {
            if (r.problem == null) Loading()
            return@Page
        }
        if (!s.active) ProblemBanner("Theft holds aren't switched on in the network yet. They start after the security audit.")
        if (s.myLocked > 0) ProblemBanner("${Amount.format(s.myLocked)} EGOC of this wallet is held or bonded right now.")
        if (s.holds.isEmpty()) {
            Text("No holds right now.", color = Brand.muted, modifier = Modifier.fillMaxWidth().padding(vertical = 24.dp), textAlign = androidx.compose.ui.text.style.TextAlign.Center)
        }
        s.holds.forEach { h ->
            HoldCard(h, s.myStake, s.active, me, r.busy,
                onVote = { phase, yes -> scope.launch { r.run(model, "Voted. Your stake stays locked until the vote ends.", { load() }) { model.voteOnHold(h, phase, yes) } } },
                onAppeal = {
                    appealText = ""
                    appealing = h
                },
                onReturn = { scope.launch { r.run(model, "Return vote opened.", { load() }) { model.openReturnVote(h) } } },
            )
        }
    }
    appealing?.let { h ->
        AlertDialog(
            onDismissRequest = { appealing = null },
            title = { Text("Appeal this hold") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text("You can appeal once, in up to ${Holds.MAX_APPEAL_BYTES} characters.", color = Brand.muted)
                    EgoField(appealText, { appealText = it }, "Why your funds aren't stolen", singleLine = false, minLines = 3)
                }
            },
            confirmButton = {
                TextButton(onClick = {
                    val text = appealText.trim()
                    appealing = null
                    scope.launch { r.run(model, "Appeal sent. Voters see it next to the hold.", { load() }) { model.appealHold(h, text) } }
                }) { Text("Send appeal", color = Brand.lime) }
            },
            dismissButton = { TextButton(onClick = { appealing = null }) { Text("Cancel", color = Brand.muted) } },
            containerColor = Brand.card,
            titleContentColor = Brand.text,
        )
    }
}

@Composable
private fun Step(title: String, detail: String) {
    Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
        Icon(Icons.Filled.CheckCircle, null, tint = Brand.lime, modifier = Modifier.size(18.dp))
        Text(
            androidx.compose.ui.text.buildAnnotatedString {
                pushStyle(androidx.compose.ui.text.SpanStyle(color = Brand.text, fontWeight = FontWeight.SemiBold))
                append(title)
                pop()
                pushStyle(androidx.compose.ui.text.SpanStyle(color = Brand.muted))
                append(" $detail")
                pop()
            },
            fontSize = 13.sp,
        )
    }
}

private fun phaseText(phase: String): String = when (phase) {
    "signing" -> "being placed"
    "voting" -> "vote open"
    "confirmed" -> "confirmed"
    "return_voting" -> "return vote open"
    "returned" -> "returned to the victim"
    "rejected", "failed" -> "released"
    else -> phase.replace('_', ' ')
}

private fun phaseTint(phase: String): Color = when (phase) {
    "voting", "return_voting" -> Brand.warning
    "confirmed" -> Brand.danger
    "returned" -> Brand.mint
    else -> Brand.muted
}

@Composable
private fun HoldCard(
    h: Holds.Hold, stake: Long, active: Boolean, me: String, busy: Boolean,
    onVote: (String, Boolean) -> Unit, onAppeal: () -> Unit, onReturn: () -> Unit,
) {
    EgoCard {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Chip(titled(phaseText(h.phase)), phaseTint(h.phase))
            Spacer(Modifier.weight(1f))
            Text("Victim ${short(h.victim)}", color = Brand.muted, fontSize = 12.sp)
        }
        Text(h.caseText, color = Brand.text, style = MaterialTheme.typography.bodyMedium)
        h.held.forEach { held ->
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                Icon(Icons.Filled.Lock, null, tint = Brand.warning, modifier = Modifier.size(12.dp))
                Text(short(held.address), color = Brand.text, fontFamily = Mono, fontSize = 12.sp, modifier = Modifier.weight(1f))
                Text("${Amount.format(held.amount)} EGOC", color = Brand.text, fontSize = 12.sp, fontWeight = FontWeight.Bold)
            }
        }
        if (h.phase == "voting" || h.phase == "return_voting") {
            val t = if (h.phase == "voting") h.confirm else h.ret
            val total = maxOf((t.stakeYes + t.stakeNo).toDouble(), 1.0)
            Row(Modifier.fillMaxWidth().height(8.dp), horizontalArrangement = Arrangement.spacedBy(2.dp)) {
                val yes = (t.stakeYes / total).toFloat()
                if (yes > 0f) Box(Modifier.weight(yes).height(8.dp).clip(RoundedCornerShape(50)).background(Brand.lime))
                if (yes < 1f) Box(Modifier.weight(1f - yes).height(8.dp).clip(RoundedCornerShape(50)).background(Brand.danger.copy(alpha = 0.8f)))
            }
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Text("${Amount.format(t.stakeYes)} yes", color = Brand.lime, fontSize = 12.sp)
                Text("${Amount.format(t.stakeNo)} no", color = Brand.danger, fontSize = 12.sp)
                Spacer(Modifier.weight(1f))
                Text("Ends ${dateTime(if (h.phase == "voting") h.voteEnds else h.returnEnds)}", color = Brand.muted, fontSize = 12.sp)
            }
        }
        h.appeals.forEach { a -> NoteCard("Appeal from ${short(a.address)}: ${a.text}") }
        val phase = h.openVote
        if (active && phase != null) {
            if (stake == 0L) {
                Text("Stake EGOC to vote on holds.", color = Brand.muted, fontSize = 12.sp)
            } else {
                Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    SecondaryButton(if (phase == Holds.PHASE_CONFIRM) "Hold it" else "Return it", Modifier.weight(1f), enabled = !busy) { onVote(phase, true) }
                    SecondaryButton(if (phase == Holds.PHASE_CONFIRM) "Release it" else "Don't return", Modifier.weight(1f), enabled = !busy, color = Brand.danger) { onVote(phase, false) }
                }
            }
        }
        if (active && h.canAppeal(me)) SecondaryButton("Appeal: these funds aren't stolen", enabled = !busy, color = Brand.warning, onClick = onAppeal)
        if (active && h.canOpenReturn(me)) PrimaryButton("Ask for the funds back", enabled = !busy, onClick = onReturn)
    }
}
