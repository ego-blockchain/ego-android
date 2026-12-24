@file:OptIn(ExperimentalMaterial3Api::class, ExperimentalFoundationApi::class)

package com.egoblockchain.wallet.ui

import android.view.ViewGroup
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.filled.ArrowForward
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Cancel
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Home
import androidx.compose.material.icons.filled.HourglassTop
import androidx.compose.material.icons.filled.Info
import androidx.compose.material.icons.filled.Language
import androidx.compose.material.icons.filled.Lock
import androidx.compose.material.icons.filled.NorthEast
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.filled.VerifiedUser
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import com.egoblockchain.egokit.Amount
import com.egoblockchain.egokit.ContractArgs
import com.egoblockchain.egokit.ContractCalls
import com.egoblockchain.egokit.EoSites
import com.egoblockchain.wallet.AppModel
import com.egoblockchain.wallet.EoApproval
import com.egoblockchain.wallet.EoSendDetails
import com.egoblockchain.wallet.ExplorerPage
import com.egoblockchain.wallet.ExplorerSecurity
import com.egoblockchain.wallet.ExplorerTabs
import kotlinx.coroutines.delay

private val suggestions = listOf("egoblockchain.com", "wikipedia.org", "github.com")

private val ExplorerSecurity.icon: ImageVector
    get() = when (this) {
        ExplorerSecurity.Checking -> Icons.Filled.HourglassTop
        is ExplorerSecurity.Eo -> Icons.Filled.VerifiedUser
        is ExplorerSecurity.Secure -> Icons.Filled.Lock
    }

private val ExplorerSecurity.tint: Color
    get() = when (this) {
        ExplorerSecurity.Checking -> Brand.muted
        is ExplorerSecurity.Eo -> if (info.checkedBy > 1) Brand.lime else Brand.warning
        is ExplorerSecurity.Secure -> Brand.mint
    }

@Composable
fun ExplorerTab(model: AppModel) {
    val tabs = model.explorer
    val context = LocalContext.current
    var showTabs by rememberSaveable { mutableStateOf(false) }
    val file = tabs.shareFile
    LaunchedEffect(file) {
        if (file != null) {
            tabs.shareFile = null
            sendFileExternally(context, model, file, file.name)
        }
    }
    if (showTabs) {
        TabsGrid(tabs) { showTabs = false }
    } else {
        val page = tabs.current
        key(page.id) {
            PageView(
                page = page,
                tabCount = tabs.all.size,
                onTabs = {
                    page.snapshot()
                    showTabs = true
                },
                onNewTab = { tabs.add() },
                onCloseTab = { tabs.close(page) },
            )
        }
    }
}

