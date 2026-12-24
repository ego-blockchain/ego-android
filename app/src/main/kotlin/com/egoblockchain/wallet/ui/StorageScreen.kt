@file:OptIn(ExperimentalMaterial3Api::class, ExperimentalFoundationApi::class)

package com.egoblockchain.wallet.ui

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.provider.OpenableColumns
import android.webkit.MimeTypeMap
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.Send
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.ArrowDownward
import androidx.compose.material.icons.filled.Autorenew
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.CloudDownload
import androidx.compose.material.icons.filled.CloudUpload
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Description
import androidx.compose.material.icons.filled.DownloadForOffline
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material.icons.filled.Folder
import androidx.compose.material.icons.filled.GridView
import androidx.compose.material.icons.filled.Link
import androidx.compose.material.icons.filled.Lock
import androidx.compose.material.icons.filled.PauseCircle
import androidx.compose.material.icons.filled.Photo
import androidx.compose.material.icons.filled.PhotoLibrary
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Storage
import androidx.compose.material.icons.filled.Videocam
import androidx.compose.material.icons.filled.Visibility
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.pulltorefresh.PullToRefreshBox
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.content.FileProvider
import com.egoblockchain.egokit.Amount
import com.egoblockchain.egokit.EGUSD
import com.egoblockchain.egokit.EgoShareLink
import com.egoblockchain.egokit.EgoStorage
import com.egoblockchain.egokit.LibraryFile
import com.egoblockchain.egokit.StorageError
import com.egoblockchain.wallet.AppModel
import com.egoblockchain.wallet.Authenticator
import com.egoblockchain.wallet.StorageStore
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.text.DateFormat
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

fun sizeLabel(gb: Long) = if (gb >= 1024) "${gb / 1024} TB" else "$gb GB"

fun byteText(n: Long): String {
    if (n < 1000) return "$n bytes"
    val units = listOf("KB", "MB", "GB", "TB")
    var v = n.toDouble()
    var i = -1
    while (v >= 1000 && i < units.size - 1) {
        v /= 1000
        i++
    }
    return if (v >= 100 || i == 0) "${v.toLong()} ${units[i]}" else String.format(Locale.US, "%.1f %s", v, units[i])
}

private fun dateText(ts: Long): String = DateFormat.getDateInstance(DateFormat.MEDIUM).format(Date(ts * 1000))

fun kindIcon(kind: LibraryFile.Kind): ImageVector = when (kind) {
    LibraryFile.Kind.PHOTO -> Icons.Filled.Photo
    LibraryFile.Kind.VIDEO -> Icons.Filled.Videocam
    LibraryFile.Kind.DOCUMENT -> Icons.Filled.Description
}

private fun mimeOf(name: String): String =
    MimeTypeMap.getSingleton().getMimeTypeFromExtension(name.substringAfterLast('.', "").lowercase()) ?: "application/octet-stream"

fun openFileExternally(context: Context, model: AppModel, file: File, name: String) {
    val uri = FileProvider.getUriForFile(context, context.packageName + ".files", file)
    val intent = Intent(Intent.ACTION_VIEW).setDataAndType(uri, mimeOf(name)).addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
    model.stepOut()
    runCatching { context.startActivity(Intent.createChooser(intent, name)) }
}

fun sendFileExternally(context: Context, model: AppModel, file: File, name: String) {
    val uri = FileProvider.getUriForFile(context, context.packageName + ".files", file)
    val intent = Intent(Intent.ACTION_SEND).setType(mimeOf(name)).putExtra(Intent.EXTRA_STREAM, uri).addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
    model.stepOut()
    runCatching { context.startActivity(Intent.createChooser(intent, name)) }
}

private fun displayName(context: Context, uri: Uri): String? = runCatching {
    context.contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use { c ->
        if (c.moveToFirst()) c.getString(0) else null
    }
}.getOrNull()

private fun sizeOf(context: Context, uri: Uri): Long? = runCatching {
    context.contentResolver.query(uri, arrayOf(OpenableColumns.SIZE), null, null, null)?.use { c ->
        if (c.moveToFirst() && !c.isNull(0)) c.getLong(0) else null
    }
}.getOrNull()

private suspend fun readPicked(context: Context, uris: List<Uri>, media: Boolean): Pair<List<Pair<String, ByteArray>>, String?> = withContext(Dispatchers.IO) {
    val out = mutableListOf<Pair<String, ByteArray>>()
    var problem: String? = null
    val stamp = SimpleDateFormat("yyyy-MM-dd HH.mm.ss", Locale.US).format(Date())
    uris.forEachIndexed { i, uri ->
        val size = sizeOf(context, uri)
        if (size != null && size > EgoStorage.MAX_FILE_BYTES) {
            problem = StorageError.tooLarge.message
            return@forEachIndexed
        }
        val data = runCatching { context.contentResolver.openInputStream(uri)?.use { it.readBytes() } }.getOrNull() ?: return@forEachIndexed
        if (data.size > EgoStorage.MAX_FILE_BYTES) {
            problem = StorageError.tooLarge.message
            return@forEachIndexed
        }
        val mime = context.contentResolver.getType(uri) ?: ""
        val given = displayName(context, uri)
        val name = if (!given.isNullOrBlank()) given else {
            val ext = MimeTypeMap.getSingleton().getExtensionFromMimeType(mime) ?: if (mime.startsWith("video")) "mp4" else "jpg"
            val stem = if (mime.startsWith("video")) "Video" else if (media) "Photo" else "File"
            "$stem $stamp${if (uris.size > 1) " ${i + 1}" else ""}.$ext"
        }
        out.add(name to data)
    }
    out to problem
}

@Composable
fun StorageTab(model: AppModel, state: AppModel.State) {
    val store = model.storage
    var showingPlans by remember { mutableStateOf(false) }
    var opened by remember { mutableStateOf<String?>(null) }
    LaunchedEffect(state.address, state.network) {
        delay(450)
        store.clearOpenedCopies()
        while (true) {
            store.attach()
            store.refresh()
            delay(60_000)
        }
    }
    val openFile = opened?.let { cid -> store.files.firstOrNull { it.cid == cid } }
    when {
        !store.planChosen -> PlansPage(model, store, state, firstTime = true) {}
        showingPlans -> {
            BackHandler { showingPlans = false }
            PlansPage(model, store, state, firstTime = false) { showingPlans = false }
        }
        openFile != null -> {
            BackHandler { opened = null }
            FileDetail(model, store, openFile) { opened = null }
        }
        else -> LibraryPage(model, store, onPlans = { showingPlans = true }, onOpen = { opened = it.cid })
    }
}

@Composable
private fun Tag(text: String, color: Color) {
    Text(
        text, color = Brand.ink, fontSize = 10.sp, fontWeight = FontWeight.ExtraBold,
        modifier = Modifier.clip(RoundedCornerShape(50)).background(color).padding(horizontal = 7.dp, vertical = 3.dp),
    )
}

