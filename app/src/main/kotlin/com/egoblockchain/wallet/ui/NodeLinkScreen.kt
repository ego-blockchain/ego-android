package com.egoblockchain.wallet.ui

import android.view.View
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.HelpOutline
import androidx.compose.material.icons.automirrored.filled.Undo
import androidx.compose.material.icons.filled.AddCircle
import androidx.compose.material.icons.filled.EmojiEvents
import androidx.compose.material.icons.filled.Lock
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Text
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.rotate
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.viewModelScope
import com.egoblockchain.egokit.EgoChain
import com.egoblockchain.egokit.NodeLink
import com.egoblockchain.egokit.NodeLinkPending
import com.egoblockchain.egokit.Service
import com.egoblockchain.egokit.egoJson
import com.egoblockchain.wallet.AppModel
import com.egoblockchain.wallet.GameStore
import com.egoblockchain.wallet.Haptics
import com.egoblockchain.wallet.gameDay
import com.egoblockchain.wallet.gameSolve
import com.egoblockchain.wallet.gameTop
import com.egoblockchain.wallet.sendGameWins
import com.egoblockchain.wallet.sendGameWinsBeforeLeaving
import androidx.compose.runtime.DisposableEffect
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleEventEffect
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.serialization.Serializable
import kotlinx.serialization.builtins.MapSerializer
import kotlinx.serialization.builtins.serializer
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.TimeZone
import kotlin.math.floor

@Serializable
private data class LinkProgress(val turns: List<Int> = emptyList(), val moves: List<Int> = emptyList())

private data class LinkResult(
    val level: Int,
    val stars: Int,
    val points: Int,
    val improved: Boolean,
    val practice: Boolean,
    val me: NodeLink.Me? = null,
    val error: String? = null,
    val coins: Long? = null,
    val coinNote: String? = null,
    val saved: Boolean = false,
)

private const val INTRO_KEY = "nodelink.intro.v2"

private val localSerializer = MapSerializer(String.serializer(), Int.serializer())

private class NodeLinkGame(val model: AppModel, val store: GameStore, val view: View, val net: EgoChain, val address: String) {
    var day by mutableStateOf<NodeLink.Day?>(null)
    var me by mutableStateOf<NodeLink.Me?>(null)
    var top by mutableStateOf<List<NodeLink.Ranked>>(emptyList())
    var problem by mutableStateOf<String?>(null)
    var idx by mutableIntStateOf(0)
    var progress by mutableStateOf(LinkProgress())
    var result by mutableStateOf<LinkResult?>(null)
    var sending by mutableStateOf(false)
    var wave by mutableIntStateOf(0)
    var local by mutableStateOf<Map<Int, Int>>(emptyMap())
    var intro by mutableStateOf(!store.bool(INTRO_KEY))
    var showPot by mutableStateOf(false)
    var now by mutableLongStateOf(System.currentTimeMillis() / 1000)
    var lastReload = 0L
    private var online = 0
    private var attempt = 0
    private var touched = false
    private var inFlight: NodeLinkPending.Item? = null
    var fresh = false
        private set
    var reached by mutableIntStateOf(0)

    val paying: Boolean get() = GAME_EARNING && day?.open == true

    val level: NodeLink.Level? get() = day?.levels?.getOrNull(idx)

    val masks: List<Int>
        get() {
            val l = level ?: return emptyList()
            val t = progress.turns
            return if (t.size == l.tiles.size) l.tiles.mapIndexed { i, m -> NodeLink.turned(m, t[i]) } else l.tiles
        }

    val dist: IntArray
        get() {
            val l = level ?: return IntArray(0)
            return NodeLink.distances(masks, l.w, l.h, l.hub)
        }

    val solved: Boolean
        get() {
            val l = level ?: return false
            return NodeLink.solved(masks, l.w, l.h, l.hub)
        }

    val leaves: List<Int>
        get() {
            val l = level ?: return emptyList()
            return l.tiles.indices.filter { NodeLink.degree(l.tiles[it]) == 1 && it != l.hub }
        }

    fun lit(): Int {
        val d = dist
        return leaves.count { it < d.size && d[it] >= 0 }
    }

    fun stars(i: Int): Int = maxOf(me?.levels?.get(i.toString())?.stars ?: 0, local[i] ?: 0)

    fun unlocked(i: Int): Boolean = i <= reached || stars(i - 1) > 0

    private fun noteReached(me: NodeLink.Me?, today: Int, won: Int = -1) {
        val key = "nodelink2.reached.${net.key}.$address"
        val known = store.string(key)?.toIntOrNull()
        val stored = known ?: (today - 30..today).maxOf { d -> (readLocal(d).keys.maxOrNull() ?: -1) + 1 }
        reached = NodeLink.reached(me, maxOf(stored, won + 1))
        store.setString(key, "$reached")
    }

    private suspend fun dayWithLevels(): NodeLink.Day {
        return withLevels(withContext(Dispatchers.Default) { model.gameDay(net) })
    }

    private suspend fun withLevels(got: NodeLink.Day): NodeLink.Day {
        noteReached(got.me, got.day)
        val level = reached
        val last = day
        return withContext(Dispatchers.Default) { got.reaching(level, last) }
    }

    private fun key(level: Int) = "nodelink2.${net.key}.${day?.day ?: 0}.$level"

    private fun localKey(dayNumber: Int) = "nodelink2.local.${net.key}.$dayNumber"

    private fun readLocal(dayNumber: Int): Map<Int, Int> {
        val text = store.string(localKey(dayNumber)) ?: return emptyMap()
        return runCatching { egoJson.decodeFromString(localSerializer, text) }.getOrNull()
            ?.mapNotNull { (k, v) -> k.toIntOrNull()?.let { it to v } }?.toMap() ?: emptyMap()
    }

    private fun saveLocal() {
        val d = day ?: return
        store.setString(localKey(d.day), egoJson.encodeToString(localSerializer, local.mapKeys { it.key.toString() }))
    }

    fun loadProgress() {
        val l = level ?: return
        val saved = store.string(key(l.id))?.let { runCatching { egoJson.decodeFromString(LinkProgress.serializer(), it) }.getOrNull() }
        progress = if (saved != null && saved.turns.size == l.tiles.size) saved else LinkProgress(List(l.tiles.size) { 0 }, emptyList())
        online = lit()
    }