@Composable
private fun PageView(page: ExplorerPage, tabCount: Int, onTabs: () -> Unit, onNewTab: () -> Unit, onCloseTab: () -> Unit) {
    val focus = remember { FocusRequester() }
    var typing by remember { mutableStateOf(false) }
    DisposableEffect(page.id) {
        page.visible = true
        onDispose { page.hidden() }
    }
    LaunchedEffect(page.id) {
        if (page.focusOnShow) {
            page.focusOnShow = false
            delay(350)
            runCatching { focus.requestFocus() }
        }
    }
    BackHandler(enabled = page.canGoBack) { page.webView.goBack() }
    Column(Modifier.fillMaxSize().background(Brand.ink)) {
        Bar(page, tabCount, focus, typing, { typing = it }, onTabs, onNewTab, onCloseTab)
        Box(Modifier.fillMaxSize()) {
            AndroidView(
                factory = { ctx ->
                    page.context.baseContext = ctx
                    (page.webView.parent as? ViewGroup)?.removeView(page.webView)
                    page.webView
                },
                onRelease = { v ->
                    (v.parent as? ViewGroup)?.removeView(v)
                    page.context.baseContext = v.context.applicationContext
                },
                modifier = Modifier.fillMaxSize().alpha(if (page.shownUrl == null) 0f else 1f),
            )
            if (page.shownUrl == null) StartPage(page)
            if (page.loading) {
                LinearProgressIndicator(
                    progress = { page.progress },
                    modifier = Modifier.fillMaxWidth().height(2.dp),
                    color = Brand.lime,
                    trackColor = Color.Transparent,
                )
            }
            val text = page.status ?: page.notice
            if (text != null) {
                Row(
                    Modifier
                        .align(Alignment.BottomCenter)
                        .padding(16.dp)
                        .clip(RoundedCornerShape(50))
                        .background(Brand.raised)
                        .border(1.dp, Brand.line, RoundedCornerShape(50))
                        .padding(horizontal = 16.dp, vertical = 10.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    if (page.status != null) CircularProgressIndicator(Modifier.size(14.dp), color = Brand.lime, strokeWidth = 2.dp)
                    Text(text, color = Brand.text, fontSize = 13.sp, fontWeight = FontWeight.SemiBold)
                }
            }
        }
    }
    val security = page.security
    if (page.showSecurity && security != null) {
        ModalBottomSheet(onDismissRequest = { page.showSecurity = false }, containerColor = Brand.ink) {
            SecuritySheet(security)
        }
    }
    page.approval?.let { request ->
        ModalBottomSheet(
            onDismissRequest = { page.answer(false) },
            sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true),
            containerColor = Brand.ink,
        ) {
            ApprovalSheet(request) { page.answer(it) }
        }
    }
    page.dialog?.let { d ->
        AlertDialog(
            onDismissRequest = { d.done(false) },
            title = { Text(EoSites.display(page.shownUrl), fontSize = 16.sp) },
            text = { Text(d.message) },
            confirmButton = { TextButton(onClick = { d.done(true) }) { Text("OK", color = Brand.lime) } },
            dismissButton = {
                if (d.confirm) TextButton(onClick = { d.done(false) }) { Text("Cancel", color = Brand.muted) }
            },
            containerColor = Brand.card,
            titleContentColor = Brand.text,
            textContentColor = Brand.text,
        )
    }
}

