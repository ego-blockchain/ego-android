package com.egoblockchain.wallet.ui

import android.content.Intent
import android.net.Uri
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
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.FilterQuality
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.withResumed
import com.egoblockchain.egokit.Totp
import com.egoblockchain.wallet.AppModel
import com.egoblockchain.wallet.Authenticator
import com.egoblockchain.wallet.CodeGate
import com.egoblockchain.wallet.R
import com.egoblockchain.wallet.rememberDeviceAuth
import kotlinx.coroutines.launch

@Composable
fun LockScreen(model: AppModel, state: AppModel.State) {
    val auth = rememberDeviceAuth()
    val scope = rememberCoroutineScope()
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    LaunchedEffect(Unit) {
        lifecycle.withResumed { }
        model.unlock(auth)
    }
    Column(
        Modifier
            .fillMaxSize()
            .background(Brush.verticalGradient(listOf(Brand.lime.copy(alpha = 0.10f), Brand.ink, Brand.ink)))
            .safeDrawingPadding()
            .padding(24.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Spacer(Modifier.weight(1f))
        Image(painterResource(R.drawable.ego_mark), null, Modifier.size(96.dp).clip(RoundedCornerShape(24.dp)))
        Spacer(Modifier.height(22.dp))
        Text(
            "Ego Wallet",
            fontSize = 38.sp,
            fontWeight = FontWeight.ExtraBold,
            style = MaterialTheme.typography.displaySmall.copy(brush = Brush.horizontalGradient(listOf(Brand.text, Brand.lime))),
        )
        if (state.address.isNotEmpty()) {
            Spacer(Modifier.height(8.dp))
            Text(
                shortAddress(state.address),
                fontFamily = Mono, fontSize = 13.sp, color = Brand.muted,
                modifier = Modifier.clip(RoundedCornerShape(50)).background(Brand.raised).padding(horizontal = 12.dp, vertical = 6.dp),
            )
        }
        state.lockProblem?.let {
            Spacer(Modifier.height(16.dp))
            ProblemBanner(it)
        }
        Spacer(Modifier.weight(1f))
        if (state.seedMissing) {
            PrimaryButton("Restore wallet") { model.deleteWallet() }
        } else {
            PrimaryButton(if (state.unlocking) "Unlocking…" else "Unlock", enabled = !state.unlocking) {
                scope.launch { model.unlock(auth) }
            }
            Spacer(Modifier.height(12.dp))
            Text("Quantum-safe · Your keys stay on this phone", color = Brand.muted.copy(alpha = 0.8f), fontSize = 12.sp)
        }
    }
}

@Composable
fun CodeGateDialog(gate: CodeGate, auth: Authenticator) {
    val request = gate.pending ?: return
    var entered by remember(request) { mutableStateOf("") }
    var problem by remember(request) { mutableStateOf<String?>(null) }
    AlertDialog(
        onDismissRequest = { gate.finish(false) },
        containerColor = Brand.card,
        title = {
            Text(if (request.action == Authenticator.Action.SEND) "Confirm this payment" else "Confirm it's you", color = Brand.text)
        },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                Text("Enter the 6-digit code from your authenticator app.", color = Brand.muted)
                EgoField(entered, { v -> entered = v.filter { it.isDigit() }.take(Totp.DIGITS) }, "Code", number = true, mono = true)
                problem?.let { ProblemBanner(it) }
            }
        },
        confirmButton = {
            TextButton(enabled = entered.length == Totp.DIGITS, onClick = {
                when (val r = auth.check(entered)) {
                    Authenticator.Check.Ok -> gate.finish(true)
                    Authenticator.Check.Wrong -> {
                        problem = "Wrong code."
                        entered = ""
                    }
                    Authenticator.Check.Reused -> {
                        problem = "That code was already used. Wait for the next one."
                        entered = ""
                    }
                    is Authenticator.Check.Locked -> problem = "Too many wrong codes. Try again in ${r.minutes} min."
                }
            }) { Text("Confirm", color = Brand.lime) }
        },
        dismissButton = { TextButton(onClick = { gate.finish(false) }) { Text("Cancel", color = Brand.text) } },
    )
}