    private fun saveProgress() {
        val l = level ?: return
        store.setString(key(l.id), egoJson.encodeToString(LinkProgress.serializer(), progress))
    }

    fun leaveResult() {
        attempt += 1
        sending = false
        result = null
    }

    fun select(i: Int) {
        val d = day ?: return
        if (i !in d.levels.indices || !unlocked(i)) return
        leaveResult()
        touched = true
        idx = i
        loadProgress()
    }

    fun tap(i: Int) {
        val l = level ?: return
        if (result != null || solved || i !in progress.turns.indices) return
        touched = true
        val turns = progress.turns.toMutableList()
        turns[i] += 1
        progress = LinkProgress(turns, progress.moves + i)
        saveProgress()
        Haptics.tap(view)
        val nowOnline = lit()
        if (nowOnline > online) Haptics.firm(view)
        online = nowOnline
        if (solved) {
            Haptics.success(view)
            wave += 1
            val moves = progress.moves
            val mine = attempt
            val d = day
            if (paying && d != null) {
                val win = NodeLinkPending.Item(net.key, d.day, l.id, moves, address)
                inFlight = win
                model.nodeLinkPending.add(win)
            }
            model.viewModelScope.launch {
                delay(750)
                finish(l, moves, mine)
            }
        }
    }

    fun undo() {
        if (result != null || solved) return
        val last = progress.moves.lastOrNull() ?: return
        val turns = progress.turns.toMutableList()
        if (last in turns.indices) turns[last] -= 1
        progress = LinkProgress(turns, progress.moves.dropLast(1))
        saveProgress()
        Haptics.tap(view)
        online = lit()
    }

    fun restart() {
        val l = level ?: return
        leaveResult()
        progress = LinkProgress(List(l.tiles.size) { 0 }, emptyList())
        saveProgress()
        online = lit()
    }

    private suspend fun finish(level: NodeLink.Level, moves: List<Int>, mine: Int) {
        val d = day ?: return
        val stars = NodeLink.stars(moves.size, level.par)
        local = local + (level.id to maxOf(local[level.id] ?: 0, stars))
        saveLocal()
        noteReached(null, d.day, level.id)
        day = day?.reaching(reached)
        if (!paying) {
            if (attempt == mine) result = LinkResult(level.id, stars, NodeLink.points(level, stars, 0), improved = true, practice = true)
            return
        }
        if (attempt == mine) {
            sending = true
            result = LinkResult(level.id, stars, 0, improved = false, practice = false)
        }
        val win = NodeLinkPending.Item(net.key, d.day, level.id, moves, address)
        model.nodeLinkPending.add(win)
        try {
            val r = model.gameSolve(net, d.day, level.id, moves)
            model.nodeLinkPending.remove(win)
            me = r.me
            val coins = r.payout?.uegoc
            val note = when (r.coins) {
                "cap_reached" -> "You reached today's coin limit. New coins after 00:00 UTC. Points still count for the top list."
                "pot_empty" -> "Today's coins are all given out. New coins at 00:00 UTC."
                "pool_empty" -> "The game pool has no coins left."
                "day_limit" -> "Today's limit for all players is reached. New coins at 00:00 UTC."
                "holding" -> "Your coins are sent once this wallet has held ${egoc(d.minBalanceUegoc, 0)} EGOC for 24 hours."
                "low_balance" -> "Hold ${egoc(d.minBalanceUegoc, 0)} EGOC in this wallet to get coins. Points still count."
                else -> null
            }
            if (attempt == mine) {
                sending = false
                result = LinkResult(level.id, r.stars, r.points, r.improved, false, r.me, null, coins, note, r.payout?.status == "saved")
                if (coins != null) Haptics.success(view)
            }
            refreshDay()
            loadTop()
            if (coins != null) {
                model.viewModelScope.launch {
                    for (wait in listOf(6L, 15L, 30L)) {
                        delay(wait * 1000)
                        refreshDay()
                        loadTop()
                        model.refresh()
                    }
                }
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Service.Offline) {
            if (attempt != mine) return
            sending = false
            result = result?.copy(error = "No connection. Your solve is saved and is sent when the connection is back.")
        } catch (e: Exception) {
            val kept = NodeLinkPending.keeps(e)
            if (!kept) model.nodeLinkPending.remove(win)
            if (attempt != mine) return
            sending = false
            result = result?.copy(error = if (kept) "The game server is busy. Your solve is saved and is sent again soon." else e.message ?: "The solve wasn't saved.")
        } finally {
            if (inFlight == win) inFlight = null
        }
    }

    private fun show(d: NodeLink.Day) {
        val newDay = d.day != day?.day
        day = d
        me = d.me
        problem = null
        local = readLocal(d.day)
        if (newDay || (!fresh && !touched)) {
            idx = minOf(reached, d.levels.size - 1).coerceAtLeast(0)
            leaveResult()
            loadProgress()
        }
    }

    suspend fun load() {
        if (day == null) {
            val d = withLevels(withContext(Dispatchers.Default) { NodeLink.Day.starting(net, System.currentTimeMillis() / 1000) })
            if (day == null) show(d)
        }
        flushPending()
        model.sendGameWins()
        try {
            show(dayWithLevels())
            fresh = true
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            problem = e.message ?: "The game server didn't answer."
        }
        loadTop()
    }

    suspend fun loadTop() {
        if (!paying) return
        try {
            top = model.gameTop(net).top
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
        }
    }

    private suspend fun refreshDay() {
        try {
            val d = dayWithLevels()
            if (d.day == day?.day) {
                day = d
                me = d.me
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
        }
    }

    suspend fun flushPending() {
        if (!GAME_EARNING) return
        for (p in model.nodeLinkPending.all()) {
            if (p == inFlight || p.net != net.key || (p.address ?: address) != address) continue
            try {
                model.gameSolve(net, p.day, p.level, p.moves)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                if (NodeLinkPending.keeps(e)) return
            }
            model.nodeLinkPending.remove(p)
        }
    }

    fun closeIntro() {
        store.setBool(INTRO_KEY, true)
        intro = false
    }
}

@Composable
fun NodeLinkScreen(model: AppModel, state: AppModel.State, kind: GameKind, onKind: (GameKind) -> Unit, tabsShown: Boolean, onTabs: () -> Unit) {
    val context = LocalContext.current
    val view = LocalView.current
    val store = remember { GameStore(context) }
    val g = remember(state.network, state.address) { NodeLinkGame(model, store, view, state.network, state.address) }
    LaunchedEffect(g) { g.load() }
    DisposableEffect(g) { onDispose { model.sendGameWinsBeforeLeaving() } }
    LifecycleEventEffect(Lifecycle.Event.ON_PAUSE) { model.sendGameWinsBeforeLeaving() }
    LaunchedEffect(g) {
        while (true) {
            delay(1000)
            g.now = System.currentTimeMillis() / 1000
            val d = g.day
            if (d != null && g.now >= d.endsAt + 2 && g.now - g.lastReload > 30) {
                g.lastReload = g.now
                launch { g.load() }
            }
        }
    }
    LaunchedEffect(g) {
        while (true) {
            delay(60_000)
            if (g.fresh) {
                g.loadTop()
                g.flushPending()
            } else {
                g.load()
            }
        }
    }
    GameBackdrop {
        Column(
            Modifier.fillMaxSize().padding(horizontal = 12.dp).padding(top = 4.dp, bottom = 8.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                GamePicker(kind, onKind)
                Spacer(Modifier.weight(1f))
                if (g.paying) {
                    IconButton(onClick = {
                        Haptics.tap(view)
                        g.showPot = true
                    }) { Icon(Icons.Filled.EmojiEvents, "Pot, top players and history", tint = NL.lime) }
                }
                GameTabsButton(tabsShown, onTabs)
            }
            val day = g.day
            val problem = g.problem
            when {
                day != null -> {
                    Header(g, day, state.address)
                    LevelStrip(g, day)
                    val level = g.level
                    if (level != null) BoardSection(g, day, level, Modifier.weight(1f)) else Spacer(Modifier.weight(1f))
                }
                problem != null -> Box(Modifier.weight(1f).fillMaxWidth(), contentAlignment = Alignment.Center) {
                    Column(
                        Modifier.fillMaxWidth().clip(RoundedCornerShape(20.dp)).background(NL.panel).padding(24.dp),
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.spacedBy(12.dp),
                    ) {
                        Text("The game can't be reached right now.", color = NL.soft, textAlign = TextAlign.Center)
                        Text(problem, fontSize = 12.sp, color = NL.dim, textAlign = TextAlign.Center)
                        val scope = androidx.compose.runtime.rememberCoroutineScope()
                        GameButton("Try again") { scope.launch { g.load() } }
                    }
                }
                else -> Box(Modifier.weight(1f).fillMaxWidth(), contentAlignment = Alignment.Center) {
                    CircularProgressIndicator(color = NL.lime)
                }
            }
        }
        if (g.intro) IntroOverlay(g)
    }
    if (g.showPot) PotSheet(g, state.address)
}

@Composable
private fun Header(g: NodeLinkGame, day: NodeLink.Day, address: String) {
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(
                "DAILY PUZZLE · ${g.net.title.uppercase()}",
                fontSize = 10.sp, fontWeight = FontWeight.Bold, letterSpacing = 2.sp,
                color = NL.lime.copy(alpha = 0.8f), modifier = Modifier.weight(1f), maxLines = 1,
            )
            Text("New in ", fontSize = 11.sp, color = NL.dim)
            Text(countdown(day.endsAt, g.now), fontSize = 12.sp, fontWeight = FontWeight.Bold, color = Color.White, fontFamily = FontFamily.Monospace)
            Icon(
                Icons.AutoMirrored.Filled.HelpOutline, "How to play", tint = NL.soft,
                modifier = Modifier.padding(start = 8.dp).size(20.dp).clickable { g.intro = true },
            )
        }
        val me = g.me
        if (g.paying && me != null) {
            Row(Modifier.fillMaxWidth().clickable { g.showPot = true }, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                HeaderTile("WON TODAY", "${egoc(me.earned)} EGOC", NL.lime, true, Modifier.weight(1.3f))
                HeaderTile("RANK", me.rank?.let { "#$it of ${day.players}" } ?: "–", Color.White, false, Modifier.weight(1f))
                HeaderTile("POINTS", grouped(me.points), Color.White, false, Modifier.weight(1f))
                HeaderTile("STREAK", "🔥${me.streak}d", Color.White, false, Modifier.weight(0.9f))
            }
            if (g.top.isNotEmpty()) RankRow(g, address)
        }
    }
}