@Composable
private fun Bar(
    page: ExplorerPage,
    tabCount: Int,
    focus: FocusRequester,
    typing: Boolean,
    onTyping: (Boolean) -> Unit,
    onTabs: () -> Unit,
    onNewTab: () -> Unit,
    onCloseTab: () -> Unit,
) {
    val focusManager = LocalFocusManager.current
    var menu by remember { mutableStateOf(false) }
    Row(
        Modifier.fillMaxWidth().background(Brand.ink).padding(horizontal = 4.dp, vertical = 6.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        IconButton(onClick = { page.webView.goBack() }, enabled = page.canGoBack, modifier = Modifier.size(38.dp)) {
            Icon(Icons.AutoMirrored.Filled.ArrowBack, "Back", tint = if (page.canGoBack) Brand.text else Brand.muted.copy(alpha = 0.4f))
        }
        if (page.canGoForward) {
            IconButton(onClick = { page.webView.goForward() }, modifier = Modifier.size(38.dp)) {
                Icon(Icons.AutoMirrored.Filled.ArrowForward, "Forward", tint = Brand.text)
            }
        }
        Row(
            Modifier
                .weight(1f)
                .height(40.dp)
                .clip(RoundedCornerShape(50))
                .background(Brand.card)
                .border(1.dp, if (typing) Brand.lime.copy(alpha = 0.6f) else Brand.line, RoundedCornerShape(50))
                .padding(horizontal = 12.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            val security = page.security
            if (security != null && !typing) {
                Icon(
                    security.icon, security.label, tint = security.tint,
                    modifier = Modifier.size(16.dp).clickable { page.showSecurity = true },
                )
            } else if (typing) {
                Icon(Icons.Filled.Search, null, tint = Brand.muted, modifier = Modifier.size(16.dp))
            }
            Box(Modifier.weight(1f), contentAlignment = Alignment.CenterStart) {
                if (page.address.isEmpty()) Text("Search, .eo name or address", color = Brand.muted, fontSize = 14.sp, maxLines = 1)
                BasicTextField(
                    value = page.address,
                    onValueChange = { page.address = it },
                    singleLine = true,
                    textStyle = MaterialTheme.typography.bodyMedium.copy(color = Brand.text, fontSize = 14.sp),
                    cursorBrush = SolidColor(Brand.lime),
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Uri, imeAction = ImeAction.Go, autoCorrectEnabled = false),
                    keyboardActions = KeyboardActions(onGo = {
                        page.go(page.address)
                        focusManager.clearFocus()
                    }),
                    modifier = Modifier.fillMaxWidth().focusRequester(focus).onFocusChanged { onTyping(it.isFocused) },
                )
            }
            if (typing && page.address.isNotEmpty()) {
                Icon(Icons.Filled.Cancel, "Clear", tint = Brand.muted, modifier = Modifier.size(18.dp).clickable { page.address = "" })
            }
        }
        IconButton(
            onClick = { if (page.loading) page.stop() else page.reload() },
            enabled = page.shownUrl != null || page.address.isNotEmpty(),
            modifier = Modifier.size(38.dp),
        ) {
            Icon(if (page.loading) Icons.Filled.Close else Icons.Filled.Refresh, if (page.loading) "Stop" else "Reload", tint = Brand.text)
        }
        Box {
            Box(
                Modifier
                    .size(38.dp)
                    .clip(RoundedCornerShape(10.dp))
                    .combinedClickable(onClick = onTabs, onLongClick = { menu = true }),
                contentAlignment = Alignment.Center,
            ) {
                Box(
                    Modifier.size(22.dp).border(2.dp, Brand.text, RoundedCornerShape(6.dp)),
                    contentAlignment = Alignment.Center,
                ) {
                    Text(if (tabCount > 99) ":D" else tabCount.toString(), color = Brand.text, fontSize = 11.sp, fontWeight = FontWeight.Bold)
                }
            }
            DropdownMenu(expanded = menu, onDismissRequest = { menu = false }, containerColor = Brand.card) {
                DropdownMenuItem(
                    text = { Text("New tab", color = Brand.text) },
                    leadingIcon = { Icon(Icons.Filled.Add, null, tint = Brand.text) },
                    onClick = {
                        menu = false
                        onNewTab()
                    },
                )
                DropdownMenuItem(
                    text = { Text("Start page", color = Brand.text) },
                    leadingIcon = { Icon(Icons.Filled.Home, null, tint = Brand.text) },
                    onClick = {
                        menu = false
                        page.home()
                    },
                )
                DropdownMenuItem(
                    text = { Text("Close this tab", color = Brand.danger) },
                    leadingIcon = { Icon(Icons.Filled.Close, null, tint = Brand.danger) },
                    onClick = {
                        menu = false
                        onCloseTab()
                    },
                )
            }
        }
    }
}

@Composable
private fun StartPage(page: ExplorerPage) {
    Column(
        Modifier.fillMaxSize().background(Brand.ink).verticalScroll(rememberScrollState()).padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(16.dp),
    ) {
        Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Text("Explorer", color = Brand.text, style = MaterialTheme.typography.headlineMedium, fontWeight = FontWeight.Bold)
            Text("Open .eo sites and the web", color = Brand.muted, style = MaterialTheme.typography.bodyMedium)
        }
        page.problem?.let { ProblemBanner(it) }
        EgoCard {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Icon(Icons.Filled.VerifiedUser, null, tint = Brand.lime, modifier = Modifier.size(18.dp))
                Text(".eo sites", color = Brand.lime, fontWeight = FontWeight.Bold)
            }
            Text(
                "Type a name like myshop.eo. The site comes from the Ego computers that keep it, and this phone checks the owner's signature and every file before showing it.",
                color = Brand.text, style = MaterialTheme.typography.bodyMedium,
            )
        }
        Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Text("Try", color = Brand.muted, fontSize = 12.sp, fontWeight = FontWeight.Black)
            suggestions.forEach { s ->
                Row(
                    Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(14.dp))
                        .background(Brand.card)
                        .clickable {
                            page.address = s
                            page.go(s)
                        }
                        .padding(14.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    Icon(Icons.Filled.Language, null, tint = Brand.mint, modifier = Modifier.size(18.dp))
                    Text(s, color = Brand.text, modifier = Modifier.weight(1f))
                    Icon(Icons.Filled.NorthEast, null, tint = Brand.muted, modifier = Modifier.size(16.dp))
                }
            }
        }
        NoteCard(".eo sites can ask to use your wallet. Every transaction shows you what it does and asks for your fingerprint or app code first. Links to other apps open outside Ego.")
    }
}