@Composable
private fun PillButton(text: String, icon: ImageVector? = null, color: Color = Brand.lime, textColor: Color = Brand.ink, onClick: () -> Unit) {
    Row(
        Modifier.clip(RoundedCornerShape(50)).background(color).clickable(onClick = onClick).padding(horizontal = 14.dp, vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        if (icon != null) Icon(icon, null, tint = textColor, modifier = Modifier.size(16.dp))
        Text(text, color = textColor, fontWeight = FontWeight.Bold, fontSize = 14.sp)
    }
}

@Composable
private fun TestingNote() {
    NoteCard(
        "Ego Storage is still in testing. Plans are paid with testnet EGUSD, and your plan works for real while it runs: upload, open, send and delete your files any time. Keep your own copy of anything important until the main network launches.",
    )
}

@Composable
private fun PlansPage(model: AppModel, store: StorageStore, state: AppModel.State, firstTime: Boolean, onClose: () -> Unit) {
    var billing by remember { mutableStateOf(EgoStorage.Billing.MONTHLY) }
    var selected by remember { mutableStateOf("pro") }
    var busy by remember { mutableStateOf(false) }
    var problem by remember { mutableStateOf<String?>(null) }
    var paidHash by remember { mutableStateOf<String?>(null) }
    var converting by remember { mutableStateOf(false) }
    var confirming by remember { mutableStateOf(false) }
    val scope = rememberCoroutineScope()
    val plan = store.openPlans.firstOrNull { it.id == selected } ?: EgoStorage.plans.firstOrNull { it.id == selected } ?: EgoStorage.plans[0]
    val cost = plan.credits(billing)
    val have = state.credits ?: 0L
    val affordable = cost <= have
    val isCurrent = !plan.isFree && store.currentPlan.id == plan.id && store.subscription?.billing == billing
    val expiry = store.subscription?.let { dateText(it.expiresAt) } ?: ""

    Column(
        Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp),
    ) {
        if (!firstTime) {
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End) {
                Box(Modifier.size(32.dp).clip(CircleShape).background(Brand.raised).clickable(onClick = onClose), contentAlignment = Alignment.Center) {
                    Icon(Icons.Filled.Close, "Close", tint = Brand.muted, modifier = Modifier.size(16.dp))
                }
            }
        }
        val hash = paidHash
        if (hash != null) {
            Column(Modifier.fillMaxWidth().padding(top = 30.dp), horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(12.dp)) {
                Icon(Icons.Filled.CheckCircle, null, tint = Brand.mint, modifier = Modifier.size(64.dp))
                Text("${plan.name} plan paid", color = Brand.text, fontSize = 24.sp, fontWeight = FontWeight.ExtraBold)
                Text(
                    "Your space grows to ${sizeLabel(plan.gb)} as soon as the network confirms the payment, usually within seconds.",
                    color = Brand.muted, textAlign = TextAlign.Center, style = MaterialTheme.typography.bodySmall,
                )
                Text(hash, color = Brand.muted, fontFamily = Mono, fontSize = 11.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
            PrimaryButton("Open my storage") { if (firstTime) store.chooseFree() else onClose() }
            return@Column
        }
        Column(Modifier.fillMaxWidth(), horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Box(Modifier.size(64.dp).clip(CircleShape).background(Brand.lime.copy(alpha = 0.14f)), contentAlignment = Alignment.Center) {
                Icon(Icons.Filled.Lock, null, tint = Brand.lime, modifier = Modifier.size(30.dp))
            }
            Text(
                if (firstTime) "Your private cloud on Ego" else "Change your plan",
                color = Brand.text, fontSize = 26.sp, fontWeight = FontWeight.ExtraBold, textAlign = TextAlign.Center,
            )
            Text(
                "Photos, videos and documents, encrypted on this phone and spread across Ego Desktop computers. Only you hold the key.",
                color = Brand.muted, textAlign = TextAlign.Center, style = MaterialTheme.typography.bodySmall,
            )
        }
        TestingNote()
        Row(Modifier.fillMaxWidth().clip(RoundedCornerShape(14.dp)).background(Brand.raised).padding(4.dp)) {
            EgoStorage.Billing.entries.forEach { b ->
                val on = b == billing
                Box(
                    Modifier.weight(1f).clip(RoundedCornerShape(10.dp)).background(if (on) Brand.lime else Color.Transparent).clickable { billing = b }.padding(vertical = 10.dp),
                    contentAlignment = Alignment.Center,
                ) {
                    Text(if (b == EgoStorage.Billing.ANNUAL) "Yearly · 2 months free" else "Monthly", color = if (on) Brand.ink else Brand.text, fontWeight = FontWeight.Bold, fontSize = 13.sp)
                }
            }
        }
        store.openPlans.forEach { p -> PlanCard(store, p, billing, p.id == selected) { selected = p.id } }
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Icon(Icons.Filled.Storage, null, tint = Brand.mint, modifier = Modifier.size(16.dp))
            val c = store.capacity
            Text(
                if (c != null) "${byteText(c.freeBytes)} free on ${c.providers} Ego Desktop computer${if (c.providers == 1) "" else "s"}" else "Checking network space…",
                color = Brand.muted, style = MaterialTheme.typography.bodySmall,
            )
        }
        EgoCard {
            SectionLabel("Every plan")
            listOf(
                "Encrypted on this phone with AES-256 before it leaves",
                "File names stay private: the network sees only IDs",
                "Spread across Ego Desktop computers, no central server",
                "Send any file with a link only the recipient opens",
                "Delete anything, any time",
            ).forEach { line ->
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Icon(Icons.Filled.Check, null, tint = Brand.lime, modifier = Modifier.size(16.dp))
                    Text(line, color = Brand.text, style = MaterialTheme.typography.bodySmall)
                }
            }
        }
        problem?.let { ProblemBanner(it) }
        when {
            plan.isFree -> PrimaryButton(if (store.planChosen) "Stay on Free" else "Start with Free 5 GB") {
                store.chooseFree()
                if (!firstTime) onClose()
            }
            isCurrent -> NoteCard(
                if (store.autoRenew) "You're on this plan. It renews automatically after $expiry; you can stop that in Storage."
                else "You're on this plan. It runs until $expiry and won't renew.",
            )
            !store.networkHasRoom(plan) -> NoteCard(
                "The network doesn't have ${sizeLabel(plan.gb)} free yet, so this plan can't be bought. It opens as more Ego Desktop computers share space.",
            )
            else -> Column(verticalArrangement = Arrangement.spacedBy(8.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                PrimaryButton(if (busy) "Paying…" else "Pay ${EGUSD.format(cost)} EGUSD", enabled = affordable && !busy) { confirming = true }
                if (affordable) {
                    Text(
                        "${EGUSD.format(cost)} for ${if (billing == EgoStorage.Billing.ANNUAL) "a year" else "a month"}, paid in EGUSD, so the price never moves with EGOC. Renews automatically; stop any time in Storage.",
                        color = Brand.muted, textAlign = TextAlign.Center, style = MaterialTheme.typography.bodySmall,
                    )
                } else {
                    Text("Plans are paid in EGUSD. You have ${EGUSD.format(have)}.", color = Brand.warning, style = MaterialTheme.typography.bodySmall)
                    SecondaryButton("Convert EGOC to EGUSD") { converting = true }
                }
            }
        }
        if (!firstTime) SecondaryButton("Close", onClick = onClose)
        Spacer(Modifier.height(20.dp))
    }
    if (confirming) {
        AlertDialog(
            onDismissRequest = { confirming = false },
            containerColor = Brand.card,
            title = { Text("Pay for ${plan.name}?", color = Brand.text) },
            text = { Text("${EGUSD.format(cost)} EGUSD for ${sizeLabel(plan.gb)}, ${if (billing == EgoStorage.Billing.ANNUAL) "for a year" else "for a month"}.", color = Brand.muted) },
            confirmButton = {
                TextButton(onClick = {
                    confirming = false
                    busy = true
                    problem = null
                    scope.launch {
                        try {
                            paidHash = store.subscribe(plan, billing)
                        } catch (e: Exception) {
                            problem = model.message(e)
                        }
                        busy = false
                    }
                }) { Text("Pay", color = Brand.lime, fontWeight = FontWeight.Bold) }
            },
            dismissButton = { TextButton(onClick = { confirming = false }) { Text("Cancel", color = Brand.muted) } },
        )
    }
    if (converting) ConvertSheet(model, state) { converting = false }
}

