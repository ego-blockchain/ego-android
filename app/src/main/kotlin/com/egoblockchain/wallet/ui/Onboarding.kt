package com.egoblockchain.wallet.ui

import android.content.Intent
import android.net.Uri
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material3.Checkbox
import androidx.compose.material3.CheckboxDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.egoblockchain.egokit.RecoveryInput
import com.egoblockchain.wallet.AppModel
import com.egoblockchain.wallet.R
import com.egoblockchain.wallet.rememberDeviceAuth
import kotlinx.coroutines.launch

private enum class Step { WELCOME, CREATE, CONFIRM, RESTORE }

@Composable
fun Onboarding(model: AppModel) {
    var step by rememberSaveable { mutableStateOf(Step.WELCOME) }
    val fresh = remember { model.newPhrase() }
    val auth = rememberDeviceAuth()
    BackHandler(enabled = step != Step.WELCOME) {
        step = if (step == Step.CONFIRM) Step.CREATE else Step.WELCOME
    }
    Box(Modifier.fillMaxSize().safeDrawingPadding().imePadding()) {
        when (step) {
            Step.WELCOME -> Welcome(onCreate = { step = Step.CREATE }, onRestore = { step = Step.RESTORE })
            Step.CREATE -> Page("New wallet", onBack = { step = Step.WELCOME }) {
                SecureWindow()
                Text("Write down these 24 words", style = MaterialTheme.typography.headlineSmall, color = Brand.text)
                Text(
                    "They are the only way to get your wallet back if you lose this phone. Write them on paper in this order and keep them somewhere safe. Anyone who sees them can take your coins.",
                    color = Brand.muted, style = MaterialTheme.typography.bodyMedium,
                )
                PhraseGrid(fresh.second)
                PrimaryButton("I wrote them down") { step = Step.CONFIRM }
            }
            Step.CONFIRM -> ConfirmPhrase(fresh.second, onBack = { step = Step.CREATE }) { model.create(auth, fresh.first) }
            Step.RESTORE -> Restore(onBack = { step = Step.WELCOME }) { text -> model.restore(auth, text) }
        }
    }
}

@Composable
private fun Welcome(onCreate: () -> Unit, onRestore: () -> Unit) {
    val context = LocalContext.current
    var accepted by rememberSaveable { mutableStateOf(false) }
    Column(
        Modifier
            .fillMaxSize()
            .background(Brush.verticalGradient(listOf(Brand.lime.copy(alpha = 0.10f), Brand.ink, Brand.ink)))
            .padding(24.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Spacer(Modifier.weight(1f))
        Image(painterResource(R.drawable.ego_mark), null, Modifier.size(96.dp).clip(RoundedCornerShape(24.dp)))
        Spacer(Modifier.height(24.dp))
        Text(
            "Ego Wallet",
            fontSize = 42.sp,
            fontWeight = FontWeight.ExtraBold,
            style = MaterialTheme.typography.displaySmall.copy(brush = Brush.horizontalGradient(listOf(Brand.text, Brand.lime))),
        )
        Spacer(Modifier.height(12.dp))
        Text(
            "Hold EGOC, see your activity and send coins from your phone. Your keys never leave this phone.",
            color = Brand.muted, textAlign = TextAlign.Center, style = MaterialTheme.typography.bodyMedium,
        )
        Spacer(Modifier.height(20.dp))
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Pill("Quantum-safe")
            Pill("Private")
            Pill("Peer to peer")
        }
        Spacer(Modifier.weight(1f))
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            Checkbox(
                checked = accepted,
                onCheckedChange = { accepted = it },
                colors = CheckboxDefaults.colors(checkedColor = Brand.lime, checkmarkColor = Brand.ink, uncheckedColor = Brand.muted),
            )
            Column {
                Text("I agree to the Terms of Service and Privacy Policy.", color = Brand.muted, style = MaterialTheme.typography.bodySmall)
                Row {
                    TextButton(onClick = { context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse("https://egoblockchain.com/terms"))) }) {
                        Text("Terms", color = Brand.lime, fontSize = 13.sp)
                    }
                    TextButton(onClick = { context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse("https://egoblockchain.com/privacy"))) }) {
                        Text("Privacy", color = Brand.lime, fontSize = 13.sp)
                    }
                }
            }
        }
        Spacer(Modifier.height(8.dp))
        PrimaryButton("Create a new wallet", enabled = accepted, onClick = onCreate)
        Spacer(Modifier.height(12.dp))
        SecondaryButton("I already have a wallet", enabled = accepted, onClick = onRestore)
    }
}

