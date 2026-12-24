package com.egoblockchain.wallet.ui

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.CubicBezierEasing
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.KeyboardArrowDown
import androidx.compose.material.icons.filled.KeyboardArrowUp
import androidx.compose.material.icons.filled.Star
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.draw.scale
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.rotate
import androidx.compose.ui.graphics.drawscope.translate
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.egoblockchain.egokit.Amount
import com.egoblockchain.wallet.AppModel
import com.egoblockchain.wallet.GameStore
import com.egoblockchain.wallet.Haptics
import kotlinx.coroutines.delay
import java.util.Locale
import kotlin.math.cos
import kotlin.math.pow
import kotlin.math.sin
import kotlin.random.Random

object NL {
    val ink = Color(0.020f, 0.031f, 0.024f)
    val tile = Color(0.055f, 0.082f, 0.071f)
    val tileOn = Color(0.067f, 0.114f, 0.086f)
    val edge = Color(0.102f, 0.149f, 0.129f)
    val bed = Color(0.094f, 0.129f, 0.114f)
    val bedOn = Color(0.122f, 0.227f, 0.094f)
    val off = Color(0.204f, 0.267f, 0.235f)
    val lime = Color(0.714f, 0.953f, 0.416f)
    val mint = Color(0.369f, 0.918f, 0.831f)
    val teal = Color(0.176f, 0.831f, 0.749f)
    val gold = Color(0.961f, 0.843f, 0.431f)
    val soft = Color(0.62f, 0.72f, 0.67f)
    val dim = Color(0.37f, 0.47f, 0.42f)
    val panel = Color(0.047f, 0.071f, 0.059f)
    val line = Color(0.11f, 0.165f, 0.137f)
    val coral = Color(1.0f, 0.42f, 0.40f)
    val violet = Color(0.49f, 0.36f, 1.0f)
    val onButton = Color(0.04f, 0.07f, 0.02f)
    val button = Brush.verticalGradient(listOf(Color(0.78f, 0.97f, 0.52f), Color(0.6f, 0.85f, 0.31f)))
}

const val GAME_EARNING = true

fun egoc(uegoc: Long, digits: Int = 2): String = Amount.format(maxOf(0L, uegoc), digits)

fun grouped(n: Int): String = String.format(Locale.US, "%,d", n)

fun grouped(n: Long): String = String.format(Locale.US, "%,d", n)

enum class GameKind(val title: String, val icon: String) {
    NODE_LINK("Node Link", "🧩"),
    BLOCK_HOP("Block Hop", "🟢"),
}

@Composable
fun GamesTab(model: AppModel, state: AppModel.State, tabsShown: Boolean, onTabs: () -> Unit) {
    val context = LocalContext.current
    val store = remember { GameStore(context) }
    var kind by remember { mutableStateOf(GameKind.entries.firstOrNull { it.name == store.string("game.kind") } ?: GameKind.NODE_LINK) }
    val pick: (GameKind) -> Unit = {
        kind = it
        store.setString("game.kind", it.name)
    }
    when (kind) {
        GameKind.NODE_LINK -> NodeLinkScreen(model, state, kind, pick, tabsShown, onTabs)
        GameKind.BLOCK_HOP -> BlockHopScreen(model, state, kind, pick, tabsShown, onTabs)
    }
}

@Composable
fun GamePicker(selection: GameKind, onPick: (GameKind) -> Unit) {
    val view = LocalView.current
    Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
        GameKind.entries.forEach { kind ->
            val on = kind == selection
            Row(
                Modifier
                    .clip(CircleShape)
                    .then(if (on) Modifier.background(NL.button) else Modifier.background(NL.panel).border(1.dp, NL.line, CircleShape))
                    .clickable {
                        if (!on) {
                            Haptics.tap(view)
                            onPick(kind)
                        }
                    }
                    .padding(horizontal = 12.dp, vertical = 8.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(5.dp),
            ) {
                Text(kind.icon, fontSize = 14.sp)
                Text(kind.title, fontSize = 14.sp, fontWeight = FontWeight.ExtraBold, color = if (on) NL.ink else NL.soft, maxLines = 1)
            }
        }
    }
}

@Composable
fun GameTabsButton(shown: Boolean, onToggle: () -> Unit) {
    val view = LocalView.current
    IconButton(onClick = {
        Haptics.tap(view)
        onToggle()
    }) {
        Icon(if (shown) Icons.Filled.KeyboardArrowDown else Icons.Filled.KeyboardArrowUp, if (shown) "Hide the tabs" else "Show the tabs", tint = NL.lime)
    }
}

@Composable
fun GameButton(text: String, modifier: Modifier = Modifier, primary: Boolean = true, onClick: () -> Unit) {
    val view = LocalView.current
    val shape = RoundedCornerShape(14.dp)
    Box(
        modifier
            .height(46.dp)
            .clip(shape)
            .then(if (primary) Modifier.background(NL.button) else Modifier.background(NL.panel).border(1.dp, NL.line, shape))
            .clickable {
                Haptics.tap(view)
                onClick()
            }
            .padding(horizontal = 16.dp),
        contentAlignment = Alignment.Center,
    ) {
        Text(text, fontSize = 15.sp, fontWeight = FontWeight.ExtraBold, color = if (primary) NL.onButton else NL.soft, maxLines = 1, overflow = TextOverflow.Ellipsis)
    }
}