@Composable
private fun PlanCard(store: StorageStore, p: EgoStorage.Plan, billing: EgoStorage.Billing, on: Boolean, onClick: () -> Unit) {
    val current = store.planChosen && store.currentPlan.id == p.id
    val room = store.networkHasRoom(p)
    Row(
        Modifier
            .fillMaxWidth()
            .alpha(if (room) 1f else 0.6f)
            .clip(RoundedCornerShape(20.dp))
            .background(if (on) Brand.raised else Brand.card)
            .border(if (on) 1.5.dp else 1.dp, if (on) Brand.lime else Brand.line, RoundedCornerShape(20.dp))
            .clickable(onClick = onClick)
            .padding(16.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(14.dp),
    ) {
        Box(Modifier.size(22.dp).clip(CircleShape).border(2.dp, if (on) Brand.lime else Brand.muted.copy(alpha = 0.4f), CircleShape), contentAlignment = Alignment.Center) {
            if (on) Box(Modifier.size(12.dp).clip(CircleShape).background(Brand.lime))
        }
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(3.dp)) {
            Row(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.CenterVertically) {
                Text(p.name, color = Brand.text, fontWeight = FontWeight.ExtraBold, fontSize = 17.sp)
                if (current) Tag("Current", Brand.mint) else if (p.highlight) Tag("Most popular", Brand.lime)
            }
            Text(sizeLabel(p.gb), color = Brand.muted, fontWeight = FontWeight.SemiBold, fontSize = 14.sp)
            if (!room) Text("Waiting for network space", color = Brand.warning, fontSize = 12.sp, maxLines = 1)
        }
        Column(Modifier.width(96.dp), horizontalAlignment = Alignment.End) {
            if (p.isFree) {
                Text("Free", color = Brand.text, fontWeight = FontWeight.ExtraBold, fontSize = 20.sp)
            } else {
                Text(
                    String.format(Locale.US, "$%.2f", if (billing == EgoStorage.Billing.ANNUAL) p.annualUsd / 12 else p.monthlyUsd),
                    color = if (on) Brand.lime else Brand.text, fontWeight = FontWeight.ExtraBold, fontSize = 20.sp,
                )
                Text(
                    if (billing == EgoStorage.Billing.ANNUAL) "a month,\nbilled yearly" else "a month",
                    color = Brand.muted, fontSize = 11.sp, textAlign = TextAlign.End,
                )
            }
        }
    }
}

@Composable
fun ConvertSheet(model: AppModel, state: AppModel.State, onDone: () -> Unit) {
    val sheet = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    val scope = rememberCoroutineScope()
    var amountText by remember { mutableStateOf("") }
    var price by remember { mutableStateOf<Long?>(null) }
    var fee by remember { mutableStateOf<Long?>(null) }
    var reviewing by remember { mutableStateOf(false) }
    var busy by remember { mutableStateOf(false) }
    var problem by remember { mutableStateOf<String?>(null) }
    var sentHash by remember { mutableStateOf<String?>(null) }
    LaunchedEffect(Unit) {
        fee = model.networkFee()
        try {
            val p = model.egocPriceMicroUsd()
            if (p > 0) price = p else problem = "There's no EGOC price right now, so EGUSD can't be minted."
        } catch (e: Exception) {
            problem = model.message(e)
        }
    }
    val amount = Amount.parse(amountText)
    val credits = if (amount != null && price != null) EGUSD.credits(amount, price!!) else 0L
    val balance = state.balance
    val affordable = amount == null || balance == null || amount + (fee ?: 0L) <= balance
    val maxBurn = balance?.let { if (it > (fee ?: 0L)) it - (fee ?: 0L) else 0L }
    ModalBottomSheet(onDismissRequest = onDone, sheetState = sheet, containerColor = Brand.ink) {
        Column(Modifier.fillMaxWidth().verticalScroll(rememberScrollState()).padding(horizontal = 20.dp).padding(bottom = 28.dp), verticalArrangement = Arrangement.spacedBy(14.dp)) {
            Text(if (sentHash != null) "Converted" else "Convert to EGUSD", color = Brand.text, fontSize = 24.sp, fontWeight = FontWeight.ExtraBold)
            val hash = sentHash
            if (hash != null) {
                Text("${EGUSD.format(credits)} on the way", color = Brand.mint, fontSize = 20.sp, fontWeight = FontWeight.Bold)
                Text("Your EGUSD shows once the network confirms it.", color = Brand.muted, style = MaterialTheme.typography.bodySmall)
                Text(hash, color = Brand.muted, fontFamily = Mono, fontSize = 11.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                PrimaryButton("Done", onClick = onDone)
                return@Column
            }
            Text("Stable dollars on Ego. 1 EGUSD is always $1.", color = Brand.muted, style = MaterialTheme.typography.bodySmall)
            val p = price
            if (reviewing && amount != null && p != null) {
                EgoCard {
                    SummaryLine("Burn", "${Amount.format(amount)} EGOC")
                    SummaryLine("EGOC price", "$${Amount.format(p)}")
                    SummaryLine("Network fee", fee?.let { "${Amount.format(it)} EGOC" } ?: "—")
                    HorizontalDivider(color = Brand.line)
                    SummaryLine("You get", EGUSD.format(credits), strong = true)
                }
                ProblemBanner("The EGOC is burned. EGUSD can't be turned back into EGOC.")
                problem?.let { ProblemBanner(it) }
                PrimaryButton(if (busy) "Converting…" else "Convert", enabled = !busy) {
                    busy = true
                    problem = null
                    scope.launch {
                        if (!model.codeGate.require(Authenticator.Action.SEND)) {
                            busy = false
                            return@launch
                        }
                        try {
                            sentHash = model.convertToEGUSD(amount, p)
                        } catch (e: Exception) {
                            problem = model.message(e)
                        }
                        busy = false
                    }
                }
                SecondaryButton("Change something", enabled = !busy) { reviewing = false }
            } else {
                EgoField(amountText, { amountText = it }, "EGOC to convert", number = true)
                Text(p?.let { "At $${Amount.format(it)} per EGOC" } ?: "Getting the EGOC price…", color = Brand.muted, style = MaterialTheme.typography.bodySmall)
                if (maxBurn != null) {
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        listOf("25%" to maxBurn / 4, "50%" to maxBurn / 2, "Max" to maxBurn).forEach { (label, v) ->
                            PillButton(label, color = Brand.raised, textColor = Brand.text) { amountText = Amount.format(v) }
                        }
                    }
                }
                if (amountText.isNotEmpty() && (amount ?: 0L) == 0L) ProblemBanner("Enter an amount with up to 6 decimals.")
                else if (!affordable) ProblemBanner("That's more than your balance after the network fee.")
                Icon(Icons.Filled.ArrowDownward, null, tint = Brand.mint, modifier = Modifier.align(Alignment.CenterHorizontally))
                EgoCard {
                    SectionLabel("You get")
                    Text(if (credits > 0) EGUSD.format(credits) else "$0.00", color = Brand.lime, fontSize = 36.sp, fontWeight = FontWeight.ExtraBold, modifier = Modifier.align(Alignment.CenterHorizontally))
                }
                problem?.let { ProblemBanner(it) }
                PrimaryButton("Review", enabled = p != null && credits > 0 && affordable) { reviewing = true }
            }
        }
    }
}

