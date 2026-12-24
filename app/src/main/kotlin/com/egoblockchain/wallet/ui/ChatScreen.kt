package com.egoblockchain.wallet.ui

import android.content.Intent
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.net.Uri
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.core.Animatable
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.heightIn
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Add
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowRight
import androidx.compose.material.icons.automirrored.filled.Reply
import androidx.compose.material.icons.automirrored.filled.Undo
import androidx.compose.material.icons.filled.ArrowUpward
import androidx.compose.material.icons.filled.Block
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.ContentCopy
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.DeleteForever
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material.icons.filled.Notifications
import androidx.compose.material.icons.filled.PersonAdd
import androidx.compose.material.icons.filled.Photo
import androidx.compose.material.icons.filled.QrCode
import androidx.compose.material.icons.filled.Warning
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TextField
import androidx.compose.material3.TextFieldDefaults
import androidx.compose.material3.pulltorefresh.PullToRefreshBox
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.egoblockchain.egokit.AccountRecord
import com.egoblockchain.egokit.ChatContent
import com.egoblockchain.egokit.ChatPart
import com.egoblockchain.egokit.EgoAI
import com.egoblockchain.egokit.EgoShareLink
import com.egoblockchain.egokit.Messenger
import com.egoblockchain.wallet.AppModel
import com.egoblockchain.wallet.MessengerStore
import com.egoblockchain.wallet.ThreadMessage
import com.journeyapps.barcodescanner.ScanContract
import com.journeyapps.barcodescanner.ScanOptions
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlin.math.abs
import kotlin.math.roundToInt

private const val AI_PAGE = "ai"

@Composable
fun ChatTab(model: AppModel, state: AppModel.State, onDeep: (Boolean) -> Unit) {
    var page by rememberSaveable { mutableStateOf<String?>(null) }
    LaunchedEffect(page) { onDeep(page != null) }
    LaunchedEffect(model.alertTarget) {
        (model.alertTarget as? com.egoblockchain.wallet.AlertTarget.Chat)?.let {
            page = it.peer
            model.alertTarget = null
        }
    }
    BackHandler(enabled = page != null) { page = null }
    androidx.compose.runtime.CompositionLocalProvider(LocalChatModel provides model) {
        when (val p = page) {
            null -> ChatList(model, state) { page = it }
            AI_PAGE -> EgoAIScreen(model) { page = null }
            else -> ConversationScreen(model, state, p) { page = null }
        }
    }
}

val LocalChatModel = androidx.compose.runtime.staticCompositionLocalOf<AppModel?> { null }

private suspend fun readAttachment(context: android.content.Context, uri: Uri): Triple<String, ByteArray, Bitmap?>? = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
    val data = runCatching { context.contentResolver.openInputStream(uri)?.use { it.readBytes() } }.getOrNull() ?: return@withContext null
    val mime = context.contentResolver.getType(uri) ?: ""
    val isGif = mime == "image/gif"
    val isVideo = mime.startsWith("video")
    val ext = if (isGif) "gif" else android.webkit.MimeTypeMap.getSingleton().getExtensionFromMimeType(mime) ?: if (isVideo) "mp4" else "jpg"
    val stamp = java.text.SimpleDateFormat("HH.mm.ss", java.util.Locale.US).format(java.util.Date())
    val name = "${if (isGif) "GIF" else if (isVideo) "Video" else "Photo"} $stamp.$ext"
    val kind = if (isVideo) com.egoblockchain.egokit.LibraryFile.Kind.VIDEO else com.egoblockchain.egokit.LibraryFile.Kind.PHOTO
    val preview = if (data.size <= com.egoblockchain.wallet.StorageStore.MAX_SHARE_BYTES) {
        com.egoblockchain.wallet.Thumbnail.make(kind, data, context.cacheDir)?.let { com.egoblockchain.wallet.Thumbnail.bitmap(it) }
    } else {
        null
    }
    Triple(name, data, preview)
}

private fun loadBitmap(context: android.content.Context, uri: Uri): Bitmap? = runCatching {
    context.contentResolver.openInputStream(uri)?.use { BitmapFactory.decodeStream(it) }
}.getOrNull()

private fun share(context: android.content.Context, text: String) {
    val send = Intent(Intent.ACTION_SEND).setType("text/plain").putExtra(Intent.EXTRA_TEXT, text)
    context.startActivity(Intent.createChooser(send, null))
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun ChatList(model: AppModel, state: AppModel.State, open: (String) -> Unit) {
    val store = model.messenger
    val accountView by model.account.view.collectAsState()
    val scope = rememberCoroutineScope()
    var showCard by remember { mutableStateOf(false) }
    var showAdd by remember { mutableStateOf(false) }
    LaunchedEffect(state.address) {
        while (true) {
            store.refresh()
            delay(15_000)
        }
    }
    val contacts = store.contacts.sortedWith(
        compareByDescending<AccountRecord.Contact> { store.last(it.address)?.ts ?: 0 }.thenBy { store.name(it.address).lowercase() },
    )
    PullToRefreshBox(isRefreshing = store.refreshing, onRefresh = { scope.launch { store.refresh() } }, modifier = Modifier.fillMaxSize()) {
        Column(
            Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp),
        ) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Text("Chat", style = MaterialTheme.typography.headlineSmall, color = Brand.text)
                    Text("End-to-end encrypted", color = Brand.muted, style = MaterialTheme.typography.bodySmall)
                }
                Box(
                    Modifier.size(42.dp).clip(CircleShape).background(ChatColors.glow).clickable { showAdd = true },
                    contentAlignment = Alignment.Center,
                ) { Icon(Icons.Filled.PersonAdd, "Add a contact", tint = Color.White, modifier = Modifier.size(20.dp)) }
                Spacer(Modifier.width(10.dp))
                Box(Modifier.clickable { showCard = true }) {
                    AvatarImage(store.myAvatar, store.displayedName, state.address, 42.dp)
                    Box(
                        Modifier.align(Alignment.BottomEnd).size(18.dp).clip(CircleShape).background(ChatColors.glow),
                        contentAlignment = Alignment.Center,
                    ) { Icon(Icons.Filled.QrCode, "Your contact card", tint = Color.White, modifier = Modifier.size(11.dp)) }
                }
            }
            store.notice?.let { notice ->
                Row(
                    Modifier.fillMaxWidth().clip(RoundedCornerShape(14.dp)).background(Brand.lime.copy(alpha = 0.1f)).padding(12.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    Icon(Icons.Filled.Notifications, null, tint = Brand.lime, modifier = Modifier.size(18.dp))
                    Text(notice, color = Brand.text, style = MaterialTheme.typography.bodySmall, modifier = Modifier.weight(1f))
                    Icon(Icons.Filled.Close, "Dismiss", tint = Brand.muted, modifier = Modifier.size(18.dp).clickable { store.notice = null })
                }
            }
            (store.problem ?: accountView.problem)?.let { ProblemBanner(it) }
            AIRow(store) { open(AI_PAGE) }
            val requests = store.requests
            if (requests.isNotEmpty()) {
                SectionLabel("Contact requests")
                requests.forEach { RequestRow(model, it) }
            }
            if (contacts.isEmpty() && store.waiting.isEmpty()) {
                EgoCard {
                    SectionLabel("Contacts")
                    Text(
                        "Add people with their contact card, or share yours from the picture at the top. Your Ego Desktop's contacts show here too.",
                        color = Brand.muted, style = MaterialTheme.typography.bodyMedium,
                    )
                    SecondaryButton("Add a contact") { showAdd = true }
                }
            }
            if (contacts.isNotEmpty()) {
                SectionLabel("Contacts")
                contacts.forEach { contact -> ContactRow(store, contact, state.address) { open(contact.address) } }
            }
            val waiting = store.waiting
            if (waiting.isNotEmpty()) {
                SectionLabel("Waiting for approval")
                waiting.forEach { entry ->
                    Row(
                        Modifier.fillMaxWidth().clip(RoundedCornerShape(18.dp)).background(Brand.card).padding(12.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(12.dp),
                    ) {
                        ProfileInitial(entry.name, entry.address, 42.dp)
                        Column(Modifier.weight(1f)) {
                            Text(entry.name.ifEmpty { shortAddress(entry.address) }, color = Brand.text, fontWeight = FontWeight.Bold)
                            Text("Request sent, asked again every few minutes", color = Brand.muted, fontSize = 12.sp)
                        }
                        TextButton(onClick = { store.cancelRequest(entry) }) { Text("Cancel", color = Brand.muted, fontWeight = FontWeight.Bold) }
                    }
                }
            }
            Spacer(Modifier.height(24.dp))
        }
    }
    if (showCard) MyCardSheet(model, state) { showCard = false }
    if (showAdd) AddContactSheet(model) { showAdd = false }
}

