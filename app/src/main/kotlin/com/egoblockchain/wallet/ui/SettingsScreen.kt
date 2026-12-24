package com.egoblockchain.wallet.ui

import android.content.Intent
import android.net.Uri
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowRight
import androidx.compose.material.icons.automirrored.filled.OpenInNew
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.SegmentedButton
import androidx.compose.material3.SegmentedButtonDefaults
import androidx.compose.material3.SingleChoiceSegmentedButtonRow
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.egoblockchain.egokit.EgoChain
import com.egoblockchain.wallet.AppModel
import com.egoblockchain.wallet.BuildConfig
import com.egoblockchain.wallet.rememberDeviceAuth
import kotlinx.coroutines.launch

@OptIn(androidx.compose.material3.ExperimentalMaterial3Api::class)
@Composable
fun SettingsScreen(model: AppModel, state: AppModel.State) {
    val context = LocalContext.current
    val auth = rememberDeviceAuth()
    val scope = rememberCoroutineScope()
    var problem by remember { mutableStateOf<String?>(null) }
    var phrase by remember { mutableStateOf<List<String>?>(null) }
    var copied by remember { mutableStateOf(false) }
    var confirmReveal by remember { mutableStateOf(false) }
    var confirmLogOut by remember { mutableStateOf(false) }
    var path by rememberSaveable { mutableStateOf("") }
    DisposableEffect(Unit) { onDispose { phrase = null } }
    val pages = path.split('/').filter { it.isNotEmpty() }
    fun open(page: String) { path = (pages + page).joinToString("/") }
    fun back() { path = pages.dropLast(1).joinToString("/") }
    when (pages.lastOrNull()) {
        "market" -> { MarketScreen(model, state) { back() }; return }
        "governance" -> { GovernanceScreen(model, { open(it) }) { back() }; return }
        "staking" -> { StakingScreen(model, state) { back() }; return }
        "holds" -> { HoldsScreen(model) { back() }; return }
    }

    Column(
        Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(16.dp),
    ) {
        PageTitle("Settings")
        EgoCard {
            SectionLabel("Wallet")
            Text("Address on ${state.network.title}", color = Brand.muted, fontSize = 12.sp)
            Text(state.address, fontFamily = Mono, fontSize = 13.sp, color = Brand.text)
            Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                SecondaryButton(if (copied) "Copied" else "Copy address", Modifier.weight(1f)) {
                    copyText(context, "Ego address", state.address)
                    copied = true
                }
                if (phrase == null) {
                    SecondaryButton("Recovery phrase", Modifier.weight(1f), color = Brand.warning) { confirmReveal = true }
                }
            }
            phrase?.let {
                SecureWindow()
                PhraseGrid(it)
                TextButton(onClick = { phrase = null }) { Text("Hide recovery phrase", color = Brand.muted) }
            }
            problem?.let { ProblemBanner(it) }
        }
        AuthenticatorCard(model, state.address)
        EgoCard {
            SectionLabel("More")
            LinkRow("Staking", Icons.AutoMirrored.Filled.KeyboardArrowRight) { open("staking") }
            LinkRow("Governance", Icons.AutoMirrored.Filled.KeyboardArrowRight) { open("governance") }
            LinkRow("P2P Trade", Icons.AutoMirrored.Filled.KeyboardArrowRight) { open("market") }
        }
        EgoCard {
            SectionLabel("Network")
            SingleChoiceSegmentedButtonRow(Modifier.fillMaxWidth()) {
                EgoChain.entries.forEachIndexed { i, chain ->
                    SegmentedButton(
                        selected = state.network == chain,
                        onClick = { model.setNetwork(chain) },
                        shape = SegmentedButtonDefaults.itemShape(i, EgoChain.entries.size),
                        colors = SegmentedButtonDefaults.colors(
                            activeContainerColor = Brand.lime,
                            activeContentColor = Brand.ink,
                            inactiveContainerColor = Brand.raised,
                            inactiveContentColor = Brand.text,
                        ),
                    ) { Text(chain.title) }
                }
            }
            Text(
                "The same 24 words work on both. Each has its own address, coins and history.",
                color = Brand.muted, fontSize = 12.sp,
            )
            InfoRow("Connected through", state.gatewayHost ?: "Not connected yet", state.gatewayHost != null)
            Text(
                "Phones reach the Ego network through Ego Desktop computers that offer to act as gateways. Gateways only pass messages along. Your keys and signatures stay on this phone.",
                color = Brand.muted, fontSize = 12.sp,
            )
        }
        EgoCard {
            SectionLabel("About")
            LinkRow("Terms of Service") { model.stepOut(); context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse("https://egoblockchain.com/terms"))) }
            LinkRow("Privacy Policy") { model.stepOut(); context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse("https://egoblockchain.com/privacy"))) }
            InfoRow("Version", BuildConfig.VERSION_NAME, null)
        }
        SecondaryButton("Lock wallet") { model.lock() }
        SecondaryButton("Log out", color = Brand.danger) { confirmLogOut = true }
        Text(
            "Logging out removes the wallet from this phone. Your coins stay on the network; you'll need your 24 words or raw seed to log back in.",
            color = Brand.muted, fontSize = 12.sp,
        )
    }

    if (confirmReveal) {
        AlertDialog(
            onDismissRequest = { confirmReveal = false },
            containerColor = Brand.card,
            title = { Text("Show your 24 words?", color = Brand.text) },
            text = { Text("Make sure nobody can see your screen. Anyone who sees these words can take your coins.", color = Brand.muted) },
            confirmButton = {
                TextButton(onClick = {
                    confirmReveal = false
                    scope.launch {
                        when (val r = model.revealPhrase(auth)) {
                            is AppModel.Reveal.Words -> {
                                phrase = r.words
                                problem = null
                            }
                            AppModel.Reveal.Cancelled -> problem = null
                            is AppModel.Reveal.Problem -> problem = r.message
                        }
                    }
                }) { Text("Show", color = Brand.warning) }
            },
            dismissButton = { TextButton(onClick = { confirmReveal = false }) { Text("Cancel", color = Brand.text) } },
        )
    }
    if (confirmLogOut) {
        AlertDialog(
            onDismissRequest = { confirmLogOut = false },
            containerColor = Brand.card,
            title = { Text("Log out of Ego Wallet?", color = Brand.text) },
            text = { Text("This removes the wallet from this phone. Only do it if your 24 words or raw seed are written down. Without them the wallet is gone for good.", color = Brand.muted) },
            confirmButton = {
                TextButton(onClick = {
                    confirmLogOut = false
                    scope.launch { problem = model.logOut(auth) }
                }) { Text("Log out", color = Brand.danger) }
            },
            dismissButton = { TextButton(onClick = { confirmLogOut = false }) { Text("Cancel", color = Brand.text) } },
        )
    }
}

@Composable
private fun InfoRow(label: String, value: String, ok: Boolean?) {
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        Text(label, color = Brand.muted, modifier = Modifier.weight(1f), style = MaterialTheme.typography.bodySmall)
        if (ok != null) {
            Text("●", color = if (ok) Brand.mint else Brand.warning, fontSize = 9.sp)
            Spacer(Modifier.width(6.dp))
        }
        Text(value, color = Brand.text, fontWeight = FontWeight.SemiBold, fontSize = 13.sp, maxLines = 1)
    }
}

@Composable
private fun LinkRow(label: String, icon: androidx.compose.ui.graphics.vector.ImageVector = Icons.AutoMirrored.Filled.OpenInNew, onClick: () -> Unit) {
    Row(Modifier.fillMaxWidth().clickable(onClick = onClick).padding(vertical = 6.dp), verticalAlignment = Alignment.CenterVertically) {
        Text(label, color = Brand.text, fontWeight = FontWeight.SemiBold, modifier = Modifier.weight(1f))
        Icon(icon, null, tint = Brand.muted)
    }
}