@Composable
private fun HeaderTile(label: String, value: String, color: Color, wide: Boolean, modifier: Modifier) {
    val shape = RoundedCornerShape(10.dp)
    Column(
        modifier
            .clip(shape)
            .background(if (wide) NL.lime.copy(alpha = 0.1f) else NL.panel)
            .border(1.dp, if (wide) NL.lime.copy(alpha = 0.35f) else NL.line, shape)
            .padding(horizontal = 8.dp, vertical = 5.dp),
    ) {
        Text(label, fontSize = 9.sp, fontWeight = FontWeight.Bold, letterSpacing = 1.sp, color = NL.dim, maxLines = 1)
        Text(value, fontSize = 13.sp, fontWeight = FontWeight.ExtraBold, color = color, maxLines = 1, overflow = TextOverflow.Ellipsis)
    }
}

@Composable
private fun RankRow(g: NodeLinkGame, address: String) {
    LazyRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
        itemsIndexed(g.top.take(10)) { i, p ->
            val mine = p.address == address
            Row(
                Modifier
                    .clip(CircleShape)
                    .then(if (mine) Modifier.background(NL.button) else Modifier.background(NL.panel).border(1.dp, NL.line, CircleShape))
                    .clickable { g.showPot = true }
                    .padding(horizontal = 9.dp, vertical = 4.dp),
                horizontalArrangement = Arrangement.spacedBy(4.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                val tint = if (mine) NL.onButton else NL.soft
                Text(medal(i), fontSize = 11.sp, fontWeight = FontWeight.Bold, color = tint)
                Text(NodeLink.short(p.address), fontSize = 11.sp, fontFamily = FontFamily.Monospace, color = tint)
                Text(grouped(p.points), fontSize = 11.sp, fontWeight = FontWeight.ExtraBold, color = tint)
            }
        }
    }
}