@Composable
private fun AIRow(store: MessengerStore, onClick: () -> Unit) {
    Row(
        Modifier.fillMaxWidth().clip(RoundedCornerShape(20.dp)).background(Brand.card)
            .border(1.dp, ChatColors.amber.copy(alpha = 0.4f), RoundedCornerShape(20.dp)).clickable(onClick = onClick).padding(14.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        EgoAIBadge(46.dp)
        Column(Modifier.weight(1f)) {
            Text("Ego AI", color = ChatColors.amber, fontWeight = FontWeight.Black, fontSize = 17.sp)
            Text(store.ai.lastOrNull()?.text ?: "Ask anything about Ego", color = Brand.muted, maxLines = 1, overflow = TextOverflow.Ellipsis, fontSize = 14.sp)
        }
        Icon(Icons.AutoMirrored.Filled.KeyboardArrowRight, null, tint = Brand.muted)
    }
}

@Composable
private fun ContactRow(store: MessengerStore, contact: AccountRecord.Contact, me: String, onClick: () -> Unit) {
    val last = store.last(contact.address)
    val unread = store.unread(contact.address)
    val name = store.name(contact.address)
    Row(
        Modifier.fillMaxWidth().clip(RoundedCornerShape(18.dp)).background(Brand.card)
            .border(1.dp, Brand.line, RoundedCornerShape(18.dp)).clickable(onClick = onClick).padding(12.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        AvatarImage(store.avatar(contact.address), name, contact.address, 46.dp)
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(3.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(name, color = Brand.text, fontWeight = FontWeight.Bold, fontSize = 16.sp, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f))
                if (last != null) Text(relativeTime(last.ts), color = Brand.muted, fontSize = 11.sp)
            }
            Row(verticalAlignment = Alignment.CenterVertically) {
                val preview = when {
                    store.isBlocked(contact.address) -> "Blocked"
                    last != null -> (if (last.mine(me)) "You: " else "") + last.preview
                    else -> shortAddress(contact.address)
                }
                Text(
                    preview, color = if (unread > 0) Brand.text else Brand.muted, fontSize = 14.sp, maxLines = 1,
                    overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f),
                )
                if (unread > 0) {
                    Text(
                        "$unread", color = Brand.ink, fontWeight = FontWeight.Black, fontSize = 12.sp,
                        modifier = Modifier.clip(RoundedCornerShape(50)).background(ChatColors.pink).padding(horizontal = 7.dp, vertical = 2.dp),
                    )
                }
            }
        }
    }
}

@Composable
private fun RequestRow(model: AppModel, request: com.egoblockchain.wallet.PhoneContact) {
    val store = model.messenger
    val scope = rememberCoroutineScope()
    var busy by remember { mutableStateOf(false) }
    var confirmUnverified by remember { mutableStateOf(false) }
    fun approve() {
        busy = true
        scope.launch {
            store.approve(request)
            busy = false
        }
    }
    Row(
        Modifier.fillMaxWidth().clip(RoundedCornerShape(18.dp)).background(Brand.card)
            .border(1.dp, Brand.lime.copy(alpha = 0.35f), RoundedCornerShape(18.dp)).padding(12.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        ProfileInitial(request.name, request.address, 42.dp)
        Column(Modifier.weight(1f)) {
            Text(request.name.ifEmpty { shortAddress(request.address) }, color = Brand.text, fontWeight = FontWeight.Bold, maxLines = 1)
            Text("Wants to connect with you", color = Brand.muted, fontSize = 12.sp)
            if (request.unverified) {
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                    Icon(Icons.Filled.Warning, null, tint = Brand.warning, modifier = Modifier.size(12.dp))
                    Text("Not verified", color = Brand.warning, fontSize = 11.sp, fontWeight = FontWeight.SemiBold)
                }
            }
        }
        if (busy) {
            CircularProgressIndicator(color = ChatColors.sky, strokeWidth = 2.dp, modifier = Modifier.size(22.dp))
        } else {
            Box(
                Modifier.size(34.dp).clip(CircleShape).background(Color.White.copy(alpha = 0.1f)).clickable {
                    busy = true
                    scope.launch {
                        store.decline(request)
                        busy = false
                    }
                },
                contentAlignment = Alignment.Center,
            ) { Icon(Icons.Filled.Close, "Decline", tint = Brand.text, modifier = Modifier.size(16.dp)) }
            Box(
                Modifier.size(34.dp).clip(CircleShape).background(Brand.lime).clickable {
                    if (request.unverified) confirmUnverified = true else approve()
                },
                contentAlignment = Alignment.Center,
            ) { Icon(Icons.Filled.Check, "Approve", tint = Brand.ink, modifier = Modifier.size(16.dp)) }
        }
    }
    if (confirmUnverified) {
        AlertDialog(
            onDismissRequest = { confirmUnverified = false },
            title = { Text("Approve an unverified request?") },
            text = {
                Text(
                    "This request isn't signed, so Ego can't confirm it really comes from ${shortAddress(request.address)}. " +
                        "It may come from an older app. Approve only if you were expecting it.",
                )
            },
            confirmButton = {
                TextButton(onClick = {
                    confirmUnverified = false
                    approve()
                }) { Text("Approve anyway", color = Brand.lime) }
            },
            dismissButton = { TextButton(onClick = { confirmUnverified = false }) { Text("Cancel", color = Brand.muted) } },
            containerColor = Brand.card,
        )
    }
}

