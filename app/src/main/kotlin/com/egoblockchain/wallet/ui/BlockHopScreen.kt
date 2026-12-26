package com.egoblockchain.wallet.ui

import com.egoblockchain.egokit.GameChain
import android.os.SystemClock
import android.graphics.Paint
import android.graphics.Typeface
import android.view.View
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.EmojiEvents
import androidx.compose.material.icons.filled.KeyboardArrowUp
import androidx.compose.material.icons.filled.Pause
import androidx.compose.material.icons.filled.Star
import androidx.compose.material.icons.filled.TouchApp
import androidx.compose.material.icons.filled.Warning
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.rotate
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleEventEffect
import androidx.lifecycle.viewModelScope
import com.egoblockchain.egokit.BlockHop
import com.egoblockchain.egokit.EgoChain
import com.egoblockchain.egokit.HopInputs
import com.egoblockchain.egokit.NodeLink
import com.egoblockchain.egokit.NodeLinkSaves
import com.egoblockchain.egokit.SplitMix64
import com.egoblockchain.wallet.AppModel
import com.egoblockchain.wallet.GameStore
import com.egoblockchain.wallet.Haptics
import com.egoblockchain.wallet.gameDay
import com.egoblockchain.wallet.gameHopFinish
import com.egoblockchain.wallet.gameHopStart
import com.egoblockchain.wallet.gameHopTop
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlin.math.PI
import kotlin.math.ceil
import kotlin.math.floor
import kotlin.math.sin
import kotlin.random.Random

class HopEngine(private val view: View, private val scope: CoroutineScope) {
    enum class Phase { READY, STARTING, PLAYING, PAUSED, OVER }

    sealed class Coins {
        data object Practice : Coins()
        data object Sending : Coins()
        data class Counted(val metres: Int, val uegoc: Long?, val note: String?) : Coins()
        data class Failed(val why: String) : Coins()
    }

    var game = BlockHop(1uL)
        private set
    var frame by mutableLongStateOf(0L)
        private set
    var phase by mutableStateOf(Phase.READY)
        private set
    var camera = 0.0
        private set
    var metres by mutableIntStateOf(0)
        private set
    var shield by mutableIntStateOf(0)
        private set
    var death by mutableStateOf<BlockHop.Death?>(null)
        private set
    var coins by mutableStateOf<Coins?>(null)
        private set
    var practiceNote by mutableStateOf<String?>(null)
        private set
    var me by mutableStateOf<NodeLink.Me?>(null)
        private set
    var ranks by mutableStateOf<NodeLink.HopRanks?>(null)
        private set
    var paying by mutableStateOf(false)
        private set
    private var run by mutableStateOf<NodeLink.HopRun?>(null)
    private var net = EgoChain.TESTNET
    private var address = ""
    private var shownFor: Pair<EgoChain, String>? = null
    private var inputs = HopInputs()
    private var target: Int? = null
    private var held: Int? = null
    private var anchored = false
    private var anchorFinger = 0.0
    private var anchorBall = 0.0
    private var last = 0L
    private var pending = 0.0
    var viewHeight = 700.0
    var onOver: (BlockHop) -> Unit = {}
    var onPaid: () -> Unit = {}
    var starter: suspend (EgoChain, String) -> NodeLink.HopRun = { n, a -> NodeLink.hopStart(n, a) }
    var finisher: suspend (EgoChain, String, String, HopInputs) -> NodeLink.HopResult = { n, a, r, i -> NodeLink.hopFinish(n, a, r, i) }

    private class Spare(val run: NodeLink.HopRun, val net: EgoChain, val address: String, val at: Long)

    private var spare: Spare? = null
    private var fetchingSpare = false
    private class Last(val run: String, val net: EgoChain, val address: String)

    private var lastRun: Last? = null
    private var attempt = 0
    var waitingForBlock by mutableStateOf(false)
        private set

    val earning: Boolean get() = run != null

    private fun lastRun(net: EgoChain, address: String): String? =
        lastRun?.takeIf { it.net == net && it.address == address }?.run

    private fun takeSpare(net: EgoChain, address: String): NodeLink.HopRun? {
        val s = spare ?: return null
        spare = null
        if (s.net != net || s.address != address || s.run.seedValue == null) return null
        return s.run.takeIf { GameChain.spareUsable(it.run, lastRun(net, address), SystemClock.elapsedRealtime() - s.at) }
    }

    fun prepare(net: EgoChain, address: String) {
        if (phase == Phase.READY && spare == null) fetchSpare(net, address)
    }

    private fun fetchSpare(n: EgoChain, a: String) {
        if (fetchingSpare || a.isEmpty()) return
        fetchingSpare = true
        val f = starter
        scope.launch {
            try {
                spare = Spare(f(n, a), n, a, SystemClock.elapsedRealtime())
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
            } finally {
                fetchingSpare = false
            }
        }
    }

    fun showFor(net: EgoChain, address: String): Boolean {
        val next = net to address
        if (shownFor == next) return false
        shownFor = next
        me = null
        return true
    }