@Composable
private fun SecuritySheet(security: ExplorerSecurity) {
    Column(
        Modifier.fillMaxWidth().verticalScroll(rememberScrollState()).padding(horizontal = 22.dp).padding(bottom = 28.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            Icon(security.icon, null, tint = security.tint, modifier = Modifier.size(24.dp))
            Text(security.title, color = security.tint, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
        }
        security.lines.forEach { line ->
            Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                Box(Modifier.padding(top = 7.dp).size(6.dp).clip(CircleShape).background(security.tint))
                Text(line, color = Brand.text, style = MaterialTheme.typography.bodyMedium)
            }
        }
        if (security is ExplorerSecurity.Eo) {
            SelectionContainer {
                Text("Owner: ${security.info.owner}", color = Brand.muted, fontFamily = Mono, fontSize = 12.sp)
            }
        }
    }
}

@Composable
private fun ApprovalSheet(request: EoApproval, onAnswer: (Boolean) -> Unit) {
    var armed by remember(request.id) { mutableStateOf(false) }
    var answered by remember(request.id) { mutableStateOf(false) }
    LaunchedEffect(request.id) {
        delay(700)
        armed = true
    }
    fun answer(ok: Boolean) {
        if (answered) return
        answered = true
        onAnswer(ok)
    }
    val send = request.send
    Column(
        Modifier.fillMaxWidth().verticalScroll(rememberScrollState()).padding(horizontal = 22.dp).padding(bottom = 28.dp),
        verticalArrangement = Arrangement.spacedBy(16.dp),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            Box(
                Modifier.size(48.dp).clip(RoundedCornerShape(14.dp)).background(Brand.lime),
                contentAlignment = Alignment.Center,
            ) {
                Text(request.site.take(1).uppercase(), color = Brand.ink, fontSize = 22.sp, fontWeight = FontWeight.Black)
            }
            Column(verticalArrangement = Arrangement.spacedBy(3.dp)) {
                Text("${request.site}.eo", color = Brand.text, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
                Text(
                    if (send != null) "wants to send a contract transaction" else "wants to see your Ego address",
                    color = Brand.muted, style = MaterialTheme.typography.bodyMedium,
                )
                request.security?.let { s ->
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                        Icon(s.icon, null, tint = s.tint, modifier = Modifier.size(12.dp))
                        Text(s.label, color = s.tint, fontSize = 12.sp, fontWeight = FontWeight.SemiBold)
                    }
                }
            }
        }
        if (send != null) SendBody(request, send) else ShareBody(request)
        Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            SecondaryButton(if (send != null) "Reject" else "Don't allow", Modifier.weight(1f)) { answer(false) }
            PrimaryButton(
                if (send != null) "Approve · ${Amount.format(ContractCalls.FEE)} EGOC" else "Allow",
                Modifier.weight(1f),
                enabled = armed && !answered,
            ) { answer(true) }
        }
    }
}

@Composable
private fun Label(text: String) {
    Text(text.uppercase(), color = Brand.muted, fontSize = 11.sp, fontWeight = FontWeight.SemiBold, letterSpacing = 0.8.sp)
}

@Composable
private fun MonoBox(text: String) {
    SelectionContainer {
        Text(
            text,
            color = Brand.text, fontFamily = Mono, fontSize = 12.sp,
            modifier = Modifier
                .fillMaxWidth()
                .clip(RoundedCornerShape(10.dp))
                .background(Color.Black.copy(alpha = 0.3f))
                .padding(horizontal = 10.dp, vertical = 8.dp),
        )
    }
}

@Composable
private fun Arguments(args: ContractArgs) {
    val text = args.text
    if (text == null) {
        MonoBox(args.shown.ifEmpty { "none" })
        return
    }
    val parts = ContractCalls.view(text)
    if (parts.rest.isNotEmpty() || parts.fingerprints.isEmpty()) {
        MonoBox(if (parts.fingerprints.isEmpty()) args.shown else "\"${parts.rest}\"")
    }
    parts.fingerprints.forEachIndexed { i, fp ->
        Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Text(if (parts.fingerprints.size > 1) "Fingerprint ${i + 1}" else "Fingerprint", color = Brand.muted, fontSize = 11.sp, fontWeight = FontWeight.SemiBold)
            MonoBox(fp)
        }
    }
}

