package com.egoblockchain.wallet.ui

import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Typography
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.sp

object Brand {
    val ink = Color(0.020f, 0.027f, 0.047f)
    val card = Color(0.055f, 0.075f, 0.106f)
    val raised = Color(0.086f, 0.110f, 0.149f)
    val text = Color(0.961f, 0.973f, 0.988f)
    val muted = Color(0.604f, 0.651f, 0.729f)
    val lime = Color(0.824f, 0.922f, 0.169f)
    val mint = Color(0f, 0.898f, 0.690f)
    val danger = Color(1f, 0.361f, 0.478f)
    val warning = Color(1f, 0.690f, 0.125f)
    val line = Color(1f, 1f, 1f, 0.08f)
}

private val scheme = darkColorScheme(
    primary = Brand.lime,
    onPrimary = Brand.ink,
    secondary = Brand.mint,
    onSecondary = Brand.ink,
    background = Brand.ink,
    onBackground = Brand.text,
    surface = Brand.card,
    onSurface = Brand.text,
    surfaceVariant = Brand.raised,
    onSurfaceVariant = Brand.muted,
    surfaceContainer = Brand.card,
    surfaceContainerHigh = Brand.raised,
    surfaceContainerHighest = Brand.raised,
    outline = Brand.line,
    outlineVariant = Brand.line,
    error = Brand.danger,
    onError = Brand.ink,
)

private val type = Typography(
    displaySmall = TextStyle(fontWeight = FontWeight.Bold, fontSize = 36.sp, letterSpacing = (-0.5).sp),
    headlineSmall = TextStyle(fontWeight = FontWeight.Bold, fontSize = 24.sp),
    titleMedium = TextStyle(fontWeight = FontWeight.SemiBold, fontSize = 17.sp),
    bodyMedium = TextStyle(fontSize = 15.sp),
    bodySmall = TextStyle(fontSize = 13.sp),
    labelSmall = TextStyle(fontWeight = FontWeight.SemiBold, fontSize = 11.sp, letterSpacing = 1.sp),
)

val Mono = FontFamily.Monospace

@Composable
fun EgoTheme(content: @Composable () -> Unit) {
    MaterialTheme(colorScheme = scheme, typography = type, content = content)
}