private fun cardScanOptions() = ScanOptions()
    .setDesiredBarcodeFormats(ScanOptions.QR_CODE)
    .setPrompt("Scan an Ego contact card")
    .setBeepEnabled(false)
    .setOrientationLocked(false)

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun AddContactSheet(model: AppModel, onClose: () -> Unit) {
    val store = model.messenger
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var card by remember { mutableStateOf("") }
    var problem by remember { mutableStateOf<String?>(null) }
    var busy by remember { mutableStateOf(false) }
    val scan = rememberLauncherForActivityResult(ScanContract()) { result ->
        result.contents?.let { card = it }
    }
    ModalBottomSheet(onDismissRequest = onClose, sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true), containerColor = Brand.ink) {
        Column(
            Modifier.fillMaxWidth().verticalScroll(rememberScrollState()).padding(horizontal = 16.dp).padding(bottom = 24.dp).imePadding(),
            verticalArrangement = Arrangement.spacedBy(14.dp),
        ) {
            Text("Add a contact", style = MaterialTheme.typography.titleMedium, color = Brand.text)
            Text(
                "Paste or scan the other person's contact card. They see your request and approve it.",
                color = Brand.muted, style = MaterialTheme.typography.bodyMedium,
            )
            EgoField(card, { card = it }, "egocontact1:…", singleLine = false, minLines = 3, mono = true)
            Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                SecondaryButton("Paste", Modifier.weight(1f)) { pasteText(context)?.let { card = it } }
                SecondaryButton("Scan QR", Modifier.weight(1f)) {
                    model.stepOut()
                    scan.launch(cardScanOptions())
                }
            }
            problem?.let { ProblemBanner(it) }
            PrimaryButton(if (busy) "Sending…" else "Send request", enabled = !busy && card.isNotBlank()) {
                busy = true
                scope.launch {
                    problem = store.addContact(card)
                    busy = false
                    if (problem == null) onClose()
                }
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun MyCardSheet(model: AppModel, state: AppModel.State, onClose: () -> Unit) {
    val store = model.messenger
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var name by remember { mutableStateOf(store.displayedName) }
    var copied by remember { mutableStateOf(false) }
    var busy by remember { mutableStateOf(false) }
    val pick = rememberLauncherForActivityResult(ActivityResultContracts.PickVisualMedia()) { uri ->
        if (uri != null) {
            busy = true
            scope.launch {
                val bitmap = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) { loadBitmap(context, uri) }
                if (bitmap != null) store.setAvatar(bitmap) else store.problem = "That picture couldn't be used."
                busy = false
            }
        }
    }
    fun close() {
        store.setName(name)
        onClose()
    }
    ModalBottomSheet(onDismissRequest = { close() }, sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true), containerColor = Brand.ink) {
        Column(
            Modifier.fillMaxWidth().verticalScroll(rememberScrollState()).padding(horizontal = 16.dp).padding(bottom = 24.dp).imePadding(),
            verticalArrangement = Arrangement.spacedBy(16.dp),
        ) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text("Your card", style = MaterialTheme.typography.titleMedium, color = Brand.text, modifier = Modifier.weight(1f))
                TextButton(onClick = { close() }) { Text("Done", color = Brand.lime, fontWeight = FontWeight.Bold) }
            }
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(14.dp)) {
                AvatarImage(store.myAvatar, store.displayedName, state.address, 72.dp)
                Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    SecondaryButton(if (store.myAvatar.isEmpty()) "Add a picture" else "Change picture", enabled = !busy) {
                        model.stepOut()
                        pick.launch(PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly))
                    }
                    Text("Your contacts see it.", color = Brand.muted, fontSize = 12.sp)
                }
            }
            Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                SectionLabel("Your name")
                EgoField(name, { name = it.take(32) }, "Name")
                Text("Your contacts and your Ego Desktop get it too.", color = Brand.muted, fontSize = 12.sp)
            }
            val card = store.myCard()
            EgoCard {
                SectionLabel("Your contact card")
                val qr = remember(card) { if (card.isEmpty()) null else qrBitmap(card, 600)?.asImageBitmap() }
                if (qr != null) {
                    Box(Modifier.fillMaxWidth(), contentAlignment = Alignment.Center) {
                        Image(qr, "Contact card QR code", modifier = Modifier.size(220.dp).clip(RoundedCornerShape(14.dp)).background(Color.White).padding(10.dp))
                    }
                }
                Text(card, color = Brand.text, fontFamily = Mono, fontSize = 11.sp, maxLines = 4, overflow = TextOverflow.Ellipsis)
                Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    SecondaryButton(if (copied) "Copied" else "Copy", Modifier.weight(1f)) {
                        copyText(context, "Ego contact card", card)
                        copied = true
                    }
                    SecondaryButton("Share", Modifier.weight(1f)) {
                        model.stepOut()
                        share(context, card)
                    }
                }
                Text(
                    if (store.cardFromDesktop) "This is your Ego Desktop's card. People who add it reach both your Ego Desktop and this phone."
                    else "Give this card to people so they can add you. Their request shows here.",
                    color = Brand.muted, fontSize = 12.sp,
                )
            }
            if (store.cardFromDesktop) {
                SecondaryButton("Get older messages from Ego Desktop") { scope.launch { store.askForHistory() } }
                Text("Your Ego Desktop sends its recent conversations and pictures the next time it is online.", color = Brand.muted, fontSize = 12.sp)
            }
        }
    }
}

private fun sameRun(a: ThreadMessage?, b: ThreadMessage?): Boolean {
    if (a == null || b == null) return false
    return a.from == b.from && abs(b.ts - a.ts) < 300 && dayOf(a.ts) == dayOf(b.ts)
}