@Composable
fun AuthenticatorCard(model: AppModel, address: String) {
    val auth = model.authenticator
    val context = LocalContext.current
    var setupSecret by remember { mutableStateOf<ByteArray?>(null) }
    var turningOff by remember { mutableStateOf(false) }
    var entered by remember { mutableStateOf("") }
    var problem by remember { mutableStateOf<String?>(null) }
    var copied by remember { mutableStateOf(false) }
    val busy = setupSecret != null || turningOff
    LaunchedEffect(busy) { auth.waitForCode("card", busy) }
    DisposableEffect(Unit) { onDispose { auth.waitForCode("card", false) } }

    EgoCard {
        SectionLabel("Authenticator app")
        Text(
            if (auth.enabled) {
                "On. Sending and showing your 24 words need a code from your authenticator app."
            } else {
                "Google Authenticator, Authy or any app with 6-digit codes. Works offline, no account needed. Codes on a second device protect best."
            },
            color = Brand.muted, fontSize = 12.sp,
        )
        val secret = setupSecret
        when {
            secret != null -> {
                val uri = remember(secret) { Totp.setupUri(secret, address) }
                val qr = remember(uri) { qrBitmap(uri, 400)?.asImageBitmap() }
                TextButton(onClick = {
                    model.stepOut()
                    runCatching { context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(uri))) }
                        .onFailure { problem = "No authenticator app on this phone. Scan the code with another device or type the key." }
                }) { Text("Add to an authenticator app on this phone", color = Brand.lime, fontWeight = FontWeight.SemiBold) }
                if (qr != null) {
                    Box(Modifier.clip(RoundedCornerShape(12.dp)).background(Color.White).padding(8.dp)) {
                        Image(qr, "Authenticator setup code", Modifier.size(180.dp), filterQuality = FilterQuality.None)
                    }
                }
                Text("Or scan this with an authenticator app on another device. Can't scan? Enter this key:", color = Brand.muted, fontSize = 12.sp)
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(Totp.base32(secret), fontFamily = Mono, fontSize = 12.sp, color = Brand.text, modifier = Modifier.weight(1f))
                    TextButton(onClick = {
                        copyText(context, "Authenticator key", Totp.base32(secret), sensitive = true)
                        copied = true
                    }) { Text(if (copied) "Copied" else "Copy", color = Brand.lime) }
                }
                Text("Then type the code it shows.", color = Brand.muted, fontSize = 12.sp)
                EgoField(entered, { v -> entered = v.filter { it.isDigit() }.take(Totp.DIGITS) }, "6-digit code", number = true, mono = true)
                Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    PrimaryButton("Turn on", Modifier.weight(1f), enabled = entered.length == Totp.DIGITS) {
                        if (auth.turnOn(secret, entered)) {
                            setupSecret = null
                            entered = ""
                            problem = null
                        } else {
                            problem = "That code does not match. Check the time on your devices and try the newest code."
                            entered = ""
                        }
                    }
                    SecondaryButton("Cancel", Modifier.weight(1f)) {
                        setupSecret = null
                        problem = null
                    }
                }
                Text(
                    "Keep the key somewhere safe. If you lose the device with your codes, you need it or your 24 words to get back in.",
                    color = Brand.warning, fontSize = 11.sp,
                )
            }
            turningOff -> {
                EgoField(entered, { v -> entered = v.filter { it.isDigit() }.take(Totp.DIGITS) }, "6-digit code", number = true, mono = true)
                Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    SecondaryButton("Turn off", Modifier.weight(1f), enabled = entered.length == Totp.DIGITS, color = Brand.danger) {
                        when (val r = auth.turnOff(entered)) {
                            Authenticator.Check.Ok -> {
                                turningOff = false
                                entered = ""
                                problem = null
                            }
                            Authenticator.Check.Wrong -> {
                                problem = "Wrong code."
                                entered = ""
                            }
                            Authenticator.Check.Reused -> {
                                problem = "That code was already used. Wait for the next one."
                                entered = ""
                            }
                            is Authenticator.Check.Locked -> problem = "Too many wrong codes. Try again in ${r.minutes} min."
                        }
                    }
                    SecondaryButton("Cancel", Modifier.weight(1f)) {
                        turningOff = false
                        entered = ""
                        problem = null
                    }
                }
            }
            auth.enabled -> SecondaryButton("Turn off") {
                turningOff = true
                entered = ""
                problem = null
            }
            else -> PrimaryButton("Turn on") {
                setupSecret = Totp.newSecret()
                entered = ""
                problem = null
                copied = false
            }
        }
        problem?.let { ProblemBanner(it) }
    }
}

@Composable
fun AuthReminderDialog(model: AppModel, onSetUp: () -> Unit) {
    var show by remember { mutableStateOf(model.authenticator.reminderDue()) }
    if (!show) return
    AlertDialog(
        onDismissRequest = {
            model.authenticator.snoozeReminder(7)
            show = false
        },
        containerColor = Brand.card,
        title = { Text("Protect your wallet", color = Brand.text) },
        text = {
            Text(
                "Turn on an authenticator app such as Google Authenticator. Payments and showing your 24 words will then also need a 6-digit code.",
                color = Brand.muted, textAlign = TextAlign.Start,
            )
        },
        confirmButton = {
            TextButton(onClick = {
                model.authenticator.snoozeReminder(1)
                show = false
                onSetUp()
            }) { Text("Set up", color = Brand.lime) }
        },
        dismissButton = {
            TextButton(onClick = {
                model.authenticator.snoozeReminder(7)
                show = false
            }) { Text("Later", color = Brand.text) }
        },
    )
}

@Composable
fun SetupSheetContent(model: AppModel, address: String, onDone: () -> Unit) {
    Column(
        Modifier.fillMaxWidth().padding(horizontal = 20.dp).padding(bottom = 28.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp),
    ) {
        Text("Authenticator app", style = MaterialTheme.typography.headlineSmall, color = Brand.text)
        Text("Adds a 6-digit code to payments and to showing your 24 words", color = Brand.muted, fontSize = 13.sp)
        AuthenticatorCard(model, address)
        PrimaryButton(if (model.authenticator.enabled) "Done" else "Not now", onClick = onDone)
    }
}