@Composable
private fun SummaryLine(label: String, value: String, strong: Boolean = false, mono: Boolean = false) {
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        Text(label, color = Brand.muted, style = MaterialTheme.typography.bodySmall, modifier = Modifier.weight(1f))
        Text(
            value, color = if (strong) Brand.lime else Brand.text, fontWeight = if (strong) FontWeight.ExtraBold else FontWeight.SemiBold,
            fontSize = if (strong) 18.sp else 14.sp, fontFamily = if (mono) Mono else null, maxLines = 1, overflow = TextOverflow.Ellipsis,
        )
    }
}

@Composable
private fun LibraryPage(model: AppModel, store: StorageStore, onPlans: () -> Unit, onOpen: (LibraryFile) -> Unit) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var filter by remember { mutableStateOf<LibraryFile.Kind?>(null) }
    var menu by remember { mutableStateOf(false) }
    var openingLink by remember { mutableStateOf(false) }
    var refreshing by remember { mutableStateOf(false) }
    var confirmStopRenew by remember { mutableStateOf(false) }
    var sendingDesktop by remember { mutableStateOf<com.egoblockchain.egokit.AccountRecord.File?>(null) }
    val pickMedia = rememberLauncherForActivityResult(ActivityResultContracts.PickMultipleVisualMedia(20)) { uris ->
        if (uris.isNotEmpty()) scope.launch {
            val (items, problem) = readPicked(context, uris, true)
            if (problem != null) store.problem = problem
            if (items.isNotEmpty()) store.add(items)
        }
    }
    val pickFiles = rememberLauncherForActivityResult(ActivityResultContracts.OpenMultipleDocuments()) { uris ->
        if (uris.isNotEmpty()) scope.launch {
            val (items, problem) = readPicked(context, uris, false)
            if (problem != null) store.problem = problem
            if (items.isNotEmpty()) store.add(items)
        }
    }
    fun photos() {
        model.stepOut()
        pickMedia.launch(PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageAndVideo))
    }
    fun documents() {
        model.stepOut()
        pickFiles.launch(arrayOf("*/*"))
    }
    val shown = store.files(filter)
    val account by model.account.view.collectAsState()
    LaunchedEffect(Unit) { runCatching { model.account.refresh() } }

    PullToRefreshBox(isRefreshing = refreshing, onRefresh = {
        scope.launch {
            refreshing = true
            store.refresh()
            refreshing = false
        }
    }, modifier = Modifier.fillMaxSize()) {
        Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(16.dp), verticalArrangement = Arrangement.spacedBy(16.dp)) {
            PageTitle("Storage") {
                Box {
                    PillButton("Add", Icons.Filled.Add) { menu = true }
                    DropdownMenu(expanded = menu, onDismissRequest = { menu = false }, containerColor = Brand.raised) {
                        DropdownMenuItem(text = { Text("Photos & Videos") }, leadingIcon = { Icon(Icons.Filled.PhotoLibrary, null) }, onClick = { menu = false; photos() })
                        DropdownMenuItem(text = { Text("Files") }, leadingIcon = { Icon(Icons.Filled.Folder, null) }, onClick = { menu = false; documents() })
                        HorizontalDivider(color = Brand.line)
                        DropdownMenuItem(text = { Text("Open an Ego link") }, leadingIcon = { Icon(Icons.Filled.Link, null) }, onClick = { menu = false; openingLink = true })
                    }
                }
            }
            UsageCard(store, onPlans) { confirmStopRenew = true }
            Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                FilterChip(filter == null, "All", Icons.Filled.GridView, store.files.size) { filter = null }
                FilterChip(filter == LibraryFile.Kind.PHOTO, "Photos", kindIcon(LibraryFile.Kind.PHOTO), store.files(LibraryFile.Kind.PHOTO).size) { filter = LibraryFile.Kind.PHOTO }
                FilterChip(filter == LibraryFile.Kind.VIDEO, "Videos", kindIcon(LibraryFile.Kind.VIDEO), store.files(LibraryFile.Kind.VIDEO).size) { filter = LibraryFile.Kind.VIDEO }
                FilterChip(filter == LibraryFile.Kind.DOCUMENT, "Documents", kindIcon(LibraryFile.Kind.DOCUMENT), store.files(LibraryFile.Kind.DOCUMENT).size) { filter = LibraryFile.Kind.DOCUMENT }
            }
            store.working?.let { w ->
                Row(
                    Modifier.fillMaxWidth().clip(RoundedCornerShape(16.dp)).background(Brand.lime.copy(alpha = 0.08f)).padding(14.dp),
                    verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    CircularProgressIndicator(Modifier.size(18.dp), color = Brand.lime, strokeWidth = 2.dp)
                    Text(w, color = Brand.text, style = MaterialTheme.typography.bodySmall)
                }
            }
            store.problem?.let { ProblemBanner(it) }
            val waiting = store.files.count { it.state == LibraryFile.State.WAITING }
            if (waiting > 0) {
                NoteCard(
                    store.uploadNote ?: "$waiting file${if (waiting == 1) " is" else "s are"} encrypted on this phone and going to the Ego network as soon as a gateway takes ${if (waiting == 1) "it" else "them"}. They open, send and delete normally meanwhile.",
                )
            }
            DesktopFiles(account.desktop?.files ?: emptyList(), account.desktop?.contacts?.isNotEmpty() == true) { sendingDesktop = it }
            if (shown.isEmpty()) {
                Column(Modifier.fillMaxWidth().padding(vertical = 20.dp), horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(14.dp)) {
                    Icon(filter?.let { kindIcon(it) } ?: Icons.Filled.Lock, null, tint = Brand.lime, modifier = Modifier.size(44.dp))
                    Text(
                        if (filter == null) "Nothing stored yet" else "No ${kindTitle(filter!!)} yet",
                        color = Brand.text, fontSize = 20.sp, fontWeight = FontWeight.ExtraBold,
                    )
                    Text(
                        "Add photos, videos or documents. They're encrypted on this phone before anything leaves it.",
                        color = Brand.muted, textAlign = TextAlign.Center, style = MaterialTheme.typography.bodySmall,
                    )
                    Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                        PillButton("Photos", Icons.Filled.PhotoLibrary, color = Brand.raised, textColor = Brand.text) { photos() }
                        PillButton("Files", Icons.Filled.Folder, color = Brand.raised, textColor = Brand.text) { documents() }
                    }
                }
            } else {
                if (filter != LibraryFile.Kind.DOCUMENT) MediaGrid(store, shown.filter { it.kind != LibraryFile.Kind.DOCUMENT }, onOpen)
                if (filter == null || filter == LibraryFile.Kind.DOCUMENT) DocumentList(store, shown.filter { it.kind == LibraryFile.Kind.DOCUMENT }, onOpen)
            }
            Spacer(Modifier.height(20.dp))
        }
    }
    if (openingLink) OpenLinkSheet(model, store) { openingLink = false }
    if (confirmStopRenew) {
        val s = store.subscription
        AlertDialog(
            onDismissRequest = { confirmStopRenew = false },
            containerColor = Brand.card,
            title = { Text("Stop auto-renew?", color = Brand.text) },
            text = {
                Text(
                    "Your ${s?.plan?.name ?: ""} plan still runs until ${s?.let { dateText(it.expiresAt) } ?: ""}. After that your files keep their space for 30 days, then you're back on Free 5 GB.",
                    color = Brand.muted,
                )
            },
            confirmButton = {
                TextButton(onClick = {
                    confirmStopRenew = false
                    store.changeAutoRenew(false)
                }) { Text("Stop auto-renew", color = Brand.danger, fontWeight = FontWeight.Bold) }
            },
            dismissButton = { TextButton(onClick = { confirmStopRenew = false }) { Text("Cancel", color = Brand.muted) } },
        )
    }
    sendingDesktop?.let { file -> SendDesktopFileSheet(model, file) { sendingDesktop = null } }
}