@Composable
private fun LevelStrip(g: NodeLinkGame, day: NodeLink.Day) {
    val view = LocalView.current
    val list = rememberLazyListState()
    LaunchedEffect(g.idx, day.day) { list.animateScrollToItem(maxOf(0, g.idx - 3)) }
    LazyRow(state = list, verticalAlignment = Alignment.CenterVertically) {
        itemsIndexed(day.levels) { i, _ ->
            Row(verticalAlignment = Alignment.CenterVertically) {
                if (i > 0) {
                    Box(
                        Modifier.width(8.dp).height(2.dp).clip(CircleShape).background(
                            if (i <= g.reached || g.stars(i - 1) > 0) Brush.horizontalGradient(listOf(NL.mint, NL.lime)) else SolidColor(NL.line),
                        ),
                    )
                }
                val s = g.stars(i)
                val open = g.unlocked(i)
                val done = s > 0 || i < g.reached
                val current = i == g.idx
                val shape = RoundedCornerShape(9.dp)
                Column(
                    Modifier
                        .alpha(if (open) 1f else 0.45f)
                        .clickable(enabled = open) {
                            Haptics.tap(view)
                            g.select(i)
                        }
                        .padding(vertical = 3.dp),
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.spacedBy(3.dp),
                ) {
                    Box(
                        Modifier
                            .size(29.dp)
                            .clip(shape)
                            .then(if (done) Modifier.background(NL.button) else Modifier.background(if (current) NL.tileOn else NL.panel))
                            .border(if (current) 2.dp else 1.dp, if (current) NL.lime else NL.line, shape),
                        contentAlignment = Alignment.Center,
                    ) {
                        if (open) {
                            Text("${i + 1}", fontSize = 13.sp, fontWeight = FontWeight.Black, color = if (done) NL.onButton else Color.White)
                        } else {
                            Icon(Icons.Filled.Lock, null, tint = NL.dim, modifier = Modifier.size(10.dp))
                        }
                    }
                    StarRow(s, 6.dp)
                }
            }
        }
    }
}

@Composable
private fun SmallIconButton(icon: androidx.compose.ui.graphics.vector.ImageVector, label: String, onClick: () -> Unit) {
    val shape = RoundedCornerShape(12.dp)
    Box(
        Modifier
            .padding(start = 6.dp)
            .size(34.dp)
            .clip(shape)
            .background(NL.panel)
            .border(1.dp, NL.line, shape)
            .clickable(onClick = onClick),
        contentAlignment = Alignment.Center,
    ) { Icon(icon, label, tint = NL.soft, modifier = Modifier.size(18.dp)) }
}

@Composable
private fun BoardSection(g: NodeLinkGame, day: NodeLink.Day, level: NodeLink.Level, modifier: Modifier) {
    val dist = g.dist
    val leaves = g.leaves
    val lit = leaves.count { it < dist.size && dist[it] >= 0 }
    val taps = g.progress.moves.size
    val best = g.me?.levels?.get(level.id.toString())
    val (three, two) = NodeLink.starLimits(level.par)
    val solved = g.solved
    Column(modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Text("Level ${level.id + 1} · ${level.w}×${level.h}", fontSize = 15.sp, fontWeight = FontWeight.Bold, color = Color.White)
                Row(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.CenterVertically) {
                    Text("Online $lit/${leaves.size}", fontSize = 12.sp, color = NL.dim)
                    if (best != null) {
                        Text("· best", fontSize = 12.sp, color = NL.dim)
                        StarRow(best.stars, 8.dp)
                    }
                }
            }
            Column(horizontalAlignment = Alignment.End) {
                Text(
                    if (taps <= three) "3★ up to $three taps" else if (taps <= two) "2★ up to $two taps" else "Taps",
                    fontSize = 10.sp, color = NL.dim,
                )
                Row(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.CenterVertically) {
                    Text("$taps", fontSize = 15.sp, fontWeight = FontWeight.Bold, color = Color.White)
                    StarRow(if (taps == 0) 3 else NodeLink.stars(taps, level.par), 9.dp)
                }
            }
            SmallIconButton(Icons.AutoMirrored.Filled.Undo, "Undo") { g.undo() }
            SmallIconButton(Icons.Filled.Refresh, "Start the level again") { g.restart() }
        }
        val fraction by animateFloatAsState(if (leaves.isEmpty()) 0f else lit.toFloat() / leaves.size, tween(350), label = "online")
        Box(Modifier.fillMaxWidth().height(4.dp).clip(CircleShape).background(NL.line)) {
            Box(Modifier.fillMaxWidth(fraction).fillMaxHeight().clip(CircleShape).background(Brush.horizontalGradient(listOf(NL.mint, NL.lime))))
        }
        Box(Modifier.weight(1f).fillMaxWidth(), contentAlignment = Alignment.Center) {
            key("${day.day}-${level.id}") {
                NodeLinkBoard(level, g.progress.turns, dist, g.wave, solved) { g.tap(it) }
            }
            val r = g.result
            if (r != null && r.level == level.id) {
                Box(Modifier.matchParentSize().clip(RoundedCornerShape(22.dp)).background(Color.Black.copy(alpha = 0.55f)).clickable(enabled = false) {})
                ConfettiBurst(Modifier.matchParentSize())
                ResultCard(g, r, level, last = g.idx == day.levels.size - 1)
            }
        }
        when {
            solved && g.result == null -> Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                GameButton("Play again for more stars", Modifier.weight(1f), primary = false) { g.restart() }
                if (g.idx < day.levels.size - 1) GameButton("Next level", Modifier.weight(1f)) { g.select(g.idx + 1) }
            }
            g.paying && g.me?.holdUntil != null -> NoteLine(holdNote(day), Brand.warning)
            g.paying && g.me?.history?.firstOrNull()?.status == "low_balance" ->
                NoteLine("Coins need ${egoc(day.minBalanceUegoc, 0)} EGOC in your wallet. They are paid on your next win once you have it.", Brand.warning)
            GAME_EARNING && !g.paying -> NoteLine("Practice: points and coins are not open on ${g.net.title} yet.", Brand.warning)
            level.id == 0 && taps == 0 -> NoteLine("Tap a tile to turn it. Connect every computer to the core.", NL.dim)
        }
    }
}

@Composable
private fun NoteLine(text: String, color: Color) {
    Text(text, fontSize = 12.sp, color = color, maxLines = 2, textAlign = TextAlign.Center, modifier = Modifier.fillMaxWidth())
}