    suspend fun play(earning: Boolean, address: String, net: EgoChain) {
        if (phase == Phase.STARTING) return
        if (phase == Phase.PAUSED) finishRun()
        phase = Phase.STARTING
        attempt += 1
        val mine = attempt
        waitingForBlock = false
        coins = null
        practiceNote = null
        ranks = null
        paying = false
        run = null
        this.net = net
        this.address = address
        showFor(net, address)
        var seed = Random.nextLong().toULong()
        if (seed == 0uL) seed = 1uL
        val ready = if (earning && address.isNotEmpty()) takeSpare(net, address) else null
        if (ready != null) {
            seed = ready.seedValue ?: seed
            run = ready
            paying = ready.paying ?: true
        } else if (earning && address.isNotEmpty()) {
            try {
                val r = GameChain.nextRun(
                    lastRun(net, address),
                    pause = {
                        if (attempt != mine) throw CancellationException()
                        waitingForBlock = true
                        delay(1_000)
                        if (attempt != mine) throw CancellationException()
                    },
                    fetch = { starter(net, address) },
                )
                if (attempt != mine) return
                val s = r?.seedValue
                if (r != null && s != null) {
                    seed = s
                    run = r
                    paying = r.paying ?: true
                } else if (r == null) {
                    practiceNote = "the network has no new block yet. Try again in a moment."
                }
            } catch (e: CancellationException) {
                if (attempt == mine) {
                    waitingForBlock = false
                    phase = Phase.READY
                }
                throw e
            } catch (e: Exception) {
                if (attempt != mine) return
                val why = e.message ?: "The game server didn't answer."
                practiceNote = if (why == "Not found") "the game server doesn't run Block Hop yet." else why
            }
        }
        game = BlockHop(seed)
        inputs = HopInputs()
        camera = 0.0
        metres = 0
        shield = 0
        death = null
        steer(null)
        last = 0L
        pending = 0.0
        phase = Phase.PLAYING
        frame += 1
        waitingForBlock = false
        val current = run
        if (current != null) lastRun = Last(current.run, net, address)
        if (earning && (current == null || GameChain.heightOfRun(current.run) == null)) fetchSpare(net, address)
    }

    fun steer(finger: Double?) {
        if (finger == null) {
            anchored = false
            target = null
            return
        }
        val gain = 1.4
        if (!anchored) {
            anchorFinger = finger
            anchorBall = game.x
            anchored = true
        }
        val wanted = anchorBall + (finger - anchorFinger) * gain
        val edge = wanted.coerceIn(0.0, BlockHop.WIDTH)
        if (edge != wanted) anchorBall = edge - (finger - anchorFinger) * gain
        target = Math.round(edge).toInt()
    }

    fun pause() {
        if (phase == Phase.STARTING) {
            attempt += 1
            waitingForBlock = false
            phase = Phase.READY
            return
        }
        if (phase != Phase.PLAYING) return
        steer(null)
        phase = Phase.PAUSED
    }

    fun resume() {
        if (phase != Phase.PAUSED) return
        last = 0L
        pending = 0.0
        phase = Phase.PLAYING
    }

    fun step(now: Long) {
        if (phase != Phase.PLAYING) return
        if (last == 0L) {
            last = now
            return
        }
        pending += minOf(0.25, (now - last) / 1_000_000_000.0)
        last = now
        val g = game
        var died = false
        while (pending >= BlockHop.DT && !died) {
            pending -= BlockHop.DT
            if (g.ticks % 2 == 0) held = target
            inputs.add(held)
            for (event in g.tick(held)) {
                when (event) {
                    BlockHop.Event.Bounce -> Haptics.tap(view)
                    BlockHop.Event.Crumble, BlockHop.Event.ShieldHit -> Haptics.firm(view)
                    BlockHop.Event.Star -> Haptics.success(view)
                    is BlockHop.Event.Died -> died = true
                }
            }
        }
        camera = maxOf(camera, g.y - viewHeight * 0.42)
        if (g.metres != metres) metres = g.metres
        val sh = if (g.shielded) {
            val left = g.shieldLeft
            ceil(left).toInt() * 2 + if (left < 1.5 && (left * 6).toInt() % 2 == 0) 1 else 0
        } else {
            0
        }
        if (sh != shield) shield = sh
        frame += 1
        if (died) {
            Haptics.warning(view)
            death = g.death
            phase = Phase.OVER
            onOver(g)
            finishRun()
        }
    }

    private fun finishRun() {
        val r = run
        if (r == null) {
            coins = Coins.Practice
            return
        }
        run = null
        val runs = inputs
        val n = net
        val a = address
        val f = finisher
        val mine = attempt
        coins = Coins.Sending
        if (GameChain.heightOfRun(r.run) != null) fetchSpare(net, address)
        scope.launch {
            try {
                val res = f(n, a, r.run, runs)
                if (res.payout != null || res.coins == "holding") onPaid()
                if (shownFor == n to a && (attempt == mine || res.me.earned >= (me?.earned ?: 0L))) me = res.me
                if (attempt != mine) return@launch
                ranks = res.rank
                var note: String? = if (res.paying == false) "Coins start when the game opens. This run counts for the top list." else null
                when (res.coins) {
                    "cap_reached" -> note = "You reached today's coin limit. New coins after 00:00 UTC."
                    "pot_empty" -> note = "Today's coins are all given out. New coins at 00:00 UTC."
                    "pool_empty" -> note = "The game pool has no coins left."
                    "day_limit" -> note = "Today's limit for all players is reached. New coins at 00:00 UTC."
                    "holding" -> note = "Your coins are sent once this wallet has held 100 EGOC for 24 hours."
                    "low_balance" -> note = "Hold 100 EGOC in this wallet to get coins."
                    "too_small" -> note = "Climb higher to earn coins: 10 m or more."
                }
                coins = Coins.Counted(res.metres, res.payout?.uegoc, note)
                if (res.payout != null) Haptics.success(view)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                if (attempt == mine) coins = Coins.Failed(e.message ?: "No answer.")
            }
        }
    }
}

data class HopZone(val name: String, val from: Int) {
    companion object {
        val all = listOf(HopZone("City", 0), HopZone("Clouds", 40), HopZone("Open sky", 120), HopZone("Space", 250))

        fun at(metres: Int): HopZone = all.lastOrNull { metres >= it.from } ?: all[0]
    }
}