private fun kindTitle(kind: LibraryFile.Kind) = when (kind) {
    LibraryFile.Kind.PHOTO -> "photos"
    LibraryFile.Kind.VIDEO -> "videos"
    LibraryFile.Kind.DOCUMENT -> "documents"
}

@Composable
private fun FilterChip(on: Boolean, title: String, icon: ImageVector, count: Int, onClick: () -> Unit) {
    Row(
        Modifier
            .clip(RoundedCornerShape(50))
            .background(if (on) Brand.lime else Brand.raised)
            .border(1.dp, if (on) Color.Transparent else Brand.line, RoundedCornerShape(50))
            .clickable(onClick = onClick)
            .padding(horizontal = 14.dp, vertical = 9.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        Icon(icon, null, tint = if (on) Brand.ink else Brand.text, modifier = Modifier.size(16.dp))
        Text("$title $count", color = if (on) Brand.ink else Brand.text, fontWeight = FontWeight.Bold, fontSize = 14.sp)
    }
}

@Composable
private fun UsageCard(store: StorageStore, onPlans: () -> Unit, onStopRenew: () -> Unit) {
    val quota = store.quota
    val used = store.used
    val fraction = if (quota > 0) minOf(1f, used.toFloat() / quota.toFloat()) else 0f
    val now = System.currentTimeMillis() / 1000
    val s = store.subscription
    val status = when {
        s == null -> "5 GB, no charge"
        !s.confirmed -> "${s.plan.name} payment confirming…"
        s.active(now) -> "${sizeLabel(s.plan.gb)} · runs until ${dateText(s.expiresAt)}"
        s.inGrace(now) -> "Ended ${dateText(s.expiresAt)} · space kept for 30 days"
        else -> "${s.plan.name} ended ${dateText(s.expiresAt)}"
    }
    EgoCard {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(3.dp)) {
                Row(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.CenterVertically) {
                    Text("${store.currentPlan.name} plan", color = Brand.text, fontWeight = FontWeight.ExtraBold, fontSize = 17.sp)
                    Text(
                        "TESTNET", color = Brand.warning, fontSize = 9.sp, fontWeight = FontWeight.ExtraBold,
                        modifier = Modifier.clip(RoundedCornerShape(50)).background(Brand.warning.copy(alpha = 0.15f)).padding(horizontal = 6.dp, vertical = 2.dp),
                    )
                }
                Text(status, color = Brand.muted, fontSize = 12.sp)
            }
            PillButton(if (store.currentPlan.id == "max") "Manage" else "Upgrade", onClick = onPlans)
        }
        Box(Modifier.fillMaxWidth().height(10.dp).clip(RoundedCornerShape(50)).background(Color.White.copy(alpha = 0.08f))) {
            Box(Modifier.fillMaxWidth(fraction.coerceAtLeast(0.02f)).height(10.dp).clip(RoundedCornerShape(50)).background(if (fraction > 0.9f) Brand.warning else Brand.lime))
        }
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            Text("${byteText(used)} of ${byteText(quota)} used", color = Brand.muted, fontSize = 12.sp, modifier = Modifier.weight(1f))
            LibraryFile.Kind.entries.forEach { kind ->
                val n = store.files(kind).size
                if (n > 0) {
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(3.dp)) {
                        Icon(kindIcon(kind), null, tint = Brand.muted, modifier = Modifier.size(13.dp))
                        Text("$n", color = Brand.muted, fontSize = 12.sp)
                    }
                }
            }
        }
        if (s != null && !s.plan.isFree && s.confirmed && (s.active(now) || s.inGrace(now))) {
            HorizontalDivider(color = Brand.line)
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                Icon(if (store.autoRenew) Icons.Filled.Autorenew else Icons.Filled.PauseCircle, null, tint = if (store.autoRenew) Brand.mint else Brand.muted, modifier = Modifier.size(20.dp))
                Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                    Text(if (store.autoRenew) "Renews automatically" else "Auto-renew is off", color = Brand.text, fontWeight = FontWeight.Bold, fontSize = 14.sp)
                    Text(
                        if (store.autoRenew) "${EGUSD.format(EgoStorage.current(s.plan, store.openPlans).credits(s.billing))} EGUSD after ${dateText(s.expiresAt)}, paid when you next open Ego Wallet."
                        else "Your ${s.plan.name} plan ends ${dateText(s.expiresAt)}.",
                        color = Brand.muted, fontSize = 12.sp,
                    )
                }
                if (store.autoRenew) {
                    PillButton("Stop", color = Brand.danger.copy(alpha = 0.15f), textColor = Brand.danger, onClick = onStopRenew)
                } else {
                    PillButton("Turn on") { store.changeAutoRenew(true) }
                }
            }
            store.renewNote?.let { Text(it, color = Brand.warning, fontSize = 12.sp) }
        }
        HorizontalDivider(color = Brand.line)
        Row(verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                Text("Optimize phone storage", color = Brand.text, fontWeight = FontWeight.Bold, fontSize = 14.sp)
                Text(
                    if (store.optimize) "Files live on the Ego network and download when you open them. ${byteText(store.onDeviceBytes)} on this phone now."
                    else "Every file also stays on this phone. ${byteText(store.onDeviceBytes)} on this phone now.",
                    color = Brand.muted, fontSize = 12.sp,
                )
            }
            Switch(
                checked = store.optimize, onCheckedChange = { store.changeOptimize(it) },
                colors = SwitchDefaults.colors(checkedThumbColor = Brand.ink, checkedTrackColor = Brand.mint),
            )
        }
    }
}