@Composable
private fun Pill(text: String) {
    Text(
        text,
        color = Brand.text,
        fontSize = 12.sp,
        fontWeight = FontWeight.SemiBold,
        modifier = Modifier
            .clip(RoundedCornerShape(50))
            .background(Brand.raised)
            .padding(horizontal = 12.dp, vertical = 7.dp),
    )
}

@Composable
fun Page(title: String, onBack: (() -> Unit)?, content: @Composable () -> Unit) {
    Column(Modifier.fillMaxSize()) {
        Row(Modifier.fillMaxWidth().padding(horizontal = 4.dp, vertical = 4.dp), verticalAlignment = Alignment.CenterVertically) {
            if (onBack != null) {
                IconButton(onClick = onBack) { Icon(Icons.AutoMirrored.Filled.ArrowBack, "Back", tint = Brand.text) }
            } else {
                Spacer(Modifier.size(16.dp))
            }
            Text(title, style = MaterialTheme.typography.titleMedium, color = Brand.text)
        }
        Column(
            Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(horizontal = 20.dp, vertical = 8.dp),
            verticalArrangement = Arrangement.spacedBy(16.dp),
        ) { content() }
    }
}

@Composable
private fun ConfirmPhrase(words: List<String>, onBack: () -> Unit, onDone: suspend () -> String?) {
    val scope = rememberCoroutineScope()
    var busy by remember { mutableStateOf(false) }
    val positions = remember { (0 until 24).shuffled().take(3).sorted() }
    val answers = remember { mutableStateListOf("", "", "") }
    var problem by remember { mutableStateOf<String?>(null) }
    Page("Check your words", onBack) {
        Text("Type these words from your paper to make sure you have them right.", color = Brand.muted)
        positions.forEachIndexed { i, position ->
            EgoField(answers[i], { answers[i] = it.trim() }, "Word ${position + 1}", mono = true)
        }
        problem?.let { ProblemBanner(it) }
        PrimaryButton("Finish", enabled = !busy && answers.none { it.isBlank() }) {
            val wrong = positions.indices.firstOrNull { answers[it].lowercase() != words[positions[it]] }
            if (wrong != null) {
                problem = "Word ${positions[wrong] + 1} doesn't match. Check your paper and try again."
            } else {
                busy = true
                scope.launch {
                    problem = onDone()
                    busy = false
                }
            }
        }
    }
}

@Composable
private fun Restore(onBack: () -> Unit, onRestore: suspend (String) -> String?) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var busy by remember { mutableStateOf(false) }
    var text by remember { mutableStateOf("") }
    var problem by remember { mutableStateOf<String?>(null) }
    SecureWindow()
    Page("Restore", onBack) {
        EgoField(
            text, { text = it }, "Recovery phrase or raw seed",
            singleLine = false, minLines = 5, mono = true,
            trailing = {
                TextButton(onClick = { pasteText(context)?.let { text = it } }) { Text("Paste", color = Brand.lime) }
            },
        )
        NoteCard("Your 24 words, separated by spaces, or the Raw Seed (hex) from Ego Desktop's recovery screen: 64 characters, with or without the spaces.")
        problem?.let { ProblemBanner(it) }
        PrimaryButton("Restore wallet", enabled = !busy && RecoveryInput.looksComplete(text)) {
            busy = true
            scope.launch {
                problem = onRestore(text)
                busy = false
            }
        }
    }
}