@Composable
private fun DetailRow(title: String, value: @Composable () -> Unit) {
    Row(Modifier.fillMaxWidth().padding(vertical = 10.dp), verticalAlignment = Alignment.Top) {
        Text(title, color = Brand.muted, style = MaterialTheme.typography.bodyMedium)
        Spacer(Modifier.weight(1f).width(16.dp))
        value()
    }
}

@Composable
private fun SendBody(request: EoApproval, d: EoSendDetails) {
    Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
        Column(
            Modifier.fillMaxWidth().clip(RoundedCornerShape(18.dp)).background(Brand.card).padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Label("Function")
            Text("${d.function}()", color = Brand.mint, fontFamily = Mono, fontSize = 19.sp, fontWeight = FontWeight.SemiBold)
            Spacer(Modifier.height(6.dp))
            Label("Arguments")
            Arguments(d.args)
        }
        Column(Modifier.fillMaxWidth().clip(RoundedCornerShape(18.dp)).background(Brand.card).padding(horizontal = 16.dp)) {
            DetailRow("Contract") {
                Column(horizontalAlignment = Alignment.End, verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    Text(ExplorerSecurity.short(d.contract), color = Brand.text, fontFamily = Mono, fontSize = 14.sp)
                    Text(
                        if (d.own) "this site's own contract" else "another contract",
                        color = if (d.own) Brand.mint else Brand.danger, fontSize = 11.sp, fontWeight = FontWeight.SemiBold,
                    )
                }
            }
            HorizontalDivider(color = Brand.line)
            DetailRow("Fee") { Text("${Amount.format(d.fee)} EGOC", color = Brand.text, fontWeight = FontWeight.SemiBold) }
            HorizontalDivider(color = Brand.line)
            DetailRow("From") { Text(ExplorerSecurity.short(request.address), color = Brand.text, fontFamily = Mono, fontSize = 14.sp) }
            HorizontalDivider(color = Brand.line)
            DetailRow("Balance after") {
                val balance = d.balance
                when {
                    balance == null -> Text("unknown", color = Brand.muted)
                    balance >= d.fee -> Text("${Amount.format(balance - d.fee, 4)} EGOC", color = Brand.text)
                    else -> Text("not enough", color = Brand.danger)
                }
            }
        }
        if (!d.own) ProblemBanner("This isn't the contract ${request.site}.eo names as its own. Only approve if you trust the site.")
        val balance = d.balance
        if (balance != null && balance < d.fee) ProblemBanner("Your balance may be too low for the fee.")
        Text(
            "Every Ego node runs this call and the result is public. A sent transaction can't be undone. Your fingerprint or app code is asked next.",
            color = Brand.muted, style = MaterialTheme.typography.bodySmall,
        )
    }
}

@Composable
private fun ShareBody(request: EoApproval) {
    Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
        Column(
            Modifier.fillMaxWidth().clip(RoundedCornerShape(18.dp)).background(Brand.card).padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Label("Your Ego address")
            MonoBox(request.address)
        }
        Point(true, "Show your address and read contracts as you")
        Point(false, "Your address is public on the Ego chain")
        Point(false, "Contract transactions still ask you every time, with your fingerprint or app code")
    }
}

@Composable
private fun Point(good: Boolean, text: String) {
    Row(horizontalArrangement = Arrangement.spacedBy(10.dp), verticalAlignment = Alignment.Top) {
        Icon(if (good) Icons.Filled.Check else Icons.Filled.Info, null, tint = if (good) Brand.mint else Brand.muted, modifier = Modifier.size(18.dp))
        Text(text, color = Brand.text, style = MaterialTheme.typography.bodyMedium)
    }
}