@Composable
private fun CloudBadge(store: StorageStore, file: LibraryFile, onImage: Boolean = true) {
    val progress = store.downloads[file.cid]
    val icon: ImageVector? = when {
        progress != null -> null
        file.state == LibraryFile.State.WAITING -> Icons.Filled.CloudUpload
        !store.onDevice.contains(file.cid) -> Icons.Filled.CloudDownload
        store.kept.contains(file.cid) -> Icons.Filled.DownloadForOffline
        else -> return
    }
    Box(
        Modifier.then(if (onImage) Modifier.clip(CircleShape).background(Color.Black.copy(alpha = 0.45f)).padding(5.dp) else Modifier),
        contentAlignment = Alignment.Center,
    ) {
        if (progress != null) {
            CircularProgressIndicator(progress = { progress.coerceAtLeast(0.04f) }, modifier = Modifier.size(14.dp), color = Brand.mint, strokeWidth = 2.dp, trackColor = Color.White.copy(alpha = 0.25f))
        } else if (icon != null) {
            Icon(icon, null, tint = if (onImage) Color.White else Brand.muted, modifier = Modifier.size(14.dp))
        }
    }
}

@Composable
private fun FileMenu(store: StorageStore, file: LibraryFile, expanded: Boolean, onDismiss: () -> Unit) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    DropdownMenu(expanded = expanded, onDismissRequest = onDismiss, containerColor = Brand.raised) {
        if (file.state == LibraryFile.State.STORED) {
            if (store.onDevice.contains(file.cid)) {
                if (!store.kept.contains(file.cid)) {
                    DropdownMenuItem(text = { Text("Keep on phone") }, leadingIcon = { Icon(Icons.Filled.DownloadForOffline, null) }, onClick = { onDismiss(); store.setKept(file, true) })
                }
                DropdownMenuItem(text = { Text("Remove download") }, leadingIcon = { Icon(Icons.Filled.CloudUpload, null) }, onClick = { onDismiss(); store.removeDownload(file) })
            } else {
                DropdownMenuItem(text = { Text("Download now") }, leadingIcon = { Icon(Icons.Filled.CloudDownload, null) }, onClick = {
                    onDismiss()
                    scope.launch { runCatching { store.download(file) }.onFailure { store.problem = it.message } }
                })
                DropdownMenuItem(text = { Text("Keep on phone") }, leadingIcon = { Icon(Icons.Filled.DownloadForOffline, null) }, onClick = { onDismiss(); store.setKept(file, true) })
            }
            DropdownMenuItem(text = { Text("Copy Ego link") }, leadingIcon = { Icon(Icons.Filled.Link, null) }, onClick = {
                onDismiss()
                copyText(context, "Ego link", store.shareLink(file), sensitive = true)
            })
        }
        DropdownMenuItem(text = { Text("Delete", color = Brand.danger) }, leadingIcon = { Icon(Icons.Filled.Delete, null, tint = Brand.danger) }, onClick = { onDismiss(); store.delete(file) })
    }
}

@Composable
private fun MediaGrid(store: StorageStore, items: List<LibraryFile>, onOpen: (LibraryFile) -> Unit) {
    if (items.isEmpty()) return
    Column(Modifier.fillMaxWidth().clip(RoundedCornerShape(16.dp)), verticalArrangement = Arrangement.spacedBy(4.dp)) {
        items.chunked(3).forEach { row ->
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                row.forEach { file ->
                    var menu by remember(file.cid) { mutableStateOf(false) }
                    Box(Modifier.weight(1f).aspectRatio(1f).combinedClickable(onClick = { onOpen(file) }, onLongClick = { menu = true })) {
                        MediaTile(store, file)
                        FileMenu(store, file, menu) { menu = false }
                    }
                }
                repeat(3 - row.size) { Spacer(Modifier.weight(1f)) }
            }
        }
    }
}

@Composable
private fun MediaTile(store: StorageStore, file: LibraryFile) {
    val thumb = remember(file.thumbnail) { store.thumbnail(file) }
    Box(Modifier.fillMaxSize().background(Brand.raised)) {
        if (thumb != null) {
            Image(thumb.asImageBitmap(), file.name, contentScale = ContentScale.Crop, modifier = Modifier.fillMaxSize())
        } else {
            Icon(kindIcon(file.kind), null, tint = Brand.muted, modifier = Modifier.size(28.dp).align(Alignment.Center))
        }
        if (file.kind == LibraryFile.Kind.VIDEO) {
            Box(Modifier.align(Alignment.BottomStart).padding(5.dp).clip(CircleShape).background(Color.Black.copy(alpha = 0.45f)).padding(5.dp)) {
                Icon(Icons.Filled.PlayArrow, null, tint = Color.White, modifier = Modifier.size(12.dp))
            }
        }
        Box(Modifier.align(Alignment.TopEnd).padding(5.dp)) { CloudBadge(store, file) }
    }
}

@Composable
private fun DocumentList(store: StorageStore, items: List<LibraryFile>, onOpen: (LibraryFile) -> Unit) {
    if (items.isEmpty()) return
    EgoCard {
        items.forEachIndexed { i, file ->
            var menu by remember(file.cid) { mutableStateOf(false) }
            Box {
                Row(
                    Modifier.fillMaxWidth().combinedClickable(onClick = { onOpen(file) }, onLongClick = { menu = true }).padding(vertical = 6.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    Box(Modifier.size(width = 40.dp, height = 46.dp).clip(RoundedCornerShape(9.dp)).background(Brand.lime), contentAlignment = Alignment.Center) {
                        Text(file.name.substringAfterLast('.', "").uppercase().take(4), color = Brand.ink, fontSize = 11.sp, fontWeight = FontWeight.ExtraBold)
                    }
                    Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(3.dp)) {
                        Text(file.name, color = Brand.text, fontWeight = FontWeight.SemiBold, fontSize = 14.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                        Text("${byteText(file.size)} · ${relativeTime(file.addedAt)}", color = Brand.muted, fontSize = 12.sp)
                    }
                    CloudBadge(store, file, onImage = false)
                }
                FileMenu(store, file, menu) { menu = false }
            }
            if (i < items.size - 1) HorizontalDivider(color = Brand.line)
        }
    }
}

@Composable
private fun DesktopFiles(files: List<com.egoblockchain.egokit.AccountRecord.File>, canSend: Boolean, onSend: (com.egoblockchain.egokit.AccountRecord.File) -> Unit) {
    if (files.isEmpty()) return
    var showAll by remember { mutableStateOf(false) }
    EgoCard {
        SectionLabel("On your Ego Desktop")
        (if (showAll) files else files.take(6)).forEach { file ->
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                Box(Modifier.size(36.dp).clip(RoundedCornerShape(10.dp)).background(ChatColors.sky.copy(alpha = 0.14f)), contentAlignment = Alignment.Center) {
                    Icon(if (file.isPicture) Icons.Filled.Photo else Icons.Filled.Description, null, tint = ChatColors.sky, modifier = Modifier.size(18.dp))
                }
                Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                    Text(file.name.ifEmpty { "File" }, color = Brand.text, fontWeight = FontWeight.SemiBold, fontSize = 14.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    Text(byteText(file.size), color = Brand.muted, fontSize = 12.sp)
                }
                Box(Modifier.alpha(if (canSend) 1f else 0.4f)) {
                    PillButton("Send", Icons.AutoMirrored.Filled.Send) { if (canSend) onSend(file) }
                }
            }
        }
        if (files.size > 6) {
            Text(
                if (showAll) "Show fewer" else "Show all ${files.size}", color = ChatColors.sky, fontWeight = FontWeight.SemiBold, fontSize = 12.sp,
                modifier = Modifier.clickable { showAll = !showAll },
            )
        }
        if (!canSend) Text("Add a contact in Ego Desktop's Messenger to send files from here.", color = Brand.muted, fontSize = 12.sp)
    }
}

