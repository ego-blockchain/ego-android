package com.egoblockchain.wallet.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.consumeWindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.AccountBalanceWallet
import androidx.compose.material.icons.automirrored.filled.Chat
import androidx.compose.material.icons.filled.Cloud
import androidx.compose.material.icons.filled.Explore
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material.icons.filled.SportsEsports
import androidx.compose.material3.Badge
import androidx.compose.material3.BadgedBox
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.NavigationBarItemDefaults
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.egoblockchain.wallet.AppModel
import kotlinx.coroutines.delay

private enum class Tab(val title: String, val icon: ImageVector) {
    WALLET("Wallet", Icons.Filled.AccountBalanceWallet),
    STORAGE("Storage", Icons.Filled.Cloud),
    EXPLORER("Explorer", Icons.Filled.Explore),
    CHAT("Chat", Icons.AutoMirrored.Filled.Chat),
    GAME("Game", Icons.Filled.SportsEsports),
    SETTINGS("Settings", Icons.Filled.Settings),
}

@Composable
fun MainTabs(model: AppModel, state: AppModel.State) {
    var tab by rememberSaveable { mutableStateOf(Tab.WALLET) }
    var tabsShown by rememberSaveable { mutableStateOf(true) }
    var chatDeep by rememberSaveable { mutableStateOf(false) }
    val context = androidx.compose.ui.platform.LocalContext.current
    val askAlerts = androidx.activity.compose.rememberLauncherForActivityResult(androidx.activity.result.contract.ActivityResultContracts.RequestPermission()) { }
    LaunchedEffect(Unit) {
        val prefs = context.getSharedPreferences("ego.alerts.ask", android.content.Context.MODE_PRIVATE)
        if (android.os.Build.VERSION.SDK_INT >= 33 && !prefs.getBoolean("asked", false) &&
            androidx.core.content.ContextCompat.checkSelfPermission(context, android.Manifest.permission.POST_NOTIFICATIONS) != android.content.pm.PackageManager.PERMISSION_GRANTED
        ) {
            prefs.edit().putBoolean("asked", true).apply()
            askAlerts.launch(android.Manifest.permission.POST_NOTIFICATIONS)
        }
    }
    LaunchedEffect(model.alertTarget) {
        when (model.alertTarget) {
            is com.egoblockchain.wallet.AlertTarget.Chat -> tab = Tab.CHAT
            com.egoblockchain.wallet.AlertTarget.Chats -> {
                tab = Tab.CHAT
                model.alertTarget = null
            }
            com.egoblockchain.wallet.AlertTarget.Wallet -> {
                tab = Tab.WALLET
                model.alertTarget = null
            }
            null -> {}
        }
    }
    LaunchedEffect(state.address, tab) {
        if (tab == Tab.CHAT) return@LaunchedEffect
        while (true) {
            model.messenger.refresh()
            delay(60_000)
        }
    }
    val unread = model.messenger.totalUnread
    Scaffold(
        containerColor = Brand.ink,
        bottomBar = {
            if ((tab != Tab.GAME || tabsShown) && !(tab == Tab.CHAT && chatDeep)) {
                NavigationBar(containerColor = Brand.card, tonalElevation = 0.dp) {
                    Tab.entries.forEach { t ->
                        NavigationBarItem(
                            selected = tab == t,
                            onClick = { tab = t },
                            icon = {
                                if (t == Tab.CHAT && unread > 0) {
                                    BadgedBox(badge = { Badge(containerColor = ChatColors.pink, contentColor = Brand.ink) { Text(if (unread > 99) "99+" else "$unread") } }) {
                                        Icon(t.icon, null)
                                    }
                                } else {
                                    Icon(t.icon, null)
                                }
                            },
                            label = { Text(t.title, fontSize = 10.sp, maxLines = 1) },
                            colors = NavigationBarItemDefaults.colors(
                                selectedIconColor = Brand.ink,
                                selectedTextColor = Brand.lime,
                                indicatorColor = Brand.lime,
                                unselectedIconColor = Brand.muted,
                                unselectedTextColor = Brand.muted,
                            ),
                        )
                    }
                }
            }
        },
    ) { padding ->
        Box(Modifier.fillMaxSize().padding(padding).consumeWindowInsets(padding)) {
            when (tab) {
                Tab.WALLET -> WalletScreen(model, state)
                Tab.SETTINGS -> SettingsScreen(model, state)
                Tab.GAME -> GamesTab(model, state, tabsShown) { tabsShown = !tabsShown }
                Tab.CHAT -> ChatTab(model, state) { chatDeep = it }
                Tab.STORAGE -> StorageTab(model, state)
                Tab.EXPLORER -> ExplorerTab(model)
                else -> NotYet(tab)
            }
        }
    }
    CodeGateDialog(model.codeGate, model.authenticator)
}

@Composable
private fun NotYet(tab: Tab) {
    Column(Modifier.fillMaxSize().padding(16.dp), verticalArrangement = Arrangement.spacedBy(16.dp)) {
        PageTitle(tab.title)
        Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
            Column(horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(12.dp)) {
                Icon(tab.icon, null, tint = Brand.lime, modifier = Modifier.size(48.dp))
                Text("${tab.title} is coming to Android", color = Brand.text, style = MaterialTheme.typography.titleMedium)
                Text(
                    "It works in the iPhone app and Ego Desktop today and is being brought over to this app next.",
                    color = Brand.muted, textAlign = TextAlign.Center, style = MaterialTheme.typography.bodySmall,
                )
            }
        }
    }
}