@Composable
private fun TabsGrid(tabs: ExplorerTabs, onDone: () -> Unit) {
    var confirmCloseAll by remember { mutableStateOf(false) }
    var menu by remember { mutableStateOf(false) }
    BackHandler(onBack = onDone)
    Column(Modifier.fillMaxSize().background(Brand.ink)) {
        LazyVerticalGrid(
            columns = GridCells.Fixed(2),
            modifier = Modifier.weight(1f),
            contentPadding = androidx.compose.foundation.layout.PaddingValues(16.dp),
            horizontalArrangement = Arrangement.spacedBy(14.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp),
        ) {
            items(tabs.all, key = { it.id }) { tab ->
                TabCard(
                    tab, tab.id == tabs.currentId,
                    onOpen = {
                        tabs.select(tab)
                        onDone()
                    },
                    onClose = { tabs.close(tab) },
                )
            }
        }
        Row(
            Modifier.fillMaxWidth().background(Brand.card).padding(horizontal = 8.dp, vertical = 4.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            IconButton(onClick = {
                tabs.add()
                onDone()
            }) { Icon(Icons.Filled.Add, "New tab", tint = Brand.text) }
            Spacer(Modifier.weight(1f))
            Box {
                Text(
                    if (tabs.all.size == 1) "1 tab" else "${tabs.all.size} tabs",
                    color = Brand.muted, fontWeight = FontWeight.SemiBold,
                    modifier = Modifier.clip(RoundedCornerShape(8.dp)).clickable { menu = true }.padding(8.dp),
                )
                DropdownMenu(expanded = menu, onDismissRequest = { menu = false }, containerColor = Brand.card) {
                    DropdownMenuItem(
                        text = { Text("Close all tabs", color = Brand.danger) },
                        leadingIcon = { Icon(Icons.Filled.Close, null, tint = Brand.danger) },
                        onClick = {
                            menu = false
                            confirmCloseAll = true
                        },
                    )
                }
            }
            Spacer(Modifier.weight(1f))
            TextButton(onClick = onDone) { Text("Done", color = Brand.text, fontWeight = FontWeight.SemiBold) }
        }
    }
    if (confirmCloseAll) {
        AlertDialog(
            onDismissRequest = { confirmCloseAll = false },
            title = { Text("Close all ${tabs.all.size} tabs?") },
            confirmButton = {
                TextButton(onClick = {
                    confirmCloseAll = false
                    tabs.closeAll()
                    onDone()
                }) { Text("Close all tabs", color = Brand.danger) }
            },
            dismissButton = { TextButton(onClick = { confirmCloseAll = false }) { Text("Cancel", color = Brand.muted) } },
            containerColor = Brand.card,
            titleContentColor = Brand.text,
        )
    }
}

@Composable
private fun TabCard(tab: ExplorerPage, selected: Boolean, onOpen: () -> Unit, onClose: () -> Unit) {
    val shape = RoundedCornerShape(16.dp)
    Box(
        Modifier
            .clip(shape)
            .background(Brand.card)
            .border(if (selected) 2.5.dp else 1.dp, if (selected) Brand.lime else Brand.line, shape)
            .clickable(onClick = onOpen),
    ) {
        Column {
            Box(Modifier.fillMaxWidth().height(190.dp).background(Brand.raised), contentAlignment = Alignment.Center) {
                val thumb = tab.thumb
                if (thumb != null && tab.shownUrl != null) {
                    val image = remember(thumb) { thumb.asImageBitmap() }
                    Image(image, null, contentScale = ContentScale.Crop, alignment = Alignment.TopCenter, modifier = Modifier.fillMaxSize())
                } else {
                    Icon(if (tab.shownUrl == null) Icons.Filled.Search else Icons.Filled.Language, null, tint = Brand.muted, modifier = Modifier.size(28.dp))
                }
            }
            Row(
                Modifier.fillMaxWidth().height(34.dp).padding(horizontal = 10.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                Icon(
                    if (tab.isEo) Icons.Filled.VerifiedUser else Icons.Filled.Language, null,
                    tint = if (tab.isEo) Brand.lime else Brand.mint, modifier = Modifier.size(12.dp),
                )
                Text(tab.name, color = Brand.text, fontSize = 12.sp, fontWeight = FontWeight.SemiBold, maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
        }
        Box(
            Modifier
                .align(Alignment.TopEnd)
                .padding(7.dp)
                .size(24.dp)
                .clip(CircleShape)
                .background(Color.Black.copy(alpha = 0.55f))
                .clickable(onClick = onClose),
            contentAlignment = Alignment.Center,
        ) {
            Icon(Icons.Filled.Close, "Close ${tab.name}", tint = Brand.text, modifier = Modifier.size(13.dp))
        }
    }
}