@Composable
private fun ConversationScreen(model: AppModel, state: AppModel.State, address: String, onBack: () -> Unit) {
    val store = model.messenger
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val me = state.address
    val contact = store.contact(address)
    val blocked = store.isBlocked(address)
    val messages = store.messages(address)
    val listState = rememberLazyListState()
    var draft by rememberSaveable { mutableStateOf("") }
    var replying by remember { mutableStateOf<ThreadMessage?>(null) }
    var editing by remember { mutableStateOf<ThreadMessage?>(null) }
    var attachment by remember(address) { mutableStateOf<Triple<String, ByteArray, Bitmap?>?>(null) }
    var uploading by remember(address) { mutableStateOf(false) }
    var menuOpen by remember { mutableStateOf(false) }
    var renaming by remember { mutableStateOf(false) }
    var newName by remember { mutableStateOf("") }
    var confirmClear by remember { mutableStateOf(false) }
    var confirmBlock by remember { mutableStateOf(false) }
    var deletingForAll by remember { mutableStateOf<ThreadMessage?>(null) }
    val pickPicture = rememberLauncherForActivityResult(ActivityResultContracts.PickVisualMedia()) { uri ->
        if (uri != null) scope.launch {
            val bitmap = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) { loadBitmap(context, uri) }
            if (bitmap != null) store.setPicture(bitmap, address) else store.problem = "That picture couldn't be used."
        }
    }
    val pickAttachment = rememberLauncherForActivityResult(ActivityResultContracts.PickVisualMedia()) { uri ->
        if (uri != null) scope.launch {
            val picked = readAttachment(context, uri)
            when {
                picked == null -> store.problem = "That photo or video couldn't be read."
                picked.second.size > com.egoblockchain.wallet.StorageStore.MAX_SHARE_BYTES -> store.problem = com.egoblockchain.wallet.StorageStore.TOO_BIG
                else -> {
                    store.problem = null
                    attachment = picked
                }
            }
        }
    }
    LaunchedEffect(address) {
        store.viewing = address
        store.markRead(address)
        while (true) {
            store.refresh()
            store.markRead(address)
            delay(6_000)
        }
    }
    androidx.compose.runtime.DisposableEffect(address) {
        onDispose { if (store.viewing == address) store.viewing = null }
    }
    LaunchedEffect(messages.lastOrNull()?.id) {
        if (messages.isNotEmpty()) listState.animateScrollToItem(messages.size)
        store.markRead(address)
    }
    val peerName = store.name(address)
    val peerAvatar = store.avatar(address)
    val peerImage = remember(peerAvatar) { MessengerStore.image(peerAvatar)?.asImageBitmap() }

    Column(Modifier.fillMaxSize().imePadding()) {
        Row(
            Modifier.fillMaxWidth().background(Brand.ink).padding(horizontal = 4.dp, vertical = 6.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            IconButton(onClick = onBack) { Icon(Icons.AutoMirrored.Filled.ArrowBack, "Back", tint = Brand.text) }
            Text(peerName, color = Brand.text, fontWeight = FontWeight.Bold, fontSize = 17.sp, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f))
            Box {
                Box(Modifier.padding(end = 8.dp).clickable { menuOpen = true }) { AvatarImage(peerAvatar, peerName, address, 34.dp) }
                DropdownMenu(expanded = menuOpen, onDismissRequest = { menuOpen = false }, containerColor = Brand.raised) {
                    MenuItem("Edit name", Icons.Filled.Edit) {
                        menuOpen = false
                        newName = store.name(address)
                        renaming = true
                    }
                    MenuItem("Change picture", Icons.Filled.Photo) {
                        menuOpen = false
                        model.stepOut()
                        pickPicture.launch(PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly))
                    }
                    if (store.customAvatars[address] != null) {
                        MenuItem("Use their own picture", Icons.AutoMirrored.Filled.Undo) {
                            menuOpen = false
                            store.resetPicture(address)
                        }
                    }
                    HorizontalDivider(color = Brand.line)
                    MenuItem("Clear conversation", Icons.Filled.Delete, Brand.danger) {
                        menuOpen = false
                        confirmClear = true
                    }
                    if (blocked) {
                        MenuItem("Unblock", Icons.Filled.Block) {
                            menuOpen = false
                            scope.launch { store.setBlocked(address, false) }
                        }
                    } else {
                        MenuItem("Block", Icons.Filled.Block, Brand.danger) {
                            menuOpen = false
                            confirmBlock = true
                        }
                    }
                }
            }
        }
        HorizontalDivider(color = Brand.line)
        LazyColumn(
            state = listState,
            modifier = Modifier.weight(1f).fillMaxWidth().padding(horizontal = 12.dp),
            verticalArrangement = Arrangement.spacedBy(2.dp),
        ) {
            if (messages.isEmpty()) {
                item {
                    Box(Modifier.fillMaxWidth().padding(top = 40.dp), contentAlignment = Alignment.Center) {
                        Text("No messages yet. Say hello 👋", color = Brand.muted, fontSize = 14.sp)
                    }
                }
            }
            itemsIndexed(messages, key = { _, m -> m.id }) { i, message ->
                val previous = messages.getOrNull(i - 1)
                val following = messages.getOrNull(i + 1)
                Column(Modifier.fillMaxWidth()) {
                if (previous == null || dayOf(previous.ts) != dayOf(message.ts)) DayDivider(message.ts)
                val mine = message.mine(me)
                val status = if (mine) {
                    when {
                        store.outgoing.contains(message.id) -> "Sending…"
                        message.read -> "Read"
                        message.delivered -> "Delivered"
                        else -> "Sent"
                    }
                } else {
                    null
                }
                MessageBubble(
                    message = message,
                    mine = mine,
                    first = !sameRun(previous, message),
                    last = !sameRun(message, following),
                    quoted = message.replyTo?.let { id -> messages.firstOrNull { it.id == id } },
                    me = me,
                    status = status,
                    peerImage = peerImage,
                    peerName = peerName,
                    peerAddress = address,
                    canReply = contact != null && !blocked,
                    canEdit = mine && message.type == "text" && System.currentTimeMillis() / 1000 - message.ts < Messenger.EDIT_WINDOW,
                    canDeleteForAll = mine && contact != null,
                    onReact = { code -> contact?.let { c -> scope.launch { store.toggle(code, message, c) } } },
                    onReply = {
                        replying = message
                        editing = null
                    },
                    onCopy = { copyText(context, "Message", message.text) },
                    onEdit = {
                        editing = message
                        replying = null
                        draft = message.text
                    },
                    onDeleteForMe = { store.deleteForMe(message, address) },
                    onDeleteForAll = { deletingForAll = message },
                )
                }
            }
            item { Spacer(Modifier.height(8.dp)) }
        }
        if (blocked) {
            Column(
                Modifier.fillMaxWidth().background(Brand.ink).padding(12.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Text("You blocked $peerName. You won't get their messages.", color = Brand.muted, fontSize = 13.sp, textAlign = TextAlign.Center)
                SecondaryButton("Unblock") { scope.launch { store.setBlocked(address, false) } }
            }
        } else {
            Composer(
                store = store,
                draft = draft,
                onDraft = { draft = it },
                replying = replying,
                editing = editing,
                hasContact = contact != null,
                attachment = attachment?.let { it.first to it.third },
                uploading = uploading,
                onAttach = {
                    model.stepOut()
                    pickAttachment.launch(PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageAndVideo))
                },
                onRemoveAttachment = { attachment = null },
                onCancelReply = { replying = null },
                onCancelEdit = {
                    editing = null
                    draft = ""
                },
                onSend = {
                    val c = contact ?: return@Composer
                    val text = draft.trim()
                    val edit = editing
                    if (edit != null) {
                        if (text.isEmpty()) return@Composer
                        scope.launch {
                            if (store.send(Messenger.Body.Edit(edit.id, text), c)) {
                                editing = null
                                draft = ""
                            }
                        }
                        return@Composer
                    }
                    val a = attachment
                    if (a == null && text.isEmpty()) return@Composer
                    val quoted = replying
                    val body = if (quoted != null) Messenger.Body.Reply(text, quoted.id) else Messenger.Body.Text(text)
                    scope.launch {
                        if (a != null) {
                            uploading = true
                            try {
                                model.storage.attach()
                                val link = model.storage.uploadForSharing(a.first, a.second)
                                if (!store.send(Messenger.Body.File(link.text), c)) {
                                    uploading = false
                                    return@launch
                                }
                                attachment = null
                            } catch (e: Exception) {
                                store.problem = model.message(e)
                                uploading = false
                                return@launch
                            }
                            uploading = false
                        }
                        if (text.isEmpty()) return@launch
                        draft = ""
                        replying = null
                        if (!store.send(body, c) && draft.isEmpty()) {
                            draft = text
                            replying = quoted
                        }
                    }
                },
            )
        }
    }

    if (renaming) {
        AlertDialog(
            onDismissRequest = { renaming = false },
            title = { Text("Edit name") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text("Also changes it on your Ego Desktop. If they change their own name later, theirs shows instead.", color = Brand.muted, fontSize = 13.sp)
                    EgoField(newName, { newName = it.take(32) }, "Name")
                }
            },
            confirmButton = {
                TextButton(onClick = {
                    renaming = false
                    scope.launch { store.rename(address, newName) }
                }) { Text("Save", color = Brand.lime) }
            },
            dismissButton = { TextButton(onClick = { renaming = false }) { Text("Cancel", color = Brand.muted) } },
            containerColor = Brand.card,
        )
    }
    if (confirmClear) {
        Confirm(
            title = "Clear this conversation?",
            text = "All messages with $peerName are removed from this phone. They keep theirs.",
            action = "Clear",
            onDismiss = { confirmClear = false },
        ) { store.clear(address) }
    }
    if (confirmBlock) {
        Confirm(
            title = "Block $peerName?",
            text = "You won't get their messages, requests or picture changes, here or on your Ego Desktop. You can unblock them any time.",
            action = "Block",
            onDismiss = { confirmBlock = false },
        ) { scope.launch { store.setBlocked(address, true) } }
    }
    deletingForAll?.let { message ->
        Confirm(
            title = "Delete for everyone?",
            text = "It's removed here and on their phone and Ego Desktop. Older versions of the app may still show it.",
            action = "Delete for everyone",
            onDismiss = { deletingForAll = null },
        ) { contact?.let { c -> scope.launch { store.deleteForEveryone(message, c) } } }
    }
}