@Composable
fun StarRow(stars: Int, size: Dp = 12.dp, pop: Boolean = false) {
    val view = LocalView.current
    Row(horizontalArrangement = Arrangement.spacedBy(size * 0.15f)) {
        for (i in 0 until 3) {
            val lit = i < stars
            val grow = remember { Animatable(if (pop && lit) 0f else 1f) }
            if (pop && lit) {
                LaunchedEffect(Unit) {
                    delay((250 + i * 220).toLong())
                    if (i == 2) Haptics.firm(view) else Haptics.tap(view)
                    grow.animateTo(1f, spring(dampingRatio = 0.5f, stiffness = Spring.StiffnessMediumLow))
                }
            }
            Icon(
                Icons.Filled.Star,
                null,
                tint = if (lit) NL.gold else Color(0.14f, 0.19f, 0.17f),
                modifier = Modifier
                    .size(size)
                    .scale(0.2f + 0.8f * grow.value)
                    .rotate(-25f * (1f - grow.value))
                    .alpha(grow.value.coerceIn(0f, 1f)),
            )
        }
    }
}

private class Bit(val x: Float, val dx: Float, val dy: Float, val spin: Float, val color: Color, val delay: Float)

@Composable
fun ConfettiBurst(modifier: Modifier = Modifier) {
    val bits = remember {
        val colors = listOf(NL.lime, NL.mint, NL.gold, Color(0.9f, 1f, 0.984f))
        List(36) { i ->
            Bit(
                0.5f + Random.nextFloat() * 0.2f - 0.1f,
                Random.nextFloat() * 520f - 260f,
                -120f - Random.nextFloat() * 260f,
                Random.nextFloat() * 900f - 450f,
                colors[i % 4],
                Random.nextFloat() * 0.12f,
            )
        }
    }
    val clock = remember { Animatable(0f) }
    LaunchedEffect(Unit) { clock.animateTo(1.9f, tween(1900, easing = LinearEasing)) }
    Canvas(modifier.fillMaxSize()) {
        val t = clock.value
        if (t >= 1.9f) return@Canvas
        val unit = density
        for (b in bits) {
            val k = ((t - b.delay) / 1.6f).coerceIn(0f, 1f)
            if (k >= 1f) continue
            val e = 1f - (1f - k).toDouble().pow(2.2).toFloat()
            translate(size.width * b.x + b.dx * unit * e, size.height * 0.55f + b.dy * unit * e) {
                rotate(b.spin * e, pivot = Offset.Zero) {
                    drawRoundRect(
                        b.color.copy(alpha = 1f - e),
                        topLeft = Offset(-4f * unit, -6f * unit),
                        size = Size(8f * unit, 12f * unit),
                        cornerRadius = CornerRadius(2f * unit),
                    )
                }
            }
        }
    }
}

@Composable
fun CountUpPoints(target: Int, fontSize: androidx.compose.ui.unit.TextUnit = 44.sp) {
    val shown = remember { Animatable(0f) }
    LaunchedEffect(target) { shown.animateTo(target.toFloat(), tween(900, easing = CubicBezierEasing(0.33f, 1f, 0.68f, 1f))) }
    Text("+" + grouped(Math.round(shown.value)), fontSize = fontSize, fontWeight = FontWeight.Black, color = Color.White)
}

@Composable
fun PopIn(delayMs: Long = 0, content: @Composable () -> Unit) {
    val grow = remember { Animatable(0f) }
    LaunchedEffect(Unit) {
        delay(delayMs)
        grow.animateTo(1f, spring(dampingRatio = 0.55f, stiffness = Spring.StiffnessMediumLow))
    }
    Box(Modifier.scale(0.2f + 0.8f * grow.value).rotate(-25f * (1f - grow.value)).alpha(grow.value.coerceIn(0f, 1f))) { content() }
}

@Composable
fun GameStat(label: String, value: String, color: Color, modifier: Modifier = Modifier) {
    androidx.compose.foundation.layout.Column(
        modifier
            .clip(RoundedCornerShape(14.dp))
            .background(NL.panel)
            .border(1.dp, NL.line, RoundedCornerShape(14.dp))
            .padding(horizontal = 10.dp, vertical = 7.dp),
    ) {
        Text(label, fontSize = 11.sp, color = NL.dim)
        Text(value, fontSize = 13.sp, fontWeight = FontWeight.Bold, color = color, maxLines = 1, overflow = TextOverflow.Ellipsis)
    }
}

fun medal(i: Int): String = if (i < 3) listOf("🥇", "🥈", "🥉")[i] else "#${i + 1}"

@Composable
fun GameBackdrop(accent: Color = NL.mint, content: @Composable () -> Unit) {
    Box(Modifier.fillMaxSize().background(NL.ink)) {
        Canvas(Modifier.fillMaxSize()) {
            drawCircle(Brush.radialGradient(listOf(NL.lime.copy(alpha = 0.08f), Color.Transparent), center = Offset(size.width, 0f), radius = size.width * 1.1f), radius = size.width * 1.1f, center = Offset(size.width, 0f))
            drawCircle(Brush.radialGradient(listOf(accent.copy(alpha = 0.06f), Color.Transparent), center = Offset(0f, size.height), radius = size.width), radius = size.width, center = Offset(0f, size.height))
        }
        content()
    }
}

fun starPoints(cx: Float, cy: Float, r: Float, turn: Double): List<Offset> = (0 until 10).map { i ->
    val angle = i * Math.PI / 5 - Math.PI / 2 + turn
    val d = if (i % 2 == 0) r else r * 0.45f
    Offset(cx + cos(angle).toFloat() * d, cy + sin(angle).toFloat() * d)
}