@Composable
private fun SendDesktopFileSheet(model: AppModel, file: com.egoblockchain.egokit.AccountRecord.File, onDone: () -> Unit) {
    val sheet = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    val scope = rememberCoroutineScope()
    var problem by remember { mutableStateOf<String?>(null) }
    var busy by remember { mutableStateOf<String?>(null) }
    var sentTo by remember { mutableStateOf<String?>(null) }
    val contacts = model.account.contacts
    ModalBottomSheet(onDismissRequest = onDone, sheetState = sheet, containerColor = Brand.ink) {
        Column(Modifier.fillMaxWidth().padding(horizontal = 20.dp).padding(bottom = 28.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            Text("Send ${file.name.ifEmpty { "file" }}", color = Brand.text, fontSize = 22.sp, fontWeight = FontWeight.ExtraBold, maxLines = 2)
            if (sentTo != null) {
                Text("Sent to $sentTo.", color = Brand.mint, fontWeight = FontWeight.Bold)
                PrimaryButton("Done", onClick = onDone)
                return@Column
            }
            Text("Your Ego Desktop's contacts. The file's key goes sealed to the one you pick.", color = Brand.muted, style = MaterialTheme.typography.bodySmall)
            contacts.forEach { c ->
                val label = c.name.ifEmpty { shortAddress(c.address) }
                Row(
                    Modifier.fillMaxWidth().clip(RoundedCornerShape(14.dp)).background(Brand.card).clickable(enabled = busy == null) {
                        busy = c.address
                        problem = null
                        scope.launch {
                            try {
                                model.account.send(file, c)
                                sentTo = label
                            } catch (e: Exception) {
                                problem = model.message(e)
                            }
                            busy = null
                        }
                    }.padding(14.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    ProfileInitial(label, c.address, 36.dp)
                    Text(label, color = Brand.text, fontWeight = FontWeight.SemiBold, modifier = Modifier.weight(1f))
                    if (busy == c.address) CircularProgressIndicator(Modifier.size(18.dp), color = Brand.lime, strokeWidth = 2.dp)
                }
            }
            problem?.let { ProblemBanner(it) }
        }
    }
}

@Composable
private fun FileDetail(model: AppModel, store: StorageStore, file: LibraryFile, onClose: () -> Unit) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var url by remember(file.cid) { mutableStateOf<File?>(null) }
    var problem by remember(file.cid) { mutableStateOf<String?>(null) }
    var opening by remember(file.cid) { mutableStateOf(false) }
    var confirmDelete by remember { mutableStateOf(false) }
    var renaming by remember { mutableStateOf(false) }
    var newName by remember { mutableStateOf("") }
    var copied by remember { mutableStateOf(false) }
    suspend fun open() {
        opening = true
        problem = null
        try {
            url = store.openedCopy(file)
        } catch (e: Exception) {
            problem = model.message(e)
        }
        opening = false
    }
    LaunchedEffect(file.cid) { open() }
    val thumb = remember(file.thumbnail) { store.thumbnail(file) }
    val full by produceState<android.graphics.Bitmap?>(null, url) {
        val u = url
        value = if (u != null && file.kind == LibraryFile.Kind.PHOTO) withContext(Dispatchers.IO) {
            runCatching { com.egoblockchain.wallet.Thumbnail.photo(u.readBytes(), 1600) }.getOrNull()
        } else null
    }
    val status = when {
        file.state == LibraryFile.State.WAITING -> "On this phone, waiting to upload"
        store.downloads[file.cid] != null -> "Downloading from the Ego network"
        store.onDevice.contains(file.cid) -> "On the Ego network and this phone"
        else -> "On the Ego network"
    }
    Column(Modifier.fillMaxSize()) {
        Row(Modifier.fillMaxWidth().padding(16.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            Box(Modifier.size(34.dp).clip(CircleShape).background(Brand.lime.copy(alpha = 0.14f)), contentAlignment = Alignment.Center) {
                Icon(kindIcon(file.kind), null, tint = Brand.lime, modifier = Modifier.size(16.dp))
            }
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                Text(file.name, color = Brand.text, fontWeight = FontWeight.Bold, fontSize = 17.sp, maxLines = 2, overflow = TextOverflow.Ellipsis)
                Text("${byteText(file.size)} · added ${relativeTime(file.addedAt)}", color = Brand.muted, fontSize = 12.sp)
            }
            Box(Modifier.size(32.dp).clip(CircleShape).background(Brand.raised).clickable(onClick = onClose), contentAlignment = Alignment.Center) {
                Icon(Icons.Filled.Close, "Close", tint = Brand.muted, modifier = Modifier.size(16.dp))
            }
        }
        Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(horizontal = 16.dp), verticalArrangement = Arrangement.spacedBy(14.dp)) {
            Box(
                Modifier.fillMaxWidth().heightIn(min = 140.dp).clip(RoundedCornerShape(22.dp)).background(Brand.raised).clickable {
                    val u = url
                    if (u != null) openFileExternally(context, model, u, file.name) else if (!opening) scope.launch { open() }
                },
                contentAlignment = Alignment.Center,
            ) {
                val shown = full ?: thumb
                if (shown != null) {
                    Image(
                        shown.asImageBitmap(), file.name,
                        contentScale = if (full != null) ContentScale.Fit else ContentScale.Crop,
                        modifier = Modifier.fillMaxWidth().heightIn(max = 420.dp),
                    )
                } else {
                    Column(Modifier.padding(30.dp), horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(10.dp)) {
                        Icon(kindIcon(file.kind), null, tint = Brand.lime, modifier = Modifier.size(36.dp))
                        Text(file.name.substringAfterLast('.', "").uppercase(), color = Brand.muted, fontWeight = FontWeight.Bold, fontSize = 12.sp)
                    }
                }
                val progress = store.downloads[file.cid]
                when {
                    progress != null -> Column(
                        Modifier.clip(RoundedCornerShape(18.dp)).background(Color.Black.copy(alpha = 0.55f)).padding(16.dp),
                        horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        CircularProgressIndicator(progress = { progress.coerceAtLeast(0.03f) }, modifier = Modifier.size(54.dp), color = Brand.lime, strokeWidth = 4.dp, trackColor = Color.White.copy(alpha = 0.2f))
                        Text("Downloading ${(progress * 100).toInt()}%", color = Color.White, fontWeight = FontWeight.Bold, fontSize = 12.sp)
                    }
                    url == null && opening -> CircularProgressIndicator(Modifier.size(28.dp), color = Brand.lime, strokeWidth = 3.dp)
                    url == null -> Row(
                        Modifier.clip(RoundedCornerShape(50)).background(Color.Black.copy(alpha = 0.45f)).padding(horizontal = 14.dp, vertical = 10.dp),
                        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp),
                    ) {
                        Icon(Icons.Filled.CloudDownload, null, tint = Color.White, modifier = Modifier.size(16.dp))
                        Text("Tap to download", color = Color.White, fontWeight = FontWeight.Bold, fontSize = 14.sp)
                    }
                    full == null -> Box(Modifier.clip(CircleShape).background(Color.Black.copy(alpha = 0.45f)).padding(18.dp)) {
                        Icon(if (file.kind == LibraryFile.Kind.VIDEO) Icons.Filled.PlayArrow else Icons.Filled.Visibility, null, tint = Color.White, modifier = Modifier.size(26.dp))
                    }
                }
            }
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                ActionTile("Send", Icons.AutoMirrored.Filled.Send, Brand.lime, enabled = url != null, modifier = Modifier.weight(1f)) {
                    url?.let { sendFileExternally(context, model, it, file.name) }
                }
                ActionTile(if (copied) "Copied" else "Copy link", if (copied) Icons.Filled.Check else Icons.Filled.Link, Brand.mint, enabled = file.state == LibraryFile.State.STORED, modifier = Modifier.weight(1f)) {
                    copyText(context, "Ego link", store.shareLink(file), sensitive = true)
                    copied = true
                }
                ActionTile("Rename", Icons.Filled.Edit, ChatColors.sky, modifier = Modifier.weight(1f)) {
                    newName = file.name
                    renaming = true
                }
                ActionTile("Delete", Icons.Filled.Delete, Brand.danger, modifier = Modifier.weight(1f)) { confirmDelete = true }
            }
            problem?.let { ProblemBanner(it) }
            if (file.state == LibraryFile.State.STORED) {
                EgoCard {
                    SectionLabel("On this phone")
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                            Text("Keep on this phone", color = Brand.text, fontWeight = FontWeight.Bold, fontSize = 14.sp)
                            Text("Opens instantly, even offline. Otherwise it lives on the Ego network and downloads when you open it.", color = Brand.muted, fontSize = 12.sp)
                        }
                        Switch(
                            checked = store.kept.contains(file.cid), onCheckedChange = { store.setKept(file, it) },
                            colors = SwitchDefaults.colors(checkedThumbColor = Brand.ink, checkedTrackColor = Brand.mint),
                        )
                    }
                    if (store.onDevice.contains(file.cid)) {
                        SecondaryButton("Remove download · frees ${byteText(file.size)}") {
                            store.removeDownload(file)
                            url = null
                        }
                    }
                }
            }
            EgoCard {
                SummaryLine("Kind", file.kind.name.lowercase().replaceFirstChar { it.uppercase() })
                SummaryLine("Status", status)
                SummaryLine("Encryption", "AES-256-GCM, ${file.manifest.blocks.size} block${if (file.manifest.blocks.size == 1) "" else "s"}")
                SummaryLine("Network ID", file.cid.take(18) + "…", mono = true)
            }
            NoteCard("An Ego link lets anyone who has it open this file, so send it only to the person it's for.")
            Spacer(Modifier.height(24.dp))
        }
    }
    if (confirmDelete) {
        AlertDialog(
            onDismissRequest = { confirmDelete = false },
            containerColor = Brand.card,
            title = { Text("Delete ${file.name}?", color = Brand.text) },
            text = {
                Text(
                    if (file.state == LibraryFile.State.STORED) "It's removed from this phone and from every Ego node that keeps a copy, and no node will store it again. Copies you already sent to people stay with them."
                    else "It's removed from this phone. It never reached the network.",
                    color = Brand.muted,
                )
            },
            confirmButton = {
                TextButton(onClick = {
                    confirmDelete = false
                    store.delete(file)
                    onClose()
                }) { Text("Delete", color = Brand.danger, fontWeight = FontWeight.Bold) }
            },
            dismissButton = { TextButton(onClick = { confirmDelete = false }) { Text("Cancel", color = Brand.muted) } },
        )
    }
    if (renaming) {
        AlertDialog(
            onDismissRequest = { renaming = false },
            containerColor = Brand.card,
            title = { Text("Rename", color = Brand.text) },
            text = { EgoField(newName, { newName = it }, "Name") },
            confirmButton = {
                TextButton(onClick = {
                    renaming = false
                    store.rename(file, newName)
                }) { Text("Save", color = Brand.lime, fontWeight = FontWeight.Bold) }
            },
            dismissButton = { TextButton(onClick = { renaming = false }) { Text("Cancel", color = Brand.muted) } },
        )
    }
}