@Composable
private fun Confirm(title: String, text: String, action: String, onDismiss: () -> Unit, onConfirm: () -> Unit) {
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(title) },
        text = { Text(text) },
        confirmButton = {
            TextButton(onClick = {
                onDismiss()
                onConfirm()
            }) { Text(action, color = Brand.danger) }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Cancel", color = Brand.muted) } },
        containerColor = Brand.card,
    )
}

@Composable
private fun MenuItem(text: String, icon: androidx.compose.ui.graphics.vector.ImageVector, color: Color = Brand.text, onClick: () -> Unit) {
    DropdownMenuItem(
        text = { Text(text, color = color) },
        leadingIcon = { Icon(icon, null, tint = color) },
        onClick = onClick,
    )
}

@Composable
private fun Chip(icon: androidx.compose.ui.graphics.vector.ImageVector, title: String, detail: String, onClose: () -> Unit) {
    Row(
        Modifier.fillMaxWidth().clip(RoundedCornerShape(14.dp)).background(ChatColors.sky.copy(alpha = 0.1f)).padding(horizontal = 14.dp, vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Icon(icon, null, tint = ChatColors.sky, modifier = Modifier.size(18.dp))
        Column(Modifier.weight(1f)) {
            Text(title, color = ChatColors.sky, fontWeight = FontWeight.Black, fontSize = 12.sp, maxLines = 1)
            Text(detail, color = Brand.muted, fontSize = 11.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
        Icon(Icons.Filled.Close, "Cancel", tint = Brand.muted, modifier = Modifier.size(18.dp).clickable(onClick = onClose))
    }
}

@Composable
private fun Composer(
    store: MessengerStore,
    draft: String,
    onDraft: (String) -> Unit,
    replying: ThreadMessage?,
    editing: ThreadMessage?,
    hasContact: Boolean,
    attachment: Pair<String, Bitmap?>?,
    uploading: Boolean,
    onAttach: () -> Unit,
    onRemoveAttachment: () -> Unit,
    onCancelReply: () -> Unit,
    onCancelEdit: () -> Unit,
    onSend: () -> Unit,
) {
    Column(
        Modifier.fillMaxWidth().background(Brand.ink).padding(horizontal = 12.dp, vertical = 8.dp),
        verticalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        HorizontalDivider(color = Brand.line)
        store.problem?.let { ProblemBanner(it) }
        replying?.let { Chip(Icons.AutoMirrored.Filled.Reply, "Replying", it.preview, onCancelReply) }
        editing?.let { Chip(Icons.Filled.Edit, "Editing your message", it.preview, onCancelEdit) }
        attachment?.let { (name, preview) ->
            Row(
                Modifier.fillMaxWidth().clip(RoundedCornerShape(14.dp)).background(ChatColors.sky.copy(alpha = 0.1f)).padding(8.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                Box(Modifier.size(52.dp).clip(RoundedCornerShape(10.dp)).background(Brand.raised), contentAlignment = Alignment.Center) {
                    if (preview != null) {
                        androidx.compose.foundation.Image(preview.asImageBitmap(), null, contentScale = androidx.compose.ui.layout.ContentScale.Crop, modifier = Modifier.fillMaxSize())
                    } else {
                        Icon(Icons.Filled.Photo, null, tint = ChatColors.sky)
                    }
                }
                Column(Modifier.weight(1f)) {
                    Text(if (uploading) "Encrypting and sending…" else "Ready to send", color = ChatColors.sky, fontWeight = FontWeight.Black, fontSize = 12.sp)
                    Text(name, color = Brand.muted, fontSize = 11.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                }
                if (uploading) {
                    CircularProgressIndicator(color = ChatColors.sky, strokeWidth = 2.dp, modifier = Modifier.size(18.dp))
                } else {
                    IconButton(onClick = onRemoveAttachment) { Icon(Icons.Filled.Close, "Remove", tint = Brand.muted) }
                }
            }
        }
        val busy = (editing != null && store.sending) || uploading
        val ready = hasContact && !busy && (draft.isNotBlank() || (attachment != null && editing == null))
        Row(
            Modifier.fillMaxWidth().clip(RoundedCornerShape(24.dp)).background(Brand.card)
                .border(1.dp, ChatColors.violet.copy(alpha = 0.5f), RoundedCornerShape(24.dp)),
            verticalAlignment = Alignment.Bottom,
        ) {
            if (editing == null) {
                Box(
                    Modifier.padding(6.dp).size(38.dp).clip(CircleShape).background(Color.White.copy(alpha = 0.08f))
                        .clickable(enabled = hasContact && !uploading, onClick = onAttach),
                    contentAlignment = Alignment.Center,
                ) {
                    Icon(Icons.Filled.Add, "Attach a photo or video", tint = ChatColors.sky, modifier = Modifier.size(22.dp))
                }
            }
            TextField(
                value = draft,
                onValueChange = onDraft,
                placeholder = { Text(if (editing == null) "Message" else "Edit your message", color = Brand.muted) },
                modifier = Modifier.weight(1f),
                maxLines = 6,
                keyboardOptions = KeyboardOptions(capitalization = KeyboardCapitalization.Sentences),
                colors = TextFieldDefaults.colors(
                    focusedContainerColor = Color.Transparent,
                    unfocusedContainerColor = Color.Transparent,
                    focusedIndicatorColor = Color.Transparent,
                    unfocusedIndicatorColor = Color.Transparent,
                    cursorColor = ChatColors.sky,
                    focusedTextColor = Brand.text,
                    unfocusedTextColor = Brand.text,
                ),
            )
            Box(
                Modifier.padding(6.dp).size(38.dp).clip(CircleShape)
                    .background(if (ready) ChatColors.glow else androidx.compose.ui.graphics.SolidColor(Color.White.copy(alpha = 0.1f)))
                    .clickable(enabled = ready, onClick = onSend),
                contentAlignment = Alignment.Center,
            ) {
                if (busy) {
                    CircularProgressIndicator(color = Color.White, strokeWidth = 2.dp, modifier = Modifier.size(18.dp))
                } else {
                    Icon(if (editing == null) Icons.Filled.ArrowUpward else Icons.Filled.Check, if (editing == null) "Send" else "Save edit", tint = Color.White, modifier = Modifier.size(20.dp))
                }
            }
        }
        if (!hasContact) Text("This person isn't in your contacts any more.", color = Brand.muted, fontSize = 12.sp)
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun MessageBubble(
    message: ThreadMessage,
    mine: Boolean,
    first: Boolean,
    last: Boolean,
    quoted: ThreadMessage?,
    me: String,
    status: String?,
    peerImage: androidx.compose.ui.graphics.ImageBitmap?,
    peerName: String,
    peerAddress: String,
    canReply: Boolean,
    canEdit: Boolean,
    canDeleteForAll: Boolean,
    onReact: (String) -> Unit,
    onReply: () -> Unit,
    onCopy: () -> Unit,
    onEdit: () -> Unit,
    onDeleteForMe: () -> Unit,
    onDeleteForAll: () -> Unit,
) {
    var menu by remember { mutableStateOf(false) }
    val pull = remember { Animatable(0f) }
    val scope = rememberCoroutineScope()
    val trigger = 60f * androidx.compose.ui.platform.LocalDensity.current.density
    Box(Modifier.fillMaxWidth().padding(top = if (first) 8.dp else 0.dp)) {
        if (pull.value != 0f) {
            Box(
                Modifier.align(if (mine) Alignment.CenterEnd else Alignment.CenterStart).padding(horizontal = 4.dp).size(30.dp).clip(CircleShape)
                    .background(if (abs(pull.value) >= trigger) ChatColors.glow else androidx.compose.ui.graphics.SolidColor(Brand.raised)),
                contentAlignment = Alignment.Center,
            ) { Icon(Icons.AutoMirrored.Filled.Reply, null, tint = Brand.text, modifier = Modifier.size(16.dp)) }
        }
        Row(
            Modifier.fillMaxWidth().offset { IntOffset(pull.value.roundToInt(), 0) }
                .pointerInput(canReply, mine) {
                    if (!canReply) return@pointerInput
                    detectHorizontalDragGestures(
                        onDragEnd = {
                            val armed = abs(pull.value) >= trigger
                            if (armed) onReply()
                            scope.launch { pull.animateTo(0f) }
                        },
                        onDragCancel = { scope.launch { pull.animateTo(0f) } },
                    ) { change, amount ->
                        val next = pull.value + amount
                        val bounded = if (mine) next.coerceIn(-trigger * 1.5f, 0f) else next.coerceIn(0f, trigger * 1.5f)
                        change.consume()
                        scope.launch { pull.snapTo(bounded) }
                    }
                },
            verticalAlignment = Alignment.Bottom,
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            if (mine) Spacer(Modifier.weight(1f).widthIn(min = 48.dp))
            if (!mine) {
                Box(Modifier.padding(bottom = if (last || message.editedAt != null) 18.dp else 0.dp)) {
                    if (last) {
                        if (peerImage != null) {
                            Image(peerImage, null, contentScale = androidx.compose.ui.layout.ContentScale.Crop, modifier = Modifier.size(28.dp).clip(CircleShape))
                        } else {
                            ProfileInitial(peerName, peerAddress, 28.dp)
                        }
                    } else {
                        Spacer(Modifier.size(28.dp))
                    }
                }
            }
            Column(
                Modifier.weight(4f, fill = false),
                horizontalAlignment = if (mine) Alignment.End else Alignment.Start,
                verticalArrangement = Arrangement.spacedBy(4.dp),
            ) {
                if (quoted != null) {
                    Row(Modifier.clip(RoundedCornerShape(12.dp)).background(Color.White.copy(alpha = 0.06f))) {
                        Box(Modifier.width(3.dp).height(36.dp).background(ChatColors.violet))
                        Text(quoted.preview, color = Brand.muted, fontSize = 12.sp, maxLines = 2, overflow = TextOverflow.Ellipsis, modifier = Modifier.padding(horizontal = 10.dp, vertical = 6.dp))
                    }
                }
                Box(
                    Modifier.padding(top = if (message.reactions.isEmpty()) 0.dp else 14.dp)
                        .combinedClickable(onClick = {}, onLongClick = { menu = true }, onDoubleClick = { onReact("heart") }),
                ) {
                    BubbleContent(message, mine, last)
                    if (message.reactions.isNotEmpty()) {
                        Reactions(message, me, onReact, Modifier.align(if (mine) Alignment.TopStart else Alignment.TopEnd).offset(x = if (mine) (-12).dp else 12.dp, y = (-16).dp))
                    }
                    DropdownMenu(expanded = menu, onDismissRequest = { menu = false }, containerColor = Brand.raised) {
                        Row(Modifier.padding(horizontal = 8.dp), horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                            Messenger.reactions.forEach { r ->
                                Text(
                                    r.emoji, fontSize = 22.sp,
                                    modifier = Modifier.clip(CircleShape).clickable {
                                        menu = false
                                        onReact(r.code)
                                    }.padding(6.dp),
                                )
                            }
                        }
                        HorizontalDivider(color = Brand.line)
                        if (canReply) MenuItem("Reply", Icons.AutoMirrored.Filled.Reply) {
                            menu = false
                            onReply()
                        }
                        if (message.type != "file_bundle") MenuItem("Copy text", Icons.Filled.ContentCopy) {
                            menu = false
                            onCopy()
                        }
                        if (canEdit) MenuItem("Edit", Icons.Filled.Edit) {
                            menu = false
                            onEdit()
                        }
                        HorizontalDivider(color = Brand.line)
                        MenuItem("Delete for me", Icons.Filled.Delete, Brand.danger) {
                            menu = false
                            onDeleteForMe()
                        }
                        if (canDeleteForAll) MenuItem("Delete for everyone", Icons.Filled.DeleteForever, Brand.danger) {
                            menu = false
                            onDeleteForAll()
                        }
                    }
                }
                if (last || message.editedAt != null) {
                    Text(
                        relativeTime(message.ts) + (if (message.editedAt != null) " · edited" else "") + (status?.let { " · $it" } ?: ""),
                        color = Brand.muted, fontSize = 10.sp, fontWeight = FontWeight.SemiBold, modifier = Modifier.padding(horizontal = 6.dp),
                    )
                }
            }
            if (!mine) Spacer(Modifier.weight(1f).widthIn(min = 48.dp))
        }
    }
}

@Composable
private fun Reactions(message: ThreadMessage, me: String, onReact: (String) -> Unit, modifier: Modifier) {
    val counts = message.reactions.values.groupingBy { it }.eachCount()
    Row(modifier, horizontalArrangement = Arrangement.spacedBy(2.dp)) {
        Messenger.reactions.filter { counts.containsKey(it.code) }.forEach { r ->
            val chosen = message.reactions[me] == r.code
            Row(
                Modifier.clip(RoundedCornerShape(50)).background(if (chosen) ChatColors.glow else androidx.compose.ui.graphics.SolidColor(Brand.raised))
                    .border(2.dp, Brand.ink, RoundedCornerShape(50)).clickable { onReact(r.code) }.padding(horizontal = 7.dp, vertical = 3.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(3.dp),
            ) {
                Text(r.emoji, fontSize = 14.sp)
                val n = counts[r.code] ?: 0
                if (n > 1) Text("$n", fontSize = 11.sp, fontWeight = FontWeight.Black, color = if (chosen) Brand.ink else Brand.text)
            }
        }
    }
}

@Composable
private fun BubbleContent(message: ThreadMessage, mine: Boolean, last: Boolean) {
    val link = message.link
    when {
        link != null -> ChatMedia(link)
        message.type == "decrypt_key" -> Bubble("🔑 A file key. Open it in Ego Desktop's EgoSafe.", mine, last)
        ChatContent.isOnlyEmoji(message.text) -> Text(message.text, fontSize = 46.sp, modifier = Modifier.padding(horizontal = 4.dp))
        else -> Column(horizontalAlignment = if (mine) Alignment.End else Alignment.Start, verticalArrangement = Arrangement.spacedBy(6.dp)) {
            ChatContent.parse(message.text).forEach { part ->
                when (part) {
                    is ChatPart.Text -> Bubble(part.text, mine, last)
                    is ChatPart.Code -> CodeBlock(part.language, part.code)
                    is ChatPart.Media -> ChatMedia(part.link)
                }
            }
        }
    }
}

@Composable
private fun Bubble(text: String, mine: Boolean, last: Boolean) {
    val tucked = if (last) 6.dp else 18.dp
    val shape = if (mine) RoundedCornerShape(18.dp, 18.dp, tucked, 18.dp) else RoundedCornerShape(18.dp, 18.dp, 18.dp, tucked)
    Text(
        text,
        color = if (mine) Color.White else Brand.text,
        fontSize = 16.sp,
        modifier = Modifier.clip(shape)
            .background(if (mine) ChatColors.glow else androidx.compose.ui.graphics.SolidColor(Brand.raised))
            .border(1.dp, if (mine) Color.Transparent else Brand.line, shape)
            .padding(horizontal = 14.dp, vertical = 9.dp),
    )
}

@Composable
fun ChatMedia(link: EgoShareLink) {
    val model = LocalChatModel.current
    val context = LocalContext.current
    val kind = com.egoblockchain.egokit.LibraryFile.Kind.of(link.name)
    var file by remember(link.cid) { mutableStateOf<java.io.File?>(null) }
    var image by remember(link.cid) { mutableStateOf<Bitmap?>(null) }
    var failed by remember(link.cid) { mutableStateOf(false) }
    var attempt by remember(link.cid) { mutableStateOf(0) }
    LaunchedEffect(link.cid, attempt) {
        val storage = model?.storage ?: return@LaunchedEffect
        try {
            storage.attach()
            val f = storage.openShared(link)
            file = f
            image = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
                when (kind) {
                    com.egoblockchain.egokit.LibraryFile.Kind.PHOTO -> runCatching { com.egoblockchain.wallet.Thumbnail.photo(f.readBytes(), 720) }.getOrNull()
                    com.egoblockchain.egokit.LibraryFile.Kind.VIDEO -> com.egoblockchain.wallet.Thumbnail.videoFrame(f, 720)
                    com.egoblockchain.egokit.LibraryFile.Kind.DOCUMENT -> null
                }
            }
        } catch (e: Exception) {
            failed = true
        }
    }
    val shape = RoundedCornerShape(18.dp)
    Box(
        Modifier.widthIn(max = 240.dp).heightIn(max = 300.dp).clip(shape).border(1.dp, Color.White.copy(alpha = 0.1f), shape).clickable {
            val f = file
            if (f != null && model != null) {
                openFileExternally(context, model, f, link.name)
            } else if (failed) {
                failed = false
                attempt++
            }
        },
        contentAlignment = Alignment.Center,
    ) {
        val img = image
        if (img != null) {
            androidx.compose.foundation.Image(img.asImageBitmap(), link.name, contentScale = androidx.compose.ui.layout.ContentScale.Fit)
        } else {
            Box(Modifier.size(width = 220.dp, height = if (kind == com.egoblockchain.egokit.LibraryFile.Kind.DOCUMENT) 70.dp else 160.dp).background(Brand.raised.copy(alpha = 0.8f)), contentAlignment = Alignment.Center) {
                when {
                    failed -> Column(horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        Icon(Icons.Filled.Refresh, null, tint = Brand.muted)
                        Text("Couldn't load · tap to retry", color = Brand.muted, fontSize = 11.sp)
                    }
                    kind == com.egoblockchain.egokit.LibraryFile.Kind.DOCUMENT || file != null -> Row(
                        Modifier.padding(horizontal = 10.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp),
                    ) {
                        Icon(kindIcon(kind), null, tint = Brand.muted, modifier = Modifier.size(18.dp))
                        Text(link.name.ifEmpty { "File" }, color = Brand.muted, fontWeight = FontWeight.Bold, fontSize = 12.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    }
                    else -> CircularProgressIndicator(color = ChatColors.sky, strokeWidth = 2.dp, modifier = Modifier.size(22.dp))
                }
            }
        }
        if (kind == com.egoblockchain.egokit.LibraryFile.Kind.VIDEO && img != null) {
            Box(Modifier.clip(CircleShape).background(Color.Black.copy(alpha = 0.45f)).padding(16.dp)) {
                Icon(Icons.Filled.PlayArrow, null, tint = Color.White, modifier = Modifier.size(26.dp))
            }
        }
    }
}

@Composable
private fun EgoAIScreen(model: AppModel, onBack: () -> Unit) {
    val store = model.messenger
    val scope = rememberCoroutineScope()
    var draft by rememberSaveable { mutableStateOf("") }
    var confirmClear by remember { mutableStateOf(false) }
    val listState = rememberLazyListState()
    val followUps = if (!store.thinking && store.ai.lastOrNull()?.fromMe == false) {
        val asked = store.ai.filter { it.fromMe }.map { it.text }
        EgoAI.followUps(asked.lastOrNull() ?: "", asked)
    } else {
        emptyList()
    }
    LaunchedEffect(store.ai.size, store.thinking) {
        val count = listState.layoutInfo.totalItemsCount
        if (count > 0) listState.animateScrollToItem(count - 1)
    }
    fun ask(q: String) {
        scope.launch { store.ask(q) }
    }
    Column(Modifier.fillMaxSize().imePadding()) {
        Row(Modifier.fillMaxWidth().padding(horizontal = 4.dp, vertical = 6.dp), verticalAlignment = Alignment.CenterVertically) {
            IconButton(onClick = onBack) { Icon(Icons.AutoMirrored.Filled.ArrowBack, "Back", tint = Brand.text) }
            Text("Ego AI", color = Brand.text, fontWeight = FontWeight.Bold, fontSize = 17.sp, modifier = Modifier.weight(1f))
            if (store.ai.isNotEmpty()) TextButton(onClick = { confirmClear = true }) { Text("Clear", color = ChatColors.amber) }
        }
        HorizontalDivider(color = Brand.line)
        LazyColumn(
            state = listState,
            modifier = Modifier.weight(1f).fillMaxWidth().padding(horizontal = 12.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            if (store.ai.isEmpty()) {
                item {
                    Column(Modifier.fillMaxWidth().padding(top = 30.dp), horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(10.dp)) {
                        EgoAIBadge(64.dp)
                        Text("Ego AI Assistant", color = Brand.text, fontWeight = FontWeight.Black, fontSize = 20.sp)
                        Text("Ask about wallets, storage, staking, nodes and everything else on Ego.", color = Brand.muted, fontSize = 14.sp, textAlign = TextAlign.Center)
                    }
                }
                items(EgoAI.starters) { group ->
                    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        SectionLabel(group.heading)
                        group.questions.forEach { q ->
                            Text(
                                q, color = Brand.text, fontWeight = FontWeight.SemiBold, fontSize = 14.sp,
                                modifier = Modifier.fillMaxWidth().clip(RoundedCornerShape(14.dp)).background(Brand.card)
                                    .border(1.dp, ChatColors.amber.copy(alpha = 0.35f), RoundedCornerShape(14.dp))
                                    .clickable(enabled = !store.thinking) { ask(q) }.padding(12.dp),
                            )
                        }
                    }
                }
            }
            items(store.ai, key = { it.id }) { message ->
                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.Bottom, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    if (message.fromMe) Spacer(Modifier.weight(1f).widthIn(min = 48.dp)) else EgoAIBadge(28.dp)
                    Text(
                        message.text,
                        color = if (message.fromMe) Color.White else Brand.text,
                        fontSize = 16.sp,
                        modifier = Modifier.weight(4f, fill = false).clip(RoundedCornerShape(18.dp))
                            .background(if (message.fromMe) ChatColors.glow else androidx.compose.ui.graphics.SolidColor(Brand.raised))
                            .padding(horizontal = 14.dp, vertical = 9.dp),
                    )
                    if (!message.fromMe) Spacer(Modifier.weight(1f).widthIn(min = 24.dp))
                }
            }
            if (store.thinking) {
                item {
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        EgoAIBadge(28.dp)
                        CircularProgressIndicator(color = ChatColors.amber, strokeWidth = 2.dp, modifier = Modifier.size(20.dp))
                    }
                }
            }
            if (followUps.isNotEmpty()) {
                item {
                    Column(Modifier.padding(start = 36.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        SectionLabel("Ask next")
                        followUps.forEach { q ->
                            Text(
                                q, color = Brand.text, fontWeight = FontWeight.SemiBold, fontSize = 13.sp,
                                modifier = Modifier.clip(RoundedCornerShape(50)).background(Brand.card)
                                    .border(1.dp, ChatColors.amber.copy(alpha = 0.35f), RoundedCornerShape(50))
                                    .clickable(enabled = !store.thinking) { ask(q) }.padding(horizontal = 12.dp, vertical = 8.dp),
                            )
                        }
                    }
                }
            }
            item { Spacer(Modifier.height(8.dp)) }
        }
        Column(Modifier.fillMaxWidth().background(Brand.ink).padding(horizontal = 12.dp, vertical = 8.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            store.problem?.let { ProblemBanner(it) }
            Row(
                Modifier.fillMaxWidth().clip(RoundedCornerShape(24.dp)).background(Brand.card).border(1.dp, ChatColors.amber.copy(alpha = 0.5f), RoundedCornerShape(24.dp)),
                verticalAlignment = Alignment.Bottom,
            ) {
                TextField(
                    value = draft,
                    onValueChange = { draft = it },
                    placeholder = { Text("Ask Ego AI anything…", color = Brand.muted) },
                    modifier = Modifier.weight(1f),
                    maxLines = 6,
                    colors = TextFieldDefaults.colors(
                        focusedContainerColor = Color.Transparent,
                        unfocusedContainerColor = Color.Transparent,
                        focusedIndicatorColor = Color.Transparent,
                        unfocusedIndicatorColor = Color.Transparent,
                        cursorColor = ChatColors.amber,
                        focusedTextColor = Brand.text,
                        unfocusedTextColor = Brand.text,
                    ),
                )
                val ready = !store.thinking && draft.isNotBlank()
                Box(
                    Modifier.padding(6.dp).size(38.dp).clip(CircleShape)
                        .background(if (ready) ChatColors.ai else androidx.compose.ui.graphics.SolidColor(Color.White.copy(alpha = 0.1f)))
                        .clickable(enabled = ready) {
                            val q = draft
                            draft = ""
                            ask(q)
                        },
                    contentAlignment = Alignment.Center,
                ) { Icon(Icons.Filled.ArrowUpward, "Ask", tint = Brand.ink, modifier = Modifier.size(20.dp)) }
            }
        }
    }
    if (confirmClear) {
        Confirm("Clear this conversation?", "Your chat with Ego AI is removed from this phone.", "Clear", { confirmClear = false }) { store.clearAI() }
    }
}
