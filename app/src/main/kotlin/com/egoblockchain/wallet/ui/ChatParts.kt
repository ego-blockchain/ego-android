package com.egoblockchain.wallet.ui

import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.AutoAwesome
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.ContentCopy
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.egoblockchain.wallet.MessengerStore
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale

object ChatColors {
    val violet = Color(0.49f, 0.36f, 1.0f)
    val amber = Color(1.0f, 0.71f, 0.24f)
    val sky = Color(0.27f, 0.78f, 1.0f)
    val pink = Color(1.0f, 0.42f, 0.78f)
    val glow = Brush.linearGradient(listOf(violet, sky))
    val ai = Brush.linearGradient(listOf(amber, Brand.lime))
    val code = Color(0.05f, 0.06f, 0.10f)

    fun of(address: String): Color {
        var h = 0
        for (c in address) h = (h * 31 + c.code) % 360
        return Color.hsv(h.toFloat(), 0.55f, 0.95f)
    }
}

@Composable
fun ProfileInitial(name: String, address: String, size: Dp) {
    val base = ChatColors.of(address)
    val letter = (name.ifEmpty { address.drop(5) }).take(1).uppercase()
    Box(
        Modifier.size(size).clip(CircleShape).background(Brush.linearGradient(listOf(base, base.copy(alpha = 0.55f))))
            .border(1.dp, Color.White.copy(alpha = 0.2f), CircleShape),
        contentAlignment = Alignment.Center,
    ) {
        Text(letter, color = Color.White, fontWeight = FontWeight.Black, fontSize = (size.value * 0.43f).sp)
    }
}

@Composable
fun AvatarImage(dataURL: String, name: String, address: String, size: Dp = 46.dp) {
    val image = remember(dataURL) { if (dataURL.isEmpty()) null else MessengerStore.image(dataURL)?.asImageBitmap() }
    if (image != null) {
        Image(
            image, null, contentScale = ContentScale.Crop,
            modifier = Modifier.size(size).clip(CircleShape).border(1.dp, Color.White.copy(alpha = 0.2f), CircleShape),
        )
    } else {
        ProfileInitial(name, address, size)
    }
}

@Composable
fun EgoAIBadge(size: Dp = 36.dp) {
    Box(Modifier.size(size).clip(CircleShape).background(ChatColors.ai), contentAlignment = Alignment.Center) {
        Icon(Icons.Filled.AutoAwesome, null, tint = Brand.ink, modifier = Modifier.size(size * 0.5f))
    }
}

fun dayOf(ts: Long): LocalDate = Instant.ofEpochSecond(ts).atZone(ZoneId.systemDefault()).toLocalDate()

@Composable
fun DayDivider(ts: Long) {
    val day = dayOf(ts)
    val today = LocalDate.now()
    val label = when (day) {
        today -> "Today"
        today.minusDays(1) -> "Yesterday"
        else -> day.format(DateTimeFormatter.ofPattern("EEEE d MMM", Locale.getDefault()))
    }
    Box(Modifier.fillMaxWidth().padding(vertical = 10.dp), contentAlignment = Alignment.Center) {
        Text(
            label, color = Brand.muted, fontSize = 11.sp, fontWeight = FontWeight.Bold,
            modifier = Modifier.clip(RoundedCornerShape(50)).background(Brand.raised).padding(horizontal = 12.dp, vertical = 5.dp),
        )
    }
}

private val keywords = setOf(
    "let", "var", "const", "func", "fn", "function", "def", "class", "struct", "enum", "impl", "trait", "interface",
    "return", "if", "else", "for", "while", "in", "match", "switch", "case", "break", "continue", "import", "from",
    "pub", "use", "mod", "async", "await", "try", "catch", "throw", "throws", "guard", "self", "Self", "this",
    "true", "false", "nil", "null", "None", "Some", "Ok", "Err", "mut", "static", "public", "private", "new",
    "type", "where", "do", "loop", "and", "or", "not", "elif", "lambda", "pass", "yield", "contract", "mapping",
    "uint", "uint256", "address", "string", "bool", "int", "u64", "i64", "u8", "String", "Vec",
)

fun highlight(code: String): AnnotatedString = buildAnnotatedString {
    var i = 0
    fun emit(s: String, color: Color) = withStyle(SpanStyle(color = color)) { append(s) }
    while (i < code.length) {
        val c = code[i]
        if ((c == '/' && i + 1 < code.length && code[i + 1] == '/') || c == '#') {
            var j = i
            while (j < code.length && code[j] != '\n') j++
            emit(code.substring(i, j), Color(0.45f, 0.52f, 0.62f))
            i = j
        } else if (c == '"' || c == '\'' || c == '`') {
            var j = i + 1
            while (j < code.length && code[j] != c && code[j] != '\n') j += if (code[j] == '\\') 2 else 1
            j = minOf(j + 1, code.length)
            emit(code.substring(i, j), Color(0.98f, 0.78f, 0.45f))
            i = j
        } else if (c.isDigit()) {
            var j = i
            while (j < code.length && (code[j].isDigit() || code[j] == '.' || code[j] == '_' || code[j] == 'x' || code[j] in 'a'..'f' || code[j] in 'A'..'F')) j++
            emit(code.substring(i, j), ChatColors.pink)
            i = j
        } else if (c.isLetter() || c == '_') {
            var j = i
            while (j < code.length && (code[j].isLetterOrDigit() || code[j] == '_')) j++
            val word = code.substring(i, j)
            val isCall = j < code.length && code[j] == '('
            emit(word, if (keywords.contains(word)) ChatColors.violet else if (isCall) ChatColors.sky else if (word.first().isUpperCase()) Brand.mint else Brand.text)
            i = j
        } else {
            emit(c.toString(), Brand.text.copy(alpha = 0.85f))
            i++
        }
    }
}

@Composable
fun CodeBlock(language: String, code: String) {
    val context = LocalContext.current
    var copied by remember { mutableStateOf(false) }
    Column(
        Modifier.widthIn(max = 300.dp).clip(RoundedCornerShape(14.dp)).background(ChatColors.code)
            .border(1.dp, ChatColors.violet.copy(alpha = 0.35f), RoundedCornerShape(14.dp)),
    ) {
        Row(
            Modifier.fillMaxWidth().background(Color.White.copy(alpha = 0.05f)).padding(horizontal = 12.dp, vertical = 7.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(language.ifEmpty { "code" }, color = Brand.muted, fontSize = 11.sp, fontWeight = FontWeight.Black, fontFamily = Mono)
            Spacer(Modifier.weight(1f))
            Row(
                Modifier.clickable {
                    copyText(context, "Code", code)
                    copied = true
                },
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(4.dp),
            ) {
                Icon(if (copied) Icons.Filled.Check else Icons.Filled.ContentCopy, null, tint = ChatColors.sky, modifier = Modifier.size(13.dp))
                Text(if (copied) "Copied" else "Copy", color = ChatColors.sky, fontSize = 11.sp, fontWeight = FontWeight.Bold)
            }
        }
        Box(Modifier.horizontalScroll(rememberScrollState()).padding(12.dp)) {
            Text(highlight(code), fontFamily = Mono, fontSize = 13.sp)
        }
    }
}