@Composable
private fun ActionTile(title: String, icon: ImageVector, tint: Color, modifier: Modifier = Modifier, enabled: Boolean = true, onClick: () -> Unit) {
    Column(
        modifier
            .alpha(if (enabled) 1f else 0.4f)
            .clip(RoundedCornerShape(14.dp))
            .background(Brand.card)
            .border(1.dp, tint.copy(alpha = 0.2f), RoundedCornerShape(14.dp))
            .clickable(enabled = enabled, onClick = onClick)
            .padding(vertical = 9.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        Icon(icon, null, tint = tint, modifier = Modifier.size(18.dp))
        Text(title, color = if (tint == Brand.danger) Brand.danger else Brand.text, fontWeight = FontWeight.SemiBold, fontSize = 11.sp, maxLines = 1)
    }
}

@Composable
private fun OpenLinkSheet(model: AppModel, store: StorageStore, onDone: () -> Unit) {
    val context = LocalContext.current
    val sheet = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    val scope = rememberCoroutineScope()
    var text by remember { mutableStateOf("") }
    var url by remember { mutableStateOf<File?>(null) }
    var problem by remember { mutableStateOf<String?>(null) }
    var opening by remember { mutableStateOf(false) }
    val link = EgoShareLink.parse(text)
    ModalBottomSheet(onDismissRequest = onDone, sheetState = sheet, containerColor = Brand.ink) {
        Column(Modifier.fillMaxWidth().verticalScroll(rememberScrollState()).padding(horizontal = 20.dp).padding(bottom = 28.dp), verticalArrangement = Arrangement.spacedBy(14.dp)) {
            val u = url
            Text(if (u == null) "Open an Ego link" else (link?.name ?: "File"), color = Brand.text, fontSize = 24.sp, fontWeight = FontWeight.ExtraBold)
            if (u != null && link != null) {
                SecondaryButton("View ${link.name}") { openFileExternally(context, model, u, link.name) }
                EgoCard {
                    SummaryLine("Kind", LibraryFile.Kind.of(link.name).name.lowercase().replaceFirstChar { it.uppercase() })
                    SummaryLine("Size", byteText(u.length()))
                    SummaryLine("From", shortAddress(link.from), mono = true)
                }
            } else {
                Text("Paste a link someone copied from Ego Storage to see their file.", color = Brand.muted, style = MaterialTheme.typography.bodySmall)
                EgoField(text, { text = it }, "egoshare1:…", singleLine = false, minLines = 2, mono = true, trailing = {
                    TextButton(onClick = { pasteText(context)?.trim()?.let { text = it } }) { Text("Paste", color = Brand.lime) }
                })
                if (text.isNotEmpty() && link == null) ProblemBanner(StorageError.badShareLink.message ?: "")
            }
            problem?.let { ProblemBanner(it) }
            NoteCard("The file is fetched from Ego Desktop computers and decrypted on this phone with the key inside the link.")
            if (u != null && link != null) {
                PrimaryButton("Save or send") { sendFileExternally(context, model, u, link.name) }
            } else {
                PrimaryButton(if (opening) "Opening…" else "Open", enabled = link != null && !opening) {
                    val l = link ?: return@PrimaryButton
                    opening = true
                    problem = null
                    scope.launch {
                        try {
                            val f = store.openShared(l)
                            url = f
                            openFileExternally(context, model, f, l.name)
                        } catch (e: Exception) {
                            problem = model.message(e)
                        }
                        opening = false
                    }
                }
            }
        }
    }
}