@Composable
private fun NodeLinkBoard(level: NodeLink.Level, turns: List<Int>, dist: IntArray, wave: Int, solved: Boolean, onTap: (Int) -> Unit) {
    val flow = rememberInfiniteTransition(label = "flow")
    val phase = flow.animateFloat(0f, 1f, infiniteRepeatable(tween(900, easing = LinearEasing)), label = "phase")
    val pulse = flow.animateFloat(0f, 1f, infiniteRepeatable(tween(2200, easing = FastOutSlowInEasing)), label = "pulse")
    BoxWithConstraints(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
        val raw = minOf((maxWidth - 8.dp) / level.w, (maxHeight - 8.dp) / level.h)
        val tile = Dp(floor(raw.value).coerceAtLeast(8f))
        val shape = RoundedCornerShape(22.dp)
        Column(
            Modifier
                .clip(shape)
                .background(Brush.radialGradient(listOf(NL.lime.copy(alpha = 0.07f), NL.ink)))
                .border(if (solved) 1.5.dp else 1.dp, if (solved) NL.lime.copy(alpha = 0.5f) else NL.line, shape)
                .padding(4.dp),
        ) {
            for (y in 0 until level.h) {
                Row {
                    for (x in 0 until level.w) {
                        val i = y * level.w + x
                        val mask = level.tiles[i]
                        NodeTile(
                            mask = mask,
                            turns = turns.getOrElse(i) { 0 },
                            on = i < dist.size && dist[i] >= 0,
                            leaf = NodeLink.degree(mask) == 1 && i != level.hub,
                            hub = i == level.hub,
                            size = tile,
                            d = dist.getOrElse(i) { 0 },
                            wave = wave,
                            flow = { phase.value },
                            pulse = { pulse.value },
                            onTap = { onTap(i) },
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun NodeTile(
    mask: Int, turns: Int, on: Boolean, leaf: Boolean, hub: Boolean, size: Dp, d: Int, wave: Int,
    flow: () -> Float, pulse: () -> Float, onTap: () -> Unit,
) {
    val angle by animateFloatAsState(turns * 90f, spring(dampingRatio = 0.62f, stiffness = 800f), label = "turn")
    val glow = remember { Animatable(0f) }
    val firstWave = remember { wave }
    LaunchedEffect(wave) {
        if (wave != firstWave) {
            delay((maxOf(d, 0) * 55).toLong())
            glow.animateTo(0.42f, tween(245))
            glow.animateTo(0f, tween(455))
        }
    }
    val source = remember { MutableInteractionSource() }
    val letter = with(LocalDensity.current) { (size * 0.18f).toSp() }
    Box(Modifier.size(size).clickable(interactionSource = source, indication = null, onClick = onTap), contentAlignment = Alignment.Center) {
        Canvas(Modifier.fillMaxSize()) {
            val s = this.size.width
            val pad = s * 0.04f
            val corner = CornerRadius(s * 0.18f)
            val inner = Size(s - 2 * pad, s - 2 * pad)
            drawRoundRect(color = if (on) NL.tileOn else NL.tile, topLeft = Offset(pad, pad), size = inner, cornerRadius = corner)
            drawRoundRect(color = if (on) NL.bedOn else NL.edge, topLeft = Offset(pad, pad), size = inner, cornerRadius = corner, style = Stroke(1.dp.toPx()))
            rotate(angle) {
                arms(mask, if (on) NL.bedOn else NL.bed, s * 0.26f)
                if (on) arms(mask, NL.lime.copy(alpha = 0.28f), s * 0.18f)
                arms(mask, if (on) NL.lime else NL.off, s * 0.11f)
                drawCircle(color = if (on) NL.lime else NL.off, radius = s * 0.1f, center = center)
                if (on) dashes(mask, flow(), s)
            }
            if (hub) core(s, pulse())
            if (leaf) computer(s, on)
            val gl = glow.value
            if (gl > 0f) drawRoundRect(color = Color.White.copy(alpha = gl * 0.45f), topLeft = Offset(pad, pad), size = inner, cornerRadius = corner)
        }
        if (hub) Text("E", fontSize = letter, fontWeight = FontWeight.Black, color = NL.lime)
    }
}

private fun DrawScope.arms(mask: Int, color: Color, width: Float) {
    val c = center
    val ends = listOf(1 to Offset(c.x, 0f), 2 to Offset(size.width, c.y), 4 to Offset(c.x, size.height), 8 to Offset(0f, c.y))
    for ((bit, e) in ends) {
        if (mask and bit != 0) drawLine(color = color, start = c, end = e, strokeWidth = width, cap = StrokeCap.Round)
    }
}

private fun DrawScope.dashes(mask: Int, phase: Float, s: Float) {
    val half = s / 2
    val dash = s * 0.05f
    val period = s * 0.18f
    val c = center
    val dirs = listOf(Triple(1, 0f, -1f), Triple(2, 1f, 0f), Triple(4, 0f, 1f), Triple(8, -1f, 0f))
    for ((bit, dx, dy) in dirs) {
        if (mask and bit == 0) continue
        var st = (phase % 1f) * period - period
        while (st < half) {
            val a = maxOf(0f, st)
            val b = minOf(half, st + dash)
            if (b > a) {
                drawLine(
                    color = Color.White.copy(alpha = 0.85f),
                    start = Offset(c.x + dx * a, c.y + dy * a),
                    end = Offset(c.x + dx * b, c.y + dy * b),
                    strokeWidth = s * 0.035f,
                    cap = StrokeCap.Round,
                )
            }
            st += period
        }
    }
}

private fun DrawScope.core(s: Float, pulse: Float) {
    val c = center
    val grow = 0.82f + (1.25f - 0.82f) * pulse
    drawCircle(color = NL.lime.copy(alpha = 0.44f * (1f - pulse)), radius = s * 0.36f * grow, center = c, style = Stroke(s * 0.025f))
    drawCircle(color = NL.lime.copy(alpha = 0.3f), radius = s * 0.33f, center = c)
    drawCircle(
        brush = Brush.radialGradient(
            listOf(Color(0.965f, 1f, 0.878f), NL.lime, Color(0.247f, 0.384f, 0.071f)),
            center = Offset(c.x - s * 0.054f, c.y - s * 0.081f),
            radius = s * 0.32f,
        ),
        radius = s * 0.27f,
        center = c,
    )
    val w = s * 0.27f
    val h = s * 0.31f
    val left = c.x - w / 2
    val top = c.y - h / 2
    val hex = Path().apply {
        moveTo(c.x, top)
        lineTo(left + w, top + h * 0.25f)
        lineTo(left + w, top + h * 0.75f)
        lineTo(c.x, top + h)
        lineTo(left, top + h * 0.75f)
        lineTo(left, top + h * 0.25f)
        close()
    }
    drawPath(hex, color = Color(0.039f, 0.071f, 0.031f, 0.85f))
}

private fun DrawScope.computer(s: Float, on: Boolean) {
    val top = s * 0.32f
    val left = s * 0.27f
    val w = s * 0.46f
    val h = s * 0.33f
    if (on) {
        drawRoundRect(
            color = NL.mint.copy(alpha = 0.22f),
            topLeft = Offset(left - s * 0.05f, top - s * 0.05f),
            size = Size(w + s * 0.1f, h + s * 0.1f),
            cornerRadius = CornerRadius(s * 0.1f),
        )
    }
    drawRoundRect(color = Color(0.043f, 0.071f, 0.059f), topLeft = Offset(left, top), size = Size(w, h), cornerRadius = CornerRadius(s * 0.07f))
    drawRoundRect(color = if (on) NL.mint else NL.off, topLeft = Offset(left, top), size = Size(w, h), cornerRadius = CornerRadius(s * 0.07f), style = Stroke(s * 0.03f))
    val inset = s * 0.05f
    val screen = if (on) {
        Brush.linearGradient(
            listOf(Color(0.6f, 0.965f, 0.894f), Color(0.078f, 0.722f, 0.651f)),
            start = Offset(left + inset, top + inset),
            end = Offset(left + w - inset, top + h - inset),
        )
    } else {
        SolidColor(Color(0.071f, 0.106f, 0.09f))
    }
    drawRoundRect(brush = screen, topLeft = Offset(left + inset, top + inset), size = Size(w - 2 * inset, h - 2 * inset), cornerRadius = CornerRadius(s * 0.03f))
    val stand = if (on) NL.teal else NL.off
    drawRect(color = stand, topLeft = Offset(s / 2 - s * 0.05f, top + h), size = Size(s * 0.1f, s * 0.06f))
    drawRoundRect(color = stand, topLeft = Offset(s / 2 - s * 0.14f, top + h + s * 0.06f), size = Size(s * 0.28f, s * 0.05f), cornerRadius = CornerRadius(s * 0.025f))
}

@Composable
private fun ResultCard(g: NodeLinkGame, r: LinkResult, level: NodeLink.Level, last: Boolean) {
    val shape = RoundedCornerShape(22.dp)
    Column(
        Modifier
            .padding(18.dp)
            .widthIn(max = 380.dp)
            .clip(shape)
            .background(Brush.verticalGradient(listOf(Color(0.051f, 0.078f, 0.067f), Color(0.031f, 0.047f, 0.039f))))
            .border(1.dp, NL.lime.copy(alpha = 0.25f), shape)
            .padding(20.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        Text("LEVEL ${level.id + 1} CONNECTED", fontSize = 10.sp, fontWeight = FontWeight.ExtraBold, letterSpacing = 2.5.sp, color = NL.lime.copy(alpha = 0.85f))
        StarRow(r.stars, 34.dp, pop = true)
        val error = r.error
        when {
            g.sending -> Text("Saving your points…", fontSize = 15.sp, color = NL.soft)
            error != null -> Text(error, fontSize = 13.sp, color = Brand.warning, textAlign = TextAlign.Center)
            else -> {
                CountUpPoints(r.points)
                Text(
                    if (r.practice) "practice points" else if (r.improved) "points · new best" else "points · your best here is higher",
                    fontSize = 12.sp, color = NL.soft,
                )
                val coins = r.coins
                if (coins != null && coins > 0) {
                    PopIn(700) {
                        Row(
                            Modifier.clip(CircleShape).background(NL.button).padding(horizontal = 14.dp, vertical = 8.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(6.dp),
                        ) {
                            Icon(Icons.Filled.AddCircle, null, tint = NL.onButton, modifier = Modifier.size(18.dp))
                            Text("+${egoc(coins)} EGOC ${if (r.saved) "won" else "to your wallet"}", fontSize = 15.sp, fontWeight = FontWeight.ExtraBold, color = NL.onButton)
                        }
                    }
                }
                if (r.saved && coins != null && coins > 0) {
                    Text("Sent together with your next wins, or a minute after your last one.", fontSize = 12.sp, color = NL.soft, textAlign = TextAlign.Center)
                }
                r.coinNote?.let { Text(it, fontSize = 12.sp, color = Brand.warning, textAlign = TextAlign.Center) }
                r.me?.let { me ->
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        GameStat("Today", "${grouped(me.points)} pts", Color.White, Modifier.weight(1f))
                        GameStat("Earned today", "${egoc(me.earned)} EGOC", NL.lime, Modifier.weight(1f))
                    }
                }
            }
        }
        Row(Modifier.fillMaxWidth().padding(top = 4.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            if (r.stars < 3) {
                GameButton("Try for 3 stars", Modifier.weight(1f), primary = false) {
                    g.restart()
                }
            }
            if (last) {
                GameButton("Done", Modifier.weight(1f)) { g.leaveResult() }
            } else {
                GameButton("Next level", Modifier.weight(1f)) { g.select(g.idx + 1) }
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun PotSheet(g: NodeLinkGame, address: String) {
    val sheet = rememberModalBottomSheetState(skipPartiallyExpanded = false)
    ModalBottomSheet(onDismissRequest = { g.showPot = false }, sheetState = sheet, containerColor = NL.ink) {
        Column(
            Modifier.fillMaxWidth().verticalScroll(rememberScrollState()).padding(horizontal = 16.dp).padding(bottom = 24.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Text("Today's pot", fontSize = 20.sp, fontWeight = FontWeight.ExtraBold, color = Color.White)
            val day = g.day
            if (day != null) {
                PotCard(g, day)
                TopCard(g, day, address)
                HistoryCard(g, day)
            }
        }
    }
}

@Composable
private fun Panel(content: @Composable () -> Unit) {
    val shape = RoundedCornerShape(20.dp)
    Column(
        Modifier.fillMaxWidth().clip(shape).background(NL.panel).border(1.dp, NL.line, shape).padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) { content() }
}

@Composable
private fun PanelLabel(text: String) {
    Text(text, fontSize = 10.sp, fontWeight = FontWeight.Bold, letterSpacing = 2.sp, color = NL.dim)
}

@Composable
private fun PotCard(g: NodeLinkGame, day: NodeLink.Day) {
    val earned = g.me?.earned ?: 0L
    val share = if (day.dailyCap > 0) earned.toFloat() / day.dailyCap else 0f
    val perEgoc = day.pointsPerEgoc ?: 100
    Panel {
        if (day.noPot) {
            PanelLabel("PAID TODAY")
            Row(verticalAlignment = Alignment.Bottom, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                Text(egoc(day.paidUegoc ?: 0L, 0), fontSize = 32.sp, fontWeight = FontWeight.Black, color = Color.White)
                Text(
                    day.ceilingUegoc?.let { "of ${egoc(it, 0)} EGOC for all players" } ?: "EGOC to all players",
                    fontSize = 15.sp, fontWeight = FontWeight.ExtraBold, color = NL.lime, modifier = Modifier.padding(bottom = 5.dp),
                )
            }
            Text(
                "$perEgoc points = 1 EGOC, ${if (day.mode == "chain") "sent a few wins at a time" else "sent after every win"} · max ${egoc(day.dailyCap, 0)} EGOC per wallet a day · paid from the game pool set aside from the Ecosystem",
                fontSize = 12.sp, color = NL.dim,
            )
        } else {
            PanelLabel("COINS LEFT TODAY")
            Row(verticalAlignment = Alignment.Bottom, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                Text(egoc(day.leftUegoc ?: day.potUegoc, 0), fontSize = 32.sp, fontWeight = FontWeight.Black, color = Color.White)
                Text("of ${egoc(day.potUegoc, 0)} EGOC", fontSize = 15.sp, fontWeight = FontWeight.ExtraBold, color = NL.lime, modifier = Modifier.padding(bottom = 5.dp))
            }
            Text(
                "$perEgoc points = 1 EGOC, sent after every win · max ${egoc(day.dailyCap, 0)} EGOC per wallet a day · new coins at 00:00 UTC",
                fontSize = 12.sp, color = NL.dim,
            )
        }
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            GameStat("Players", "${day.players}", Color.White, Modifier.weight(1f))
            GameStat("All points", grouped(day.totalPoints), Color.White, Modifier.weight(1f))
        }
        Text("You earned ${egoc(earned)} of ${egoc(day.dailyCap, 0)} EGOC today", fontSize = 11.sp, color = NL.dim)
        Box(Modifier.fillMaxWidth().height(6.dp).clip(CircleShape).background(NL.line)) {
            Box(Modifier.fillMaxWidth(share.coerceIn(0f, 1f)).fillMaxHeight().clip(CircleShape).background(Brush.horizontalGradient(listOf(NL.mint, NL.lime))))
        }
    }
}

@Composable
private fun TopCard(g: NodeLinkGame, day: NodeLink.Day, address: String) {
    Panel {
        PanelLabel("HIGH SCORES TODAY")
        if (g.top.isEmpty()) Text("No one has played today yet. Be the first.", fontSize = 13.sp, color = NL.dim)
        g.top.take(20).forEachIndexed { i, p ->
            val mine = p.address == address
            Row(
                Modifier.fillMaxWidth().clip(RoundedCornerShape(10.dp)).background(if (mine) NL.lime.copy(alpha = 0.1f) else Color.Transparent)
                    .padding(horizontal = 8.dp, vertical = 6.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                Text(medal(i), fontSize = 13.sp, fontWeight = FontWeight.Bold, color = NL.dim, modifier = Modifier.width(28.dp))
                Column(Modifier.weight(1f)) {
                    Text(NodeLink.short(p.address), fontSize = 13.sp, fontFamily = FontFamily.Monospace, color = if (mine) NL.lime else NL.soft, maxLines = 1)
                    if (mine) Text("You", fontSize = 11.sp, fontWeight = FontWeight.Bold, color = NL.lime)
                }
                Column(horizontalAlignment = Alignment.End) {
                    Text("${grouped(p.points)} pts", fontSize = 15.sp, fontWeight = FontWeight.Bold, color = Color.White)
                    val u = p.uegoc
                    if (u != null && u > 0) Text("+${egoc(u)} EGOC", fontSize = 11.sp, fontWeight = FontWeight.Bold, color = NL.lime)
                }
            }
        }
        val me = g.me
        val rank = me?.rank
        if (me != null && rank != null && rank > minOf(20, g.top.size)) {
            Row(
                Modifier.fillMaxWidth().clip(RoundedCornerShape(10.dp)).background(NL.lime.copy(alpha = 0.1f)).padding(horizontal = 8.dp, vertical = 6.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                Text("#$rank", fontSize = 13.sp, fontWeight = FontWeight.Bold, color = NL.dim, modifier = Modifier.width(28.dp))
                Text("You · ${NodeLink.short(me.address)}", fontSize = 13.sp, fontFamily = FontFamily.Monospace, color = NL.lime, modifier = Modifier.weight(1f))
                Text("${grouped(me.points)} pts", fontSize = 15.sp, fontWeight = FontWeight.Bold, color = Color.White)
            }
        }
    }
}

@Composable
private fun HistoryCard(g: NodeLinkGame, day: NodeLink.Day) {
    Panel {
        PanelLabel("YOUR COINS")
        val history = g.me?.history ?: emptyList()
        if (history.isEmpty()) Text("Win a level and its coins reach your wallet in seconds.", fontSize = 13.sp, color = NL.dim)
        history.forEach { h ->
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                Text(
                    if (h.isHop) "Block Hop · ${dayLabel(h.day)}" else h.level?.let { "Level ${it + 1} · ${dayLabel(h.day)}" } ?: dayLabel(h.day),
                    fontSize = 13.sp, color = NL.soft, modifier = Modifier.weight(1f),
                )
                Text(if (h.isHop) "${grouped(h.points)} m" else "${grouped(h.points)} pts", fontSize = 13.sp, color = NL.dim, modifier = Modifier.padding(horizontal = 8.dp))
                PayoutLabel(h, day)
            }
        }
    }
}

internal fun holdNote(day: NodeLink.Day): String {
    val at = day.holdUntil ?: return ""
    val time = java.text.SimpleDateFormat("EEE HH:mm", java.util.Locale.ENGLISH).format(java.util.Date(at * 1000))
    return "Your wallet has to hold ${egoc(day.minBalanceUegoc, 0)} EGOC for 24 hours. Keep winning: your coins are sent ${if (day.mode == "chain") "with your first win after " else ""}$time."
}

@Composable
private fun PayoutLabel(h: NodeLink.Payout, day: NodeLink.Day) {
    when (h.status) {
        "paid" -> Text("+${egoc(h.uegoc)} EGOC", fontSize = 13.sp, fontWeight = FontWeight.Bold, color = NL.lime)
        "sent", "todo", "queued" -> Text("Sending ${egoc(h.uegoc)}…", fontSize = 13.sp, color = NL.mint)
        "low_balance" -> Text("Under ${egoc(day.minBalanceUegoc, 0)} EGOC", fontSize = 12.sp, color = Brand.warning)
        "holding" -> Text("Waits for the 24 hours", fontSize = 12.sp, color = Brand.warning)
        "unfunded" -> Text("Game wallet empty", fontSize = 12.sp, color = Brand.warning)
        else -> Text("Share too small", fontSize = 12.sp, color = NL.dim)
    }
}

@Composable
private fun IntroOverlay(g: NodeLinkGame) {
    val steps = listOf(
        "Tap a tile to turn it" to "Every tap turns a tile a quarter to the right.",
        "Light up every computer" to "Connect all computers to the glowing core. No loose cables.",
        "Fewer taps, more stars" to "Stars and bigger boards give more points.",
        if (GAME_EARNING) "Every win pays EGOC" to "100 points = 1 EGOC. The coins reach your wallet seconds after you finish a level."
        else "New levels every day" to "Fresh levels every day. Come back for a streak.",
    )
    val source = remember { MutableInteractionSource() }
    Box(
        Modifier.fillMaxSize().background(Color.Black.copy(alpha = 0.7f)).clickable(interactionSource = source, indication = null) {},
        contentAlignment = Alignment.Center,
    ) {
        val shape = RoundedCornerShape(24.dp)
        Column(
            Modifier
                .padding(24.dp)
                .clip(shape)
                .background(NL.panel)
                .border(1.dp, NL.line, shape)
                .verticalScroll(rememberScrollState())
                .padding(24.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp),
        ) {
            Text("HOW TO PLAY", fontSize = 10.sp, fontWeight = FontWeight.ExtraBold, letterSpacing = 2.5.sp, color = NL.lime.copy(alpha = 0.85f))
            Text("Node Link", fontSize = 26.sp, fontWeight = FontWeight.Black, color = Color.White)
            steps.forEachIndexed { i, (title, body) ->
                Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    Box(Modifier.size(30.dp).clip(RoundedCornerShape(10.dp)).background(NL.button), contentAlignment = Alignment.Center) {
                        Text("${i + 1}", fontSize = 15.sp, fontWeight = FontWeight.Black, color = NL.onButton)
                    }
                    Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                        Text(title, fontSize = 15.sp, fontWeight = FontWeight.SemiBold, color = Color.White)
                        Text(body, fontSize = 13.sp, color = NL.soft)
                    }
                }
            }
            val day = g.day
            if (GAME_EARNING && day != null) IntroEarnings(day)
            GameButton("Let's play", Modifier.fillMaxWidth().padding(top = 6.dp)) { g.closeIntro() }
        }
    }
}

@Composable
private fun IntroEarnings(day: NodeLink.Day) {
    val perEgoc = (day.pointsPerEgoc ?: 100).toLong()
    val pts = day.levels.map { NodeLink.points(it, 3, 0) }
    val low = (pts.minOrNull() ?: 0).toLong() * 1_000_000 / perEgoc
    val high = (pts.maxOrNull() ?: 0).toLong() * 1_000_000 / perEgoc
    val shape = RoundedCornerShape(14.dp)
    Column(
        Modifier.fillMaxWidth().clip(shape).background(NL.ink.copy(alpha = 0.6f)).border(1.dp, NL.line, shape).padding(12.dp),
        verticalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        Text("WHAT YOU CAN EARN", fontSize = 10.sp, fontWeight = FontWeight.ExtraBold, letterSpacing = 2.sp, color = NL.dim)
        if (day.open) {
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                IntroFigure("${egoc(low, 1)}–${egoc(high, 1)}", "EGOC a level with 3 stars", Modifier.weight(1f))
                IntroFigure(egoc(day.dailyCap, 0), "EGOC most a day, both games", Modifier.weight(1f))
                IntroFigure("+50%", "after 5 days in a row", Modifier.weight(1f))
            }
            val pool = if (day.noPot) {
                "paid from " + (day.ceilingUegoc?.let { "the game pool, up to ${egoc(it, 0)} EGOC a day for all players" } ?: "the game pool")
            } else {
                "${egoc(day.potUegoc, 0)} EGOC pot a day, shared with Block Hop"
            }
            Text("$perEgoc points = 1 EGOC · levels never run out · needs ${egoc(day.minBalanceUegoc, 0)} EGOC in the wallet · $pool", fontSize = 12.sp, color = NL.dim)
        } else {
            Text("Coins aren't open on this network yet. Wins still count for the top list.", fontSize = 13.sp, color = Brand.warning)
        }
    }
}

@Composable
private fun IntroFigure(value: String, label: String, modifier: Modifier) {
    Column(modifier, verticalArrangement = Arrangement.spacedBy(2.dp)) {
        Text(value, fontSize = 16.sp, fontWeight = FontWeight.ExtraBold, color = NL.lime, maxLines = 1, overflow = TextOverflow.Ellipsis)
        Text(label, fontSize = 11.sp, color = NL.soft)
    }
}

private fun countdown(endsAt: Long, now: Long): String {
    val s = maxOf(0L, endsAt - now)
    return String.format(Locale.US, "%02d:%02d:%02d", s / 3600, (s % 3600) / 60, s % 60)
}

private fun dayLabel(d: Int): String {
    val f = SimpleDateFormat("MMM d", Locale.US)
    f.timeZone = TimeZone.getTimeZone("UTC")
    return f.format(Date(d.toLong() * 86_400_000L))
}