@Composable
fun BlockHopScreen(model: AppModel, state: AppModel.State, kind: GameKind, onKind: (GameKind) -> Unit, tabsShown: Boolean, onTabs: () -> Unit) {
    val context = LocalContext.current
    val view = LocalView.current
    val store = remember { GameStore(context) }
    val scope = rememberCoroutineScope()
    val saves = remember(state.network, state.address) { NodeLinkSaves(store, state.network.key, state.address) }
    var best by remember(saves) { mutableIntStateOf(saves.hopBest()) }
    var newBest by remember { mutableStateOf(false) }
    var zoneShown by remember { mutableStateOf<HopZone?>(null) }
    var showTop by remember { mutableStateOf(false) }
    var day by remember { mutableStateOf<NodeLink.Day?>(null) }
    val net = state.network
    suspend fun loadDay() {
        if (!GAME_EARNING || model.state.value.address.isEmpty()) return
        try {
            day = model.gameDay(model.state.value.network)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
        }
    }
    val engine = remember {
        HopEngine(view, model.viewModelScope).apply {
            starter = { n, _ -> model.gameHopStart(n) }
            finisher = { n, _, run, inputs -> model.gameHopFinish(n, run, inputs) }
        }
    }
    engine.onOver = { g ->
        newBest = g.metres > best
        if (newBest) {
            best = g.metres
            saves.setHopBest(g.metres)
        }
    }
    engine.onPaid = {
        model.refresh()
        scope.launch { loadDay() }
    }
    LaunchedEffect(net, state.address) {
        if (engine.showFor(net, state.address)) day = null
        if (GAME_EARNING) engine.prepare(net, state.address)
        loadDay()
    }
    DisposableEffect(engine) { onDispose { engine.pause() } }
    LifecycleEventEffect(Lifecycle.Event.ON_PAUSE) { engine.pause() }
    LaunchedEffect(engine.phase) {
        if (engine.phase == HopEngine.Phase.PLAYING) {
            while (isActive) withFrameNanos { engine.step(it) }
        }
    }
    val zone = HopZone.at(engine.metres)
    val lastZone = remember { intArrayOf(0) }
    LaunchedEffect(zone) {
        val prev = lastZone[0]
        lastZone[0] = zone.from
        if (zone.from > prev && engine.phase == HopEngine.Phase.PLAYING) {
            Haptics.success(view)
            zoneShown = zone
            delay(2000)
            if (zoneShown == zone) zoneShown = null
        }
    }
    val play: () -> Unit = {
        newBest = false
        scope.launch { engine.play(GAME_EARNING, model.state.value.address, model.state.value.network) }
    }
    GameBackdrop(accent = NL.coral) {
        Column(Modifier.fillMaxSize().padding(horizontal = 12.dp).padding(bottom = 8.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Row(Modifier.padding(top = 4.dp), verticalAlignment = Alignment.CenterVertically) {
                GamePicker(kind, onKind)
                Spacer(Modifier.weight(1f))
                if (GAME_EARNING) {
                    IconButton(onClick = {
                        Haptics.tap(view)
                        engine.pause()
                        showTop = true
                    }) { Icon(Icons.Filled.EmojiEvents, "Top players", tint = NL.lime) }
                }
                GameTabsButton(tabsShown, onTabs)
            }
            val shape = RoundedCornerShape(22.dp)
            BoxWithConstraints(
                Modifier.weight(1f).fillMaxWidth().clip(shape).background(NL.panel.copy(alpha = 0.6f)).border(1.dp, NL.line, shape),
            ) {
                val density = LocalDensity.current
                val widthPx = with(density) { maxWidth.toPx() }
                val heightPx = with(density) { maxHeight.toPx() }
                val scale = widthPx / BlockHop.WIDTH
                engine.viewHeight = heightPx / scale
                val paint = remember {
                    Paint().apply {
                        isAntiAlias = true
                        typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
                        color = Color.White.copy(alpha = 0.35f).toArgb()
                    }
                }
                Canvas(
                    Modifier.fillMaxSize().pointerInput(engine, scale) {
                        awaitEachGesture {
                            val down = awaitFirstDown(requireUnconsumed = false)
                            if (engine.phase != HopEngine.Phase.PLAYING) return@awaitEachGesture
                            engine.steer(down.position.x / scale)
                            down.consume()
                            while (true) {
                                val event = awaitPointerEvent()
                                val change = event.changes.firstOrNull { it.id == down.id } ?: break
                                if (!change.pressed) break
                                engine.steer(change.position.x / scale)
                                change.consume()
                            }
                            engine.steer(null)
                        }
                    },
                ) {
                    engine.frame
                    paint.textSize = 10.sp.toPx()
                    drawHop(engine.game, engine.camera, paint)
                }
                Hud(engine, best)
                val shown = zoneShown
                if (shown != null && engine.phase == HopEngine.Phase.PLAYING) {
                    Column(Modifier.fillMaxWidth().padding(top = 70.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                        Text(shown.name, fontSize = 26.sp, fontWeight = FontWeight.ExtraBold, color = Brand.text)
                        Text("${shown.from} m", fontSize = 13.sp, fontWeight = FontWeight.Bold, color = NL.soft)
                    }
                }
                when (engine.phase) {
                    HopEngine.Phase.READY -> HopCard {
                        Text("Block Hop", fontSize = 28.sp, fontWeight = FontWeight.ExtraBold, color = Brand.text)
                        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                            Rule(Icons.Filled.TouchApp, NL.lime, "Drag to steer. The ball bounces on every block it lands on.")
                            Rule(Icons.Filled.KeyboardArrowUp, NL.coral, "The red line rises and takes the blocks below. Keep climbing: there's no top.")
                            Rule(Icons.Filled.Warning, NL.coral, "Spikes and spiked bars smash the ball. Gold blocks break after one bounce.")
                            Rule(Icons.Filled.Star, NL.gold, "A star shields the ball from spikes and bars for 6 seconds.")
                        }
                        if (GAME_EARNING) EarnBox(engine, day, state.balance)
                        GameButton("Play", Modifier.fillMaxWidth(), onClick = play)
                    }
                    HopEngine.Phase.STARTING -> HopCard {
                        CircularProgressIndicator(color = NL.lime)
                        Text(if (engine.waitingForBlock) "Waiting for the next block…" else "Starting…", color = NL.soft)
                    }
                    HopEngine.Phase.PAUSED -> HopCard {
                        Text("Paused", fontSize = 26.sp, fontWeight = FontWeight.ExtraBold, color = Brand.text)
                        Text("${engine.metres} m so far", color = NL.soft)
                        GameButton("Keep going", Modifier.fillMaxWidth()) { engine.resume() }
                        Text(
                            "Start over", fontSize = 15.sp, fontWeight = FontWeight.Bold, color = NL.soft,
                            modifier = Modifier.clip(RoundedCornerShape(10.dp)).clickable(onClick = play).padding(8.dp),
                        )
                    }
                    HopEngine.Phase.OVER -> HopCard {
                        Text(
                            when (engine.death) {
                                BlockHop.Death.SPIKES -> "Smashed on spikes"
                                BlockHop.Death.BAR -> "Smashed on a bar"
                                else -> when (engine.game.fall) {
                                    BlockHop.Fall.LINE -> "The red line caught up with you"
                                    BlockHop.Fall.MISSED_INTO_LINE -> "Missed a block and fell into the red line"
                                    BlockHop.Fall.MISSED -> "Missed a block and fell"
                                }
                            },
                            fontSize = 26.sp, fontWeight = FontWeight.ExtraBold, color = NL.coral, textAlign = TextAlign.Center,
                        )
                        Text("${engine.metres} m", fontSize = 44.sp, fontWeight = FontWeight.ExtraBold, color = Brand.text)
                        if (newBest && engine.metres > 0) {
                            Text("👑 New best", fontSize = 15.sp, fontWeight = FontWeight.ExtraBold, color = NL.gold)
                        } else {
                            Text("Best $best m", fontSize = 15.sp, color = NL.soft)
                        }
                        CoinsLine(engine)
                        val me = engine.me
                        val d = day
                        if (GAME_EARNING && me != null && d != null && d.open) {
                            Text("Today: ${egoc(me.earned)} of ${egoc(me.capUegoc ?: d.dailyCap, 0)} EGOC", fontSize = 12.sp, color = NL.dim)
                        }
                        val today = engine.ranks?.today
                        if (today != null) {
                            val ever = engine.ranks?.ever
                            Text(
                                "🏆 #${today.rank} today" + (ever?.let { " · #${it.rank} of all time" } ?: ""),
                                fontSize = 15.sp, fontWeight = FontWeight.Bold, color = NL.gold,
                                modifier = Modifier.clip(RoundedCornerShape(10.dp)).clickable { showTop = true }.padding(6.dp),
                            )
                        }
                        GameButton("Play again", Modifier.fillMaxWidth(), onClick = play)
                    }
                    HopEngine.Phase.PLAYING -> Unit
                }
            }
        }
    }
    if (showTop) {
        HopTopSheet(state.address, { model.gameHopTop(model.state.value.network) }) { showTop = false }
    }
}

@Composable
private fun Hud(engine: HopEngine, best: Int) {
    val view = LocalView.current
    Column(Modifier.fillMaxWidth()) {
        Row(
            Modifier.fillMaxWidth().padding(horizontal = 16.dp).padding(top = 12.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Text("${engine.metres} m", fontSize = 30.sp, fontWeight = FontWeight.ExtraBold, color = Brand.text)
            Spacer(Modifier.weight(1f))
            if (engine.phase == HopEngine.Phase.PLAYING) {
                Box(
                    Modifier.size(36.dp).clip(CircleShape).background(NL.panel.copy(alpha = 0.8f)).clickable {
                        Haptics.tap(view)
                        engine.pause()
                    },
                    contentAlignment = Alignment.Center,
                ) { Icon(Icons.Filled.Pause, "Pause", tint = NL.soft, modifier = Modifier.size(18.dp)) }
                if (GAME_EARNING && !engine.earning) {
                    Text(
                        "Practice", fontSize = 12.sp, fontWeight = FontWeight.ExtraBold, color = NL.dim,
                        modifier = Modifier.border(1.dp, NL.line, CircleShape).padding(horizontal = 8.dp, vertical = 4.dp),
                    )
                }
            }
            Text("👑 $best m", fontSize = 13.sp, fontWeight = FontWeight.Bold, color = NL.gold)
        }
        val shield = engine.shield
        if (shield > 0) {
            val blink = shield % 2 == 1
            Row(
                Modifier.padding(horizontal = 16.dp, vertical = 4.dp).clip(CircleShape)
                    .background(NL.gold.copy(alpha = if (blink) 0.55f else 1f)).padding(horizontal = 12.dp, vertical = 6.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                Icon(Icons.Filled.Star, null, tint = NL.ink, modifier = Modifier.size(16.dp))
                Text("Shield ${shield / 2}s", fontSize = 15.sp, fontWeight = FontWeight.ExtraBold, color = NL.ink)
            }
        }
    }
}

@Composable
private fun HopCard(content: @Composable ColumnScope.() -> Unit) {
    Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
        val shape = RoundedCornerShape(24.dp)
        Column(
            Modifier
                .padding(14.dp)
                .widthIn(max = 340.dp)
                .clip(shape)
                .background(NL.ink.copy(alpha = 0.92f))
                .border(1.dp, NL.line, shape)
                .verticalScroll(rememberScrollState())
                .padding(20.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(14.dp),
            content = content,
        )
    }
}

@Composable
private fun Rule(icon: ImageVector, tint: Color, text: String) {
    Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
        Icon(icon, null, tint = tint, modifier = Modifier.width(22.dp).size(18.dp))
        Text(text, fontSize = 13.sp, color = NL.soft)
    }
}

@Composable
private fun EarnBox(engine: HopEngine, day: NodeLink.Day?, balance: Long?) {
    val me = engine.me ?: day?.me
    val shape = RoundedCornerShape(14.dp)
    Column(
        Modifier.fillMaxWidth().clip(shape).background(NL.panel).border(1.dp, NL.line, shape).padding(12.dp),
        verticalArrangement = Arrangement.spacedBy(7.dp),
    ) {
        Text("EARN EGOC", fontSize = 10.sp, fontWeight = FontWeight.ExtraBold, letterSpacing = 2.sp, color = NL.dim)
        val perEgoc = (day?.pointsPerEgoc ?: 100).toLong()
        Text("1 EGOC for every $perEgoc m you climb", fontSize = 17.sp, fontWeight = FontWeight.ExtraBold, color = NL.lime)
        Text("A 250 m run pays ${egoc(250L * 1_000_000 / perEgoc)} EGOC, sent to your wallet when the run ends.", fontSize = 13.sp, color = NL.soft)
        if (day != null) {
            if (!day.open) {
                Text("Coins aren't open on this network yet. Runs still count for the top list.", fontSize = 13.sp, color = Brand.warning)
            } else {
                EarnRow("Up to", "${egoc(day.dailyCap, 0)} EGOC a day per wallet")
                if (me != null) {
                    val left = me.capLeftUegoc ?: maxOf(0L, day.dailyCap - me.earned)
                    EarnRow("Today", "${egoc(me.earned)} earned · ${egoc(left)} left")
                }
                val potLeft = day.leftUegoc
                if (day.noPot) {
                    EarnRow("Paid by", day.ceilingUegoc?.let { "the game pool, up to ${egoc(it, 0)} EGOC a day for all players" } ?: "the game pool")
                } else if (potLeft != null) {
                    EarnRow("Pot", "${egoc(potLeft, 0)} of ${egoc(day.potUegoc, 0)} EGOC left today, shared with Node Link")
                }
                if (balance != null && balance < day.minBalanceUegoc) {
                    Text(
                        "Your wallet needs at least ${egoc(day.minBalanceUegoc, 0)} EGOC to receive coins. It has ${egoc(balance)}.",
                        fontSize = 13.sp, color = Brand.warning,
                    )
                } else if (day.holdUntil != null) {
                    Text(holdNote(day), fontSize = 13.sp, color = Brand.warning)
                } else {
                    Text(
                        "Your wallet needs ${egoc(day.minBalanceUegoc, 0)} EGOC or more, held for 24 hours, to receive coins." + if (day.noPot) "" else " New pot every day at 00:00 UTC.",
                        fontSize = 12.sp, color = NL.dim,
                    )
                }
            }
        }
    }
}

@Composable
private fun EarnRow(label: String, text: String) {
    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        Text(label, fontSize = 12.sp, fontWeight = FontWeight.Bold, color = NL.dim, modifier = Modifier.width(52.dp))
        Text(text, fontSize = 13.sp, color = Brand.text)
    }
}

@Composable
private fun CoinsLine(engine: HopEngine) {
    when (val c = engine.coins) {
        HopEngine.Coins.Sending -> Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            CircularProgressIndicator(color = NL.lime, strokeWidth = 2.dp, modifier = Modifier.size(18.dp))
            Text("Checking the run…", fontSize = 15.sp, color = NL.soft)
        }
        is HopEngine.Coins.Counted -> {
            val u = c.uegoc
            if (u != null) {
                Text("+${egoc(u)} EGOC to your wallet", fontSize = 17.sp, fontWeight = FontWeight.ExtraBold, color = NL.lime, textAlign = TextAlign.Center)
            } else {
                Text(c.note ?: "This run earned no coins.", fontSize = 13.sp, color = NL.soft, textAlign = TextAlign.Center)
            }
        }
        is HopEngine.Coins.Failed -> Text("The run wasn't counted: ${c.why}", fontSize = 13.sp, color = Brand.warning, textAlign = TextAlign.Center)
        HopEngine.Coins.Practice -> if (GAME_EARNING) {
            Text(
                engine.practiceNote?.let { "Practice run, no coins: $it" } ?: "Practice run, no coins.",
                fontSize = 13.sp, color = NL.dim, textAlign = TextAlign.Center,
            )
        }
        null -> Unit
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun HopTopSheet(address: String, fetch: suspend () -> NodeLink.HopTop, onDismiss: () -> Unit) {
    var top by remember { mutableStateOf<NodeLink.HopTop?>(null) }
    var problem by remember { mutableStateOf<String?>(null) }
    var ever by remember { mutableStateOf(false) }
    val scope = rememberCoroutineScope()
    suspend fun load() {
        try {
            top = fetch()
            problem = null
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            val why = e.message ?: "No answer."
            problem = if (why == "Not found") "The game server doesn't run Block Hop yet." else why
        }
    }
    LaunchedEffect(Unit) { load() }
    ModalBottomSheet(onDismissRequest = onDismiss, containerColor = NL.ink) {
        Column(Modifier.fillMaxWidth().padding(horizontal = 20.dp).padding(bottom = 24.dp), verticalArrangement = Arrangement.spacedBy(14.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Icon(Icons.Filled.EmojiEvents, null, tint = NL.gold)
                Text("Top players", fontSize = 20.sp, fontWeight = FontWeight.ExtraBold, color = NL.gold)
            }
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                listOf(false to "Today", true to "All time").forEach { (value, label) ->
                    val on = ever == value
                    Box(
                        Modifier.weight(1f).clip(CircleShape)
                            .then(if (on) Modifier.background(NL.button) else Modifier.background(NL.panel).border(1.dp, NL.line, CircleShape))
                            .clickable { ever = value }
                            .padding(vertical = 9.dp),
                        contentAlignment = Alignment.Center,
                    ) { Text(label, fontSize = 14.sp, fontWeight = FontWeight.ExtraBold, color = if (on) NL.ink else NL.soft) }
                }
            }
            val t = top
            val p = problem
            when {
                t != null -> {
                    val list = if (ever) t.ever else t.today
                    val mine = if (ever) t.me?.ever else t.me?.today
                    if (mine != null) {
                        Row(
                            Modifier.fillMaxWidth().clip(RoundedCornerShape(14.dp)).background(NL.button).padding(horizontal = 14.dp, vertical = 10.dp),
                        ) {
                            Text("You", fontSize = 15.sp, fontWeight = FontWeight.ExtraBold, color = NL.ink, modifier = Modifier.weight(1f))
                            Text("#${mine.rank} · ${mine.metres} m", fontSize = 15.sp, fontWeight = FontWeight.ExtraBold, color = NL.ink)
                        }
                    }
                    if (list.isEmpty()) {
                        Text(
                            if (ever) "No runs yet. Be the first." else "Nobody has climbed today yet. Be the first.",
                            fontSize = 13.sp, color = NL.dim, textAlign = TextAlign.Center, modifier = Modifier.fillMaxWidth().padding(top = 20.dp),
                        )
                    }
                    LazyColumn(Modifier.heightIn(max = 440.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        itemsIndexed(list) { i, r -> HopRow(i + 1, r, r.address == address, ever) }
                    }
                    val players = if (ever) t.playersEver else t.playersToday
                    if (players != null && players > list.size) Text("$players players", fontSize = 12.sp, color = NL.dim)
                }
                p != null -> {
                    Text(p, fontSize = 13.sp, color = Brand.warning)
                    GameButton("Try again", Modifier.fillMaxWidth()) { scope.launch { load() } }
                }
                else -> Box(Modifier.fillMaxWidth().padding(top = 30.dp), contentAlignment = Alignment.Center) {
                    CircularProgressIndicator(color = NL.lime)
                }
            }
        }
    }
}

@Composable
private fun HopRow(rank: Int, r: NodeLink.HopRanked, me: Boolean, ever: Boolean) {
    val shape = RoundedCornerShape(12.dp)
    Row(
        Modifier.fillMaxWidth().clip(shape).background(NL.panel).border(1.dp, if (me) NL.lime.copy(alpha = 0.5f) else NL.line, shape)
            .padding(horizontal = 12.dp, vertical = 9.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Text(if (rank <= 3) listOf("🥇", "🥈", "🥉")[rank - 1] else "$rank", fontSize = 15.sp, fontWeight = FontWeight.ExtraBold, color = NL.soft, modifier = Modifier.width(30.dp))
        Text(
            if (me) "You" else NodeLink.short(r.address), fontSize = 15.sp, fontFamily = FontFamily.Monospace,
            fontWeight = if (me) FontWeight.Bold else FontWeight.Normal, color = if (me) NL.lime else Brand.text, modifier = Modifier.weight(1f),
        )
        val runs = r.runs
        if (runs != null && !ever) Text(if (runs == 1) "1 run" else "$runs runs", fontSize = 12.sp, color = NL.dim)
        Text("${r.metres} m", fontSize = 15.sp, fontWeight = FontWeight.ExtraBold, color = if (me) NL.lime else NL.gold)
    }
}

private fun DrawScope.drawHop(game: BlockHop, cam: Double, paint: Paint) {
    val s = (size.width / BlockHop.WIDTH).toFloat()
    val h = size.height
    fun px(x: Double): Float = (x * s).toFloat()
    fun py(y: Double): Float = (h - (y - cam) * s).toFloat()

    drawScenery(s, cam)

    val step = BlockHop.UNITS_PER_METRE * 10
    val base = 40 + BlockHop.BALL_RADIUS
    var mark = floor((cam - base) / step) * step + base
    val dashes = PathEffect.dashPathEffect(floatArrayOf(4.dp.toPx(), 6.dp.toPx()))
    while (py(mark) > -20f) {
        if (mark > base) {
            val y = py(mark)
            drawLine(Color.White.copy(alpha = 0.08f), Offset(0f, y), Offset(size.width, y), strokeWidth = 1.dp.toPx(), pathEffect = dashes)
            val metres = Math.round((mark - base) / BlockHop.UNITS_PER_METRE)
            drawContext.canvas.nativeCanvas.drawText("$metres m", 8.dp.toPx(), y - 8.dp.toPx() + paint.textSize / 3, paint)
        }
        mark += step
    }

    val fy = py(game.floor)
    if (fy < h) {
        drawRect(
            brush = Brush.verticalGradient(listOf(NL.coral.copy(alpha = 0.45f), NL.coral.copy(alpha = 0.12f)), startY = fy, endY = h),
            topLeft = Offset(0f, fy),
            size = Size(size.width, h - fy),
        )
        drawLine(NL.coral, Offset(0f, fy), Offset(size.width, fy), strokeWidth = 2.5f.dp.toPx())
    }

    for (bar in game.bars) {
        val y = py(bar.y)
        if (y < -20f || y > h + 20f) continue
        val fading = bar.fading
        val alpha = if (fading != null) maxOf(0.0, 1 - (game.ticks - fading).toDouble() / BlockHop.FADE_TICKS).toFloat() else 1f
        val bh = (BlockHop.BAR_HEIGHT * s).toFloat()
        val x0 = px(bar.x0)
        val x1 = px(bar.x1)
        drawRoundRect(color = NL.coral, topLeft = Offset(x0, y - bh / 2), size = Size(x1 - x0, bh), cornerRadius = CornerRadius(bh / 2), alpha = alpha)
        drawPath(spikes(x0, x1, y - bh / 2, true, s), color = NL.coral, alpha = alpha)
        drawPath(spikes(x0, x1, y + bh / 2, false, s), color = NL.coral, alpha = alpha)
    }

    for (star in game.stars) {
        val c = Offset(px(star.x), py(star.y))
        if (c.y < -30f || c.y > h + 30f) continue
        val pulse = 1 + 0.12f * sin(game.time * 5 + star.id).toFloat()
        val r = (BlockHop.STAR_RADIUS * s).toFloat() * pulse
        drawCircle(brush = Brush.radialGradient(listOf(NL.gold.copy(alpha = 0.45f), Color.Transparent), center = c, radius = r * 2), radius = r * 2, center = c)
        drawPath(polygon(starPoints(c.x, c.y, r, game.time * 0.8)), color = NL.gold)
        drawPath(polygon(starPoints(c.x, c.y, r * 0.45f, game.time * 0.8)), color = Color.White.copy(alpha = 0.7f))
    }

    for (b in game.blocks) {
        var top = py(b.y)
        if (top < -30f || top > h + 10f) continue
        var alpha = 1f
        var inset = 0f
        val fading = b.fading
        if (fading != null) {
            val t = minOf(1.0, (game.ticks - fading).toDouble() / BlockHop.FADE_TICKS)
            alpha = maxOf(0.0, 1 - t).toFloat()
            inset = (t * b.w * 0.2 * s).toFloat()
            top += (t * t * 18 * s).toFloat()
        }
        val left = px(b.left) + inset
        val right = px(b.right) - inset
        val bh = (BlockHop.BLOCK_HEIGHT * s).toFloat()
        val corner = CornerRadius(4 * s)
        val at = Offset(left, top)
        val box = Size(maxOf(0f, right - left), bh)
        when (b.kind) {
            BlockHop.Kind.PLAIN -> drawRoundRect(
                brush = Brush.verticalGradient(listOf(NL.lime, Color(0.45f, 0.70f, 0.22f)), startY = top, endY = top + bh),
                topLeft = at, size = box, cornerRadius = corner, alpha = alpha,
            )
            BlockHop.Kind.MOVING -> drawRoundRect(
                brush = Brush.verticalGradient(listOf(NL.mint, NL.teal), startY = top, endY = top + bh),
                topLeft = at, size = box, cornerRadius = corner, alpha = alpha,
            )
            BlockHop.Kind.CRUMBLING -> {
                drawRoundRect(color = NL.gold.copy(alpha = 0.85f), topLeft = at, size = box, cornerRadius = corner, alpha = alpha)
                drawRoundRect(
                    color = NL.ink.copy(alpha = 0.6f), topLeft = at, size = box, cornerRadius = corner, alpha = alpha,
                    style = Stroke(1.2f.dp.toPx(), pathEffect = PathEffect.dashPathEffect(floatArrayOf(3.dp.toPx(), 3.dp.toPx()))),
                )
            }
        }
        val sp = b.spikes
        if (sp != null) drawPath(spikes(px(b.left + sp.lower), px(b.left + sp.upper), top, true, s), color = NL.coral, alpha = alpha)
    }

    val c = Offset(px(game.x), py(game.y))
    val r = (BlockHop.BALL_RADIUS * s).toFloat()
    if (game.shielded) {
        val left = game.shieldLeft
        val on = left > 1.5 || (left * 8).toInt() % 2 == 0
        val ring = r * 1.75f
        drawCircle(
            brush = Brush.radialGradient(listOf(NL.gold.copy(alpha = if (on) 0.4f else 0.15f), Color.Transparent), center = c, radius = ring * 1.4f),
            radius = ring * 1.4f, center = c,
        )
        drawArc(
            color = NL.gold.copy(alpha = if (on) 1f else 0.35f),
            startAngle = -90f,
            sweepAngle = (360 * left * BlockHop.TICK_RATE / BlockHop.SHIELD_TICKS).toFloat(),
            useCenter = false,
            topLeft = Offset(c.x - ring, c.y - ring),
            size = Size(ring * 2, ring * 2),
            style = Stroke(3 * s, cap = StrokeCap.Round),
        )
    }
    drawCircle(brush = Brush.radialGradient(listOf(NL.lime.copy(alpha = 0.35f), Color.Transparent), center = c, radius = r * 1.9f), radius = r * 1.9f, center = c)
    drawCircle(
        brush = Brush.radialGradient(listOf(Color.White, NL.lime, Color(0.36f, 0.62f, 0.16f)), center = Offset(c.x - r * 0.35f, c.y - r * 0.35f), radius = r * 1.4f),
        radius = r, center = c,
    )
}

private fun polygon(points: List<Offset>): Path = Path().apply {
    points.forEachIndexed { i, p -> if (i == 0) moveTo(p.x, p.y) else lineTo(p.x, p.y) }
    close()
}

private fun spikes(x0: Float, x1: Float, y: Float, up: Boolean, s: Float): Path {
    val path = Path()
    val w = 8 * s
    val h = 9 * s * (if (up) -1 else 1)
    val count = maxOf(1, Math.round((x1 - x0) / w))
    val each = (x1 - x0) / count
    for (i in 0 until count) {
        val a = x0 + i * each
        path.moveTo(a, y)
        path.lineTo(a + each / 2, y + h)
        path.lineTo(a + each, y)
        path.close()
    }
    return path
}

private class Building(val x: Double, val w: Double, val h: Double, val seed: ULong)

private class SkyStop(val metres: Double, val top: FloatArray, val bottom: FloatArray)

private object HopScenery {
    val stops = listOf(
        SkyStop(0.0, floatArrayOf(0.05f, 0.09f, 0.16f), floatArrayOf(0.13f, 0.10f, 0.17f)),
        SkyStop(40.0, floatArrayOf(0.08f, 0.17f, 0.31f), floatArrayOf(0.15f, 0.25f, 0.39f)),
        SkyStop(120.0, floatArrayOf(0.14f, 0.08f, 0.30f), floatArrayOf(0.25f, 0.12f, 0.36f)),
        SkyStop(250.0, floatArrayOf(0.01f, 0.01f, 0.04f), floatArrayOf(0.04f, 0.03f, 0.09f)),
    )

    fun sky(metres: Double, top: Boolean): Color {
        val m = maxOf(0.0, metres)
        var i = 0
        while (i + 1 < stops.size && stops[i + 1].metres <= m) i += 1
        val a = if (top) stops[i].top else stops[i].bottom
        if (i + 1 >= stops.size) return Color(a[0], a[1], a[2])
        val b = if (top) stops[i + 1].top else stops[i + 1].bottom
        val t = minOf(1.0, (m - stops[i].metres) / (stops[i + 1].metres - stops[i].metres)).toFloat()
        return Color(a[0] + (b[0] - a[0]) * t, a[1] + (b[1] - a[1]) * t, a[2] + (b[2] - a[2]) * t)
    }

    private fun row(seed: ULong, low: Double, high: Double): List<Building> {
        val rng = SplitMix64(seed)
        val out = ArrayList<Building>()
        var x = -10.0
        while (x < BlockHop.WIDTH + 10) {
            val w = rng.double(24.0, 50.0)
            out.add(Building(x, w, rng.double(low, high), rng.next()))
            x += w + rng.double(0.0, 6.0)
        }
        return out
    }

    val back = row(11uL, 200.0, 480.0)
    val front = row(29uL, 110.0, 300.0)
}

private fun DrawScope.drawScenery(s: Float, cam: Double) {
    val u = BlockHop.UNITS_PER_METRE
    val viewH = size.height / s
    drawRect(Brush.verticalGradient(listOf(HopScenery.sky((cam + viewH) / u, true), HopScenery.sky(cam / u, false))))
    fun y(a: Double, f: Double): Float = (size.height - (a - cam) * f * s).toFloat()

    run {
        val f = 0.25
        val tile = 600.0
        val start = 90 * u
        val first = floor(cam / tile).toInt()
        val last = ceil((cam + viewH / f) / tile).toInt()
        if (last >= 0) {
            for (k in maxOf(0, first)..last) {
                val base = k * tile
                if (base + tile <= start) continue
                val rng = SplitMix64(k.toULong() * 0x9E3779B9uL + 7uL)
                val count = minOf(26, 3 + (maxOf(0.0, base - start) / 260).toInt())
                repeat(count) {
                    val a = base + rng.double(0.0, tile)
                    val x = (rng.double(0.0, BlockHop.WIDTH) * s).toFloat()
                    val r = (rng.double(0.6, 1.8) * s).toFloat()
                    val alpha = rng.double(0.25, 0.9).toFloat()
                    if (a > start) {
                        val p = Offset(x, y(a, f))
                        if (p.y > -4f && p.y < size.height + 4f) drawCircle(Color.White.copy(alpha = alpha), radius = r, center = p)
                    }
                }
            }
        }
    }

    val moon = Offset((BlockHop.WIDTH * 0.78 * s).toFloat(), y(175 * u, 0.3))
    if (moon.y > -60 * s && moon.y < size.height + 60 * s) {
        val r = 26 * s
        drawCircle(
            brush = Brush.radialGradient(listOf(Color(0.95f, 0.95f, 0.95f), Color(0.62f, 0.62f, 0.62f)), center = Offset(moon.x - r * 0.4f, moon.y - r * 0.4f), radius = r * 1.6f),
            radius = r, center = moon,
        )
        for ((dx, dy, cr) in listOf(Triple(-0.3f, 0.1f, 0.22f), Triple(0.25f, -0.2f, 0.15f), Triple(0.1f, 0.4f, 0.12f))) {
            drawCircle(Color(0.5f, 0.5f, 0.5f, 0.35f), radius = cr * r, center = Offset(moon.x + dx * r, moon.y + dy * r))
        }
    }
    val planet = Offset((BlockHop.WIDTH * 0.26 * s).toFloat(), y(265 * u, 0.3))
    if (planet.y > -120 * s && planet.y < size.height + 120 * s) {
        val r = 62 * s
        rotate((-0.25 * 180 / PI).toFloat(), pivot = planet) {
            drawOval(
                color = NL.gold.copy(alpha = 0.45f),
                topLeft = Offset(planet.x - r * 1.8f, planet.y - r * 0.38f),
                size = Size(r * 3.6f, r * 0.76f),
                style = Stroke(5 * s),
            )
        }
        drawCircle(
            brush = Brush.radialGradient(listOf(NL.coral, NL.violet, Color(0.12f, 0.06f, 0.25f)), center = Offset(planet.x - r * 0.4f, planet.y - r * 0.5f), radius = r * 1.7f),
            radius = r, center = planet,
        )
    }

    run {
        val f = 0.6
        val tile = 420.0
        val low = 25 * u
        val high = 170 * u
        val first = floor(cam / tile).toInt()
        val last = ceil((cam + viewH / f) / tile).toInt()
        if (last >= 0) {
            for (k in maxOf(0, first)..last) {
                val base = k * tile
                if (base + tile <= low || base >= high) continue
                val rng = SplitMix64(k.toULong() * 0x517CC1uL + 3uL)
                repeat(2) {
                    val a = base + rng.double(0.0, tile)
                    val cx = rng.double(-30.0, BlockHop.WIDTH + 30)
                    val w = rng.double(90.0, 170.0)
                    val alpha = rng.double(0.05, 0.12).toFloat()
                    if (a > low && a < high) {
                        val cy = y(a, f)
                        if (cy > -60 * s && cy < size.height + 60 * s) {
                            for (i in 0 until 4) {
                                val pw = w * rng.double(0.45, 0.7)
                                val ph = pw * rng.double(0.45, 0.6)
                                val pxv = cx - w / 2 + i * w / 4 + rng.double(-6.0, 6.0)
                                drawOval(
                                    Color.White.copy(alpha = alpha),
                                    topLeft = Offset((pxv * s).toFloat(), cy - (ph * s * 0.6).toFloat()),
                                    size = Size((pw * s).toFloat(), (ph * s).toFloat()),
                                )
                            }
                        }
                    }
                }
            }
        }
    }

    val city = listOf(Triple(HopScenery.back, 0.35, Color(0.08f, 0.11f, 0.17f)), Triple(HopScenery.front, 0.55, Color(0.05f, 0.07f, 0.11f)))
    for ((list, f, tone) in city) {
        if (y(0.0, f) <= -10f) continue
        for (b in list) {
            val top = y(b.h, f)
            if (top >= size.height) continue
            drawRect(tone, topLeft = Offset((b.x * s).toFloat(), top), size = Size((b.w * s).toFloat(), y(0.0, f) - top + 400 * s))
            if (f <= 0.5) continue
            val rng = SplitMix64(b.seed)
            var wy = 12.0
            while (wy < b.h - 8) {
                var wx = 6.0
                while (wx < b.w - 8) {
                    if (rng.double(0.0, 1.0) < 0.28) {
                        val alpha = rng.double(0.25, 0.7).toFloat()
                        drawRect(NL.gold.copy(alpha = alpha), topLeft = Offset(((b.x + wx) * s).toFloat(), y(b.h - wy, f)), size = Size(4 * s, 5 * s))
                    }
                    wx += 9
                }
                wy += 13
            }
        }
    }
}
