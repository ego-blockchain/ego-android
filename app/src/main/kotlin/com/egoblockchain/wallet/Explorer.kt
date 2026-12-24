package com.egoblockchain.wallet

import android.annotation.SuppressLint
import android.content.Context
import android.content.MutableContextWrapper
import android.content.Intent
import android.graphics.Bitmap
import android.net.Uri
import android.os.Handler
import android.os.Looper
import android.os.Message
import android.webkit.WebChromeClient
import android.webkit.WebResourceError
import android.webkit.WebResourceRequest
import android.webkit.WebResourceResponse
import android.webkit.WebSettings
import android.webkit.WebView
import android.webkit.WebViewClient
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.core.view.drawToBitmap
import androidx.webkit.JavaScriptReplyProxy
import androidx.webkit.WebViewCompat
import androidx.webkit.WebViewFeature
import com.egoblockchain.egokit.ContractArgs
import com.egoblockchain.egokit.ContractCalls
import com.egoblockchain.egokit.EoManifest
import com.egoblockchain.egokit.EoSiteFile
import com.egoblockchain.egokit.EoSites
import com.egoblockchain.egokit.ExplorerTarget
import com.egoblockchain.egokit.GatewayClient
import com.egoblockchain.egokit.SiteRateLimit
import com.egoblockchain.egokit.Transactions
import com.egoblockchain.egokit.contractActivity
import com.egoblockchain.egokit.contractCall
import com.egoblockchain.egokit.contractQuery
import com.egoblockchain.egokit.contractState
import com.egoblockchain.egokit.egoJson
import com.egoblockchain.egokit.eoFile
import com.egoblockchain.egokit.eoName
import com.egoblockchain.egokit.eoSite
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.put
import java.io.ByteArrayInputStream
import java.io.File
import java.util.Base64
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap

class EoProblem(message: String) : Exception(message) {
    companion object {
        val offline get() = EoProblem("This phone can't reach an Ego Desktop gateway right now.")
        val switchedOff get() = EoProblem("The gateway's Ego Desktop doesn't open .eo sites yet. It needs an update.")
        fun noOwner(name: String) = EoProblem("Nobody owns $name.eo on the Ego chain right now.")
        fun disagree(name: String) = EoProblem("Two gateways disagree about who owns $name.eo, so it isn't shown.")
        fun unverified(name: String) = EoProblem("$name.eo came back without a valid owner signature, so it isn't shown.")
    }
}

data class EoSiteInfo(val name: String, val owner: String, val checkedBy: Int, val quantumSigned: Boolean, val fileCount: Int)

class EoSiteLoader(private val dir: File) {
    private class Held(val manifest: EoManifest, val info: EoSiteInfo, val at: Long)

    private val held = ConcurrentHashMap<String, Held>()
    private val locks = ConcurrentHashMap<String, Mutex>()
    private val maxCacheBytes = 200L * 1024 * 1024
    private val maxAgeMs = 14L * 86_400_000
    private val freshMs = 600_000L

    private fun slow(c: GatewayClient) = GatewayClient(c.gateway, 30)

    fun forget(name: String) {
        held.remove(name)
    }

    suspend fun site(name: String, gateways: List<GatewayClient>): Pair<EoManifest, EoSiteInfo> {
        held[name]?.takeIf { System.currentTimeMillis() - it.at < freshMs }?.let { return it.manifest to it.info }
        return locks.getOrPut(name) { Mutex() }.withLock {
            held[name]?.takeIf { System.currentTimeMillis() - it.at < freshMs }?.let { return@withLock it.manifest to it.info }
            load(name, gateways)
        }
    }

    private suspend fun load(name: String, gateways: List<GatewayClient>): Pair<EoManifest, EoSiteInfo> {
        if (gateways.isEmpty()) throw EoProblem.offline
        val owners = mutableListOf<String?>()
        var last: Exception = EoProblem.offline
        for (c in gateways.take(4)) {
            if (owners.size >= 2) break
            try {
                val answer = c.eoName(name)
                if (!answer.switchedOn) throw EoProblem.switchedOff
                owners.add(answer.owner)
            } catch (e: EoProblem) {
                throw e
            } catch (e: Exception) {
                last = e
            }
        }
        if (owners.isEmpty()) throw last
        val owner = owners[0] ?: throw EoProblem.noOwner(name)
        if (owners.size > 1 && owners[1] != owner) throw EoProblem.disagree(name)
        for (c in gateways.take(4)) {
            try {
                val answer = slow(c).eoSite(name)
                if (answer.owner != owner || !EoSites.verify(answer.manifest, name, owner)) {
                    last = EoProblem.unverified(name)
                    continue
                }
                val info = EoSiteInfo(name, owner, owners.size, answer.manifest.hasDilithium, answer.manifest.files.size)
                held[name] = Held(answer.manifest, info, System.currentTimeMillis())
                return answer.manifest to info
            } catch (e: Exception) {
                last = e
            }
        }
        throw last
    }

    suspend fun file(name: String, f: EoSiteFile, gateways: List<GatewayClient>): ByteArray {
        dir.mkdirs()
        val path = File(dir, f.cid)
        withContext(Dispatchers.IO) {
            runCatching { path.readBytes() }.getOrNull()?.takeIf { it.size.toLong() == f.size && EoSites.cid(it) == f.cid }
        }?.let {
            path.setLastModified(System.currentTimeMillis())
            return it
        }
        var last: Exception = EoProblem.offline
        for (c in gateways.take(4)) {
            try {
                val client = slow(c)
                val out = java.io.ByteArrayOutputStream()
                var offset = 0L
                while (true) {
                    val chunk = client.eoFile(name, f.cid, offset)
                    val bytes = runCatching { Base64.getDecoder().decode(chunk.dataB64) }.getOrNull()
                    if (chunk.offset != offset || bytes == null) throw EoProblem.unverified(name)
                    out.write(bytes)
                    offset += bytes.size
                    if (chunk.done || bytes.isEmpty() || out.size() > EoSites.MAX_FILE_BYTES) break
                }
                val data = out.toByteArray()
                if (data.size.toLong() != f.size || EoSites.cid(data) != f.cid) {
                    last = EoProblem.unverified(name)
                    continue
                }
                withContext(Dispatchers.IO) {
                    runCatching {
                        val tmp = File(dir, f.cid + "." + UUID.randomUUID() + ".tmp")
                        tmp.writeBytes(data)
                        if (!tmp.renameTo(path)) tmp.delete()
                    }
                    prune()
                }
                return data
            } catch (e: Exception) {
                last = e
            }
        }
        throw last
    }

    private fun prune() {
        val items = dir.listFiles()?.filter { it.isFile } ?: return
        val now = System.currentTimeMillis()
        var total = 0L
        for (f in items.sortedByDescending { it.lastModified() }) {
            total += f.length()
            if (now - f.lastModified() > maxAgeMs || total > maxCacheBytes) f.delete()
        }
    }
}

sealed class ExplorerSecurity {
    object Checking : ExplorerSecurity()
    data class Eo(val info: EoSiteInfo) : ExplorerSecurity()
    data class Secure(val host: String) : ExplorerSecurity()

    val label: String
        get() = when (this) {
            Checking -> "Checking"
            is Eo -> if (info.checkedBy > 1) "Verified" else "Checked once"
            is Secure -> "Secure"
        }

    val title: String
        get() = when (this) {
            Checking -> "Checking this site"
            is Eo -> "${info.name}.eo, verified on this phone"
            is Secure -> host
        }

    val lines: List<String>
        get() = when (this) {
            Checking -> listOf("Checking who owns this site and its signature…")
            is Eo -> listOf(
                "It comes from the Ego computers that keep it, through Ego Desktop gateways, not from a web server.",
                if (info.checkedBy > 1) "Two gateways agree that ${short(info.owner)} owns ${info.name}.eo on the Ego chain."
                else "Only one gateway could be asked who owns ${info.name}.eo.",
                "This phone checked the owner's Ed25519 signature on the file list, and every file's fingerprint (BLAKE2s) before showing it.",
                if (info.quantumSigned) "The file list also carries the owner's Dilithium (post-quantum) signature, which the Ego Desktop gateway checked."
                else "The file list has no post-quantum signature yet. It gets one when the owner updates Ego Desktop.",
                "The link to the gateway is encrypted and pinned to its certificate.",
            )
            is Secure -> listOf("The connection to $host is encrypted with HTTPS (TLS).", "Its certificate was checked, so this really is $host.")
        }

    companion object {
        fun short(a: String) = if (a.length > 20) "${a.take(12)}…${a.takeLast(6)}" else a
    }
}

data class EoSendDetails(val function: String, val args: ContractArgs, val contract: String, val own: Boolean, val fee: Long, val balance: Long?)

data class EoApproval(
    val site: String,
    val address: String,
    val security: ExplorerSecurity?,
    val send: EoSendDetails?,
    val page: Int,
    val id: String = UUID.randomUUID().toString(),
)

data class JsDialog(val message: String, val confirm: Boolean, val done: (Boolean) -> Unit)

class ExplorerPage(private val tabs: ExplorerTabs, val id: String = UUID.randomUUID().toString()) {
    private val model get() = tabs.model
    private val main = Handler(Looper.getMainLooper())
    val context = MutableContextWrapper(tabs.app)
    var address by mutableStateOf("")
    var title by mutableStateOf("")
    var thumb by mutableStateOf<Bitmap?>(null)
    var shownUrl by mutableStateOf<String?>(null)
        private set
    var canGoBack by mutableStateOf(false)
        private set
    var canGoForward by mutableStateOf(false)
        private set
    var progress by mutableStateOf(0f)
        private set
    var loading by mutableStateOf(false)
        private set
    var site by mutableStateOf<EoSiteInfo?>(null)
        private set
    var problem by mutableStateOf<String?>(null)
    var approval by mutableStateOf<EoApproval?>(null)
        private set
    var status by mutableStateOf<String?>(null)
    var notice by mutableStateOf<String?>(null)
        private set
    var showSecurity by mutableStateOf(false)
    var dialog by mutableStateOf<JsDialog?>(null)
        private set
    var focusOnShow = false
    var visible = false
    var page by mutableIntStateOf(0)
        private set
    private var waiting: CompletableDeferred<Boolean>? = null
    private val bridge = EoBridge(this, tabs)

    @SuppressLint("SetJavaScriptEnabled")
    val webView: WebView = WebView(context).apply {
        setBackgroundColor(android.graphics.Color.rgb(5, 7, 12))
        settings.javaScriptEnabled = true
        settings.domStorageEnabled = true
        settings.mediaPlaybackRequiresUserGesture = true
        settings.mixedContentMode = WebSettings.MIXED_CONTENT_NEVER_ALLOW
        settings.allowFileAccess = false
        settings.allowContentAccess = false
        settings.setSupportMultipleWindows(true)
        settings.javaScriptCanOpenWindowsAutomatically = false
        webViewClient = Client()
        webChromeClient = Chrome()
        setDownloadListener { url, _, disposition, mime, _ -> download(url, disposition, mime) }
    }

    init {
        bridge.install(webView)
    }

    val security: ExplorerSecurity?
        get() {
            val url = shownUrl ?: return null
            if (EoSites.siteOf(url) != null) return site?.let { ExplorerSecurity.Eo(it) } ?: ExplorerSecurity.Checking
            if (!url.startsWith("https://")) return null
            return ExplorerSecurity.Secure(Uri.parse(url).host ?: return null)
        }

    val isEo: Boolean get() = EoSites.siteOf(shownUrl) != null

    val name: String
        get() {
            val t = title.trim()
            if (shownUrl != null && t.isNotEmpty()) return t
            return if (shownUrl == null) "New tab" else EoSites.display(shownUrl)
        }

    fun canPrompt(page: Int): Boolean = visible && page == this.page && approval == null && !showSecurity && dialog == null && isEo

    suspend fun ask(request: EoApproval): Boolean {
        if (!canPrompt(request.page) || waiting != null) return false
        val done = CompletableDeferred<Boolean>()
        waiting = done
        approval = request
        val answer = withTimeoutOrNull(PROMPT_MS) { done.await() }
        if (answer == null) answer(false)
        return answer == true
    }

    fun answer(ok: Boolean) {
        val w = waiting
        waiting = null
        approval = null
        w?.complete(ok)
    }

    fun hidden() {
        visible = false
        answer(false)
    }

    fun go(input: String) {
        val target = EoSites.target(input) ?: return
        problem = null
        when (target) {
            is ExplorerTarget.Eo -> {
                site = null
                webView.loadUrl(EoSites.webUrl(target.name, target.path))
            }
            is ExplorerTarget.Web -> webView.loadUrl(target.url)
        }
        shownUrl = webView.url ?: shownUrl
    }

    fun reload() {
        val url = webView.url
        if (url == null || url == "about:blank") {
            go(address)
            return
        }
        EoSites.siteOf(url)?.let { tabs.loader.forget(it) }
        webView.reload()
    }

    fun stop() = webView.stopLoading()

    fun home() {
        webView.stopLoading()
        webView.loadUrl("about:blank")
        shownUrl = null
        address = ""
        site = null
        problem = null
    }

    fun snapshot() {
        if (shownUrl == null) {
            thumb = null
            return
        }
        if (webView.width <= 0 || webView.height <= 0 || webView.parent == null) return
        runCatching {
            val full = webView.drawToBitmap()
            val ratio = 360f / full.width
            thumb = Bitmap.createScaledBitmap(full, 360, (full.height * ratio).toInt().coerceAtLeast(1), true)
        }
    }

    fun close() {
        hidden()
        webView.stopLoading()
        webView.loadUrl("about:blank")
        webView.destroy()
    }

    fun show(text: String) {
        notice = text
        main.postDelayed({ if (notice == text) notice = null }, 4000)
    }

    private fun sync() {
        val url = webView.url
        shownUrl = if (url == null || url == "about:blank") null else url
        address = EoSites.display(shownUrl)
        canGoBack = webView.canGoBack()
        canGoForward = webView.canGoForward()
        title = if (shownUrl == null) "" else webView.title ?: ""
        if (!isEo) site = null
    }

    private fun open(url: String) {
        tabs.add(url)
    }

    private fun download(url: String, disposition: String?, mime: String?) {
        if (EoSites.siteOf(url) != null) {
            model.launch {
                try {
                    val siteName = EoSites.siteOf(url) ?: return@launch
                    val gateways = model.gatewayCandidates()
                    val (manifest, _) = tabs.loader.site(siteName, gateways)
                    val file = EoSites.lookup(manifest, EoSites.pathOf(url)) ?: throw EoProblem("That file is not part of $siteName.eo.")
                    val data = tabs.loader.file(siteName, file, gateways)
                    val raw = android.webkit.URLUtil.guessFileName(url, disposition, mime)
                    val out = File(File(tabs.app.cacheDir, "SharedFiles/eo-" + UUID.randomUUID()), safeFileName(raw))
                    withContext(Dispatchers.IO) {
                        out.parentFile?.mkdirs()
                        out.writeBytes(data)
                    }
                    tabs.shareFile = out
                } catch (e: Exception) {
                    show("The download didn't finish: ${e.message}")
                }
            }
            return
        }
        externally(Uri.parse(url))
    }

    private fun externally(uri: Uri) {
        model.stepOut()
        runCatching {
            webView.context.startActivity(Intent(Intent.ACTION_VIEW, uri).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
        }.onFailure { show("No app on this phone opens that link.") }
    }

    private fun serve(request: WebResourceRequest): WebResourceResponse? {
        val url = request.url.toString()
        val name = EoSites.siteOf(url) ?: return null
        if (request.method != "GET") return answer(405, "text/html", htmlPage("Not allowed", "Only GET works on .eo sites."))
        val raw = request.url.encodedPath ?: "/"
        val isPage = request.isForMainFrame
        return runBlocking(Dispatchers.IO) {
            try {
                val gateways = model.gatewayCandidates()
                val (manifest, info) = tabs.loader.site(name, gateways)
                if (isPage) main.post { site = info }
                val file = EoSites.lookup(manifest, raw) ?: return@runBlocking answer(404, "text/html", htmlPage("Not found", "$raw is not part of $name.eo."))
                val data = tabs.loader.file(name, file, gateways)
                answer(200, EoSites.mime(file), data)
            } catch (e: Exception) {
                if (isPage) main.post { site = null }
                answer(502, "text/html", htmlPage("$name.eo", e.message ?: "It couldn't be opened."))
            }
        }
    }

    private fun answer(status: Int, mime: String, body: ByteArray): WebResourceResponse {
        val type = mime.substringBefore(';').trim()
        val charset = if (type.startsWith("text/") || type == "application/javascript" || type == "application/json") "utf-8" else null
        val reason = when (status) {
            200 -> "OK"
            404 -> "Not Found"
            405 -> "Method Not Allowed"
            else -> "Bad Gateway"
        }
        return WebResourceResponse(
            type, charset, status, reason,
            mapOf("X-Content-Type-Options" to "nosniff", "Cache-Control" to "no-cache", "Content-Length" to body.size.toString()),
            ByteArrayInputStream(body),
        )
    }

    private inner class Client : WebViewClient() {
        override fun shouldInterceptRequest(view: WebView, request: WebResourceRequest): WebResourceResponse? = serve(request)

        override fun shouldOverrideUrlLoading(view: WebView, request: WebResourceRequest): Boolean {
            val url = request.url
            val scheme = url.scheme?.lowercase() ?: return true
            return when (scheme) {
                "https", "about", "blob", "data" -> false
                EoSites.SCHEME -> {
                    val n = EoSites.name(url.host ?: "") ?: return true
                    view.loadUrl(EoSites.webUrl(n, url.encodedPath ?: "/"))
                    true
                }
                "http" -> {
                    val host = url.host?.lowercase() ?: ""
                    val n = if (host.endsWith(".eo")) EoSites.name(host) else null
                    if (n != null) view.loadUrl(EoSites.webUrl(n, url.encodedPath ?: "/"))
                    else view.loadUrl(url.buildUpon().scheme("https").build().toString())
                    true
                }
                else -> {
                    externally(url)
                    true
                }
            }
        }

        override fun onPageStarted(view: WebView, url: String?, favicon: Bitmap?) {
            page += 1
            answer(false)
            problem = null
            loading = true
            sync()
        }

        override fun onPageFinished(view: WebView, url: String?) {
            loading = false
            sync()
        }

        override fun doUpdateVisitedHistory(view: WebView, url: String?, isReload: Boolean) {
            sync()
        }

        override fun onReceivedError(view: WebView, request: WebResourceRequest, error: WebResourceError) {
            if (request.isForMainFrame) {
                problem = error.description?.toString()
                sync()
            }
        }
    }

    private inner class Chrome : WebChromeClient() {
        override fun onProgressChanged(view: WebView, newProgress: Int) {
            progress = newProgress / 100f
            loading = newProgress < 100
        }

        override fun onReceivedTitle(view: WebView, t: String?) {
            sync()
        }

        override fun onJsAlert(view: WebView, url: String?, message: String?, result: android.webkit.JsResult): Boolean {
            dialog = JsDialog(message ?: "", false) { result.confirm(); dialog = null }
            return true
        }

        override fun onJsConfirm(view: WebView, url: String?, message: String?, result: android.webkit.JsResult): Boolean {
            dialog = JsDialog(message ?: "", true) { ok ->
                if (ok) result.confirm() else result.cancel()
                dialog = null
            }
            return true
        }

        override fun onCreateWindow(view: WebView, isDialog: Boolean, isUserGesture: Boolean, resultMsg: Message?): Boolean {
            if (!isUserGesture) return false
            val href = view.hitTestResult.extra
            if (href != null) {
                open(href)
                return false
            }
            val fresh = tabs.add(null, select = true)
            val transport = resultMsg?.obj as? WebView.WebViewTransport ?: return false
            transport.webView = fresh.webView
            resultMsg.sendToTarget()
            return true
        }
    }

    companion object {
        const val PROMPT_MS = 300_000L

        fun htmlPage(title: String, text: String): ByteArray {
            fun esc(s: String) = s.replace("&", "&amp;").replace("<", "&lt;").replace(">", "&gt;").replace("\"", "&quot;")
            return ("<!doctype html><meta charset=\"utf-8\"><meta name=\"viewport\" content=\"width=device-width,initial-scale=1\"><title>${esc(title)}</title>" +
                "<body style=\"margin:0;min-height:100vh;display:flex;align-items:center;justify-content:center;background:#05070c;color:#f5f8fc;font:16px system-ui,sans-serif\">" +
                "<div style=\"max-width:420px;padding:28px;text-align:center\"><h2 style=\"margin:0 0 10px\">${esc(title)}</h2><p style=\"color:#9aa6ba;line-height:1.5\">${esc(text)}</p></div></body>").toByteArray()
        }

        fun safeFileName(raw: String): String {
            val last = raw.substringAfterLast('/').substringAfterLast('\\')
            val cleaned = last.filter { it != ':' && it != '\u0000' && !it.isISOControl() }.trim()
            val name = if (cleaned.startsWith(".") || cleaned.isEmpty()) "download$cleaned" else cleaned
            return name.takeLast(120)
        }
    }
}

class ExplorerTabs(val model: AppModel) {
    val app: Context = model.getApplication<android.app.Application>()
    val loader = EoSiteLoader(File(app.cacheDir, "eo-files"))
    var all by mutableStateOf<List<ExplorerPage>>(emptyList())
        private set
    var currentId by mutableStateOf("")
        private set
    var shareFile by mutableStateOf<File?>(null)

    init {
        val first = ExplorerPage(this)
        all = listOf(first)
        currentId = first.id
    }

    val current: ExplorerPage
        get() = all.firstOrNull { it.id == currentId } ?: all[0]

    fun add(url: String? = null, select: Boolean = true): ExplorerPage {
        val tab = ExplorerPage(this)
        if (url != null) tab.webView.loadUrl(url) else tab.focusOnShow = true
        val previous = current
        previous.snapshot()
        val i = all.indexOfFirst { it.id == previous.id }
        all = if (i >= 0) all.toMutableList().apply { add(i + 1, tab) } else all + tab
        if (select) currentId = tab.id
        return tab
    }

    fun select(tab: ExplorerPage) {
        if (all.any { it.id == tab.id }) currentId = tab.id
    }

    fun close(tab: ExplorerPage) {
        val i = all.indexOfFirst { it.id == tab.id }
        if (i < 0) return
        tab.close()
        all = all.filter { it.id != tab.id }
        if (all.isEmpty()) {
            val fresh = ExplorerPage(this)
            all = listOf(fresh)
            currentId = fresh.id
        } else if (tab.id == currentId) {
            currentId = all[minOf(i, all.size - 1)].id
        }
    }

    fun closeAll() {
        all.forEach { it.close() }
        val fresh = ExplorerPage(this)
        all = listOf(fresh)
        currentId = fresh.id
    }
}

object EoConsent {
    private fun prefs(context: Context) = context.getSharedPreferences("ego.eo", Context.MODE_PRIVATE)
    private fun key(address: String) = "shared.$address"

    fun allowed(context: Context, site: String, address: String) = prefs(context).getStringSet(key(address), emptySet())!!.contains(site)

    fun allow(context: Context, site: String, address: String) {
        val p = prefs(context)
        val list = p.getStringSet(key(address), emptySet())!!.toMutableSet()
        if (list.add(site)) p.edit().putStringSet(key(address), list).apply()
    }
}

class EoBridge(private val page: ExplorerPage, private val tabs: ExplorerTabs) {
    private val prompts = SiteRateLimit(10, 60)
    private val reads = SiteRateLimit(120, 60)
    private var busy = false
    private val sentFrom = mutableSetOf<String>()

    fun install(webView: WebView) {
        if (WebViewFeature.isFeatureSupported(WebViewFeature.WEB_MESSAGE_LISTENER)) {
            WebViewCompat.addWebMessageListener(webView, HANDLER, setOf("*")) { view, message, origin, isMainFrame, reply ->
                receive(view, message.data ?: return@addWebMessageListener, origin, isMainFrame, reply)
            }
        }
        if (WebViewFeature.isFeatureSupported(WebViewFeature.DOCUMENT_START_SCRIPT)) {
            WebViewCompat.addDocumentStartJavaScript(webView, SOURCE, setOf("*"))
        }
    }

    private fun receive(view: WebView, data: String, origin: Uri, isMainFrame: Boolean, reply: JavaScriptReplyProxy) {
        val body = runCatching { egoJson.parseToJsonElement(data).jsonObject }.getOrNull() ?: return
        val id = (body["id"] as? JsonPrimitive)?.intOrNull ?: return
        tabs.model.launch {
            val out = try {
                buildJsonObject {
                    put("id", id)
                    put("value", handle(view, body, origin, isMainFrame))
                }
            } catch (e: Exception) {
                buildJsonObject {
                    put("id", id)
                    put("error", e.message ?: "The call failed.")
                }
            }
            runCatching { reply.postMessage(out.toString()) }
        }
    }

    private fun problem(text: String) = EoProblem(text)

    private suspend fun handle(view: WebView, body: JsonObject, origin: Uri, isMainFrame: Boolean): JsonElement {
        if (view !== page.webView) throw problem("This page is closed.")
        val site = EoSites.siteOf(page.webView.url)
        val originHost = origin.host?.lowercase() ?: ""
        if (!isMainFrame || site == null || origin.scheme != "https" || originHost != "$site.eo") {
            throw problem("window.ego works on .eo sites only.")
        }
        val op = (body["op"] as? JsonPrimitive)?.contentOrNull ?: throw problem("Unknown ego call.")
        val pageNumber = page.page
        return when (op) {
            "app" -> {
                limitRead(site)
                val contract = runCatching { siteContract(site) }.getOrNull()
                buildJsonObject {
                    put("site", "$site.eo")
                    put("contract", contract?.let { JsonPrimitive(it) } ?: JsonNull)
                }
            }
            "account" -> JsonPrimitive(account(site, pageNumber))
            "c.read", "c.activity", "c.state" -> {
                limitRead(site)
                val contract = contractFor(site, body.str("contract"))
                read(op, body, contract)
            }
            "c.send" -> send(body, site, pageNumber)
            else -> throw problem("Unknown ego call.")
        }
    }

    private fun JsonObject.str(name: String): String? = (this[name] as? JsonPrimitive)?.takeIf { it.isString }?.content

    private fun limitRead(site: String) {
        if (!reads.allow(site)) throw problem("This site is asking too often. Wait a minute and try again.")
    }

    private fun claimPrompt(site: String, pageNumber: Int) {
        if (busy || page.approval != null) throw problem("This site is already waiting for your answer.")
        if (!page.canPrompt(pageNumber)) throw problem("This page isn't on screen, so it can't ask you anything.")
        if (!prompts.allow(site)) throw problem("This site asked too often. Wait a minute and try again.")
        busy = true
    }

    suspend fun siteContract(site: String): String {
        val gateways = tabs.model.gatewayCandidates()
        val (manifest, _) = tabs.loader.site(site, gateways)
        val file = manifest.files.firstOrNull { it.path == ContractCalls.APP_FILE }
            ?: throw problem("$site.eo has no ego-app.json, so it isn't linked to a contract.")
        val data = tabs.loader.file(site, file, gateways)
        return ContractCalls.appContract(data) ?: throw problem("ego-app.json needs \"contract\" set to the address of a deployed contract.")
    }

    private suspend fun contractFor(site: String, wanted: String?): String {
        val w = (wanted ?: "").trim().lowercase()
        if (w.isEmpty()) return siteContract(site)
        if (!ContractCalls.isContractAddress(w)) throw problem("That is not a contract address.")
        return w
    }

    private fun function(raw: JsonElement?): String {
        val entry = ((raw as? JsonPrimitive)?.contentOrNull ?: "").trim()
        if (entry.isEmpty()) throw problem("Say which function to call.")
        if (!ContractCalls.isFunctionName(entry)) throw com.egoblockchain.egokit.ContractCallError.badFunction
        return entry
    }

    private fun arguments(body: JsonObject): ContractArgs {
        val args = body["args"] as? JsonObject
        return ContractCalls.decode((args?.get("t") as? JsonPrimitive)?.contentOrNull, args?.get("v"))
    }

    private suspend fun read(op: String, body: JsonObject, contract: String): JsonElement {
        val app = tabs.model
        return when (op) {
            "c.read" -> {
                val entry = function(body["entry"])
                val args = arguments(body)
                val caller = app.walletKey?.address ?: ""
                val result = app.perform { it.contractQuery(contract, entry, caller, args.hex) }
                if (!result.success) throw problem(result.error ?: "The read failed.")
                buildJsonObject {
                    put("value", java.lang.Long.toUnsignedString(result.value))
                    put("raw", result.returnHex)
                }
            }
            "c.activity" -> {
                val limit = (body["limit"] as? JsonPrimitive)?.intOrNull ?: 100
                app.perform { it.contractActivity(contract, limit) }
            }
            else -> {
                val key = body.str("key") ?: ""
                val prefix = body.str("prefix") ?: ""
                app.perform { it.contractState(contract, prefix, key) }?.let { JsonPrimitive(it) } ?: JsonNull
            }
        }
    }

    private suspend fun account(site: String, pageNumber: Int): String {
        val address = tabs.model.walletKey?.address ?: throw problem("Open a wallet first.")
        if (EoConsent.allowed(tabs.app, site, address) || sentFrom.contains(site)) return address
        claimPrompt(site, pageNumber)
        try {
            val ok = page.ask(EoApproval(site, address, page.security, null, pageNumber))
            if (!ok) throw problem("You didn't share your address with this site.")
            EoConsent.allow(tabs.app, site, address)
            return address
        } finally {
            busy = false
        }
    }

    private suspend fun send(body: JsonObject, site: String, pageNumber: Int): JsonElement {
        claimPrompt(site, pageNumber)
        val app = tabs.model
        try {
            val args = arguments(body)
            val entry = function(body["entry"])
            val key = app.walletKey ?: throw problem("Open a wallet first.")
            val address = key.address
            val wanted = (body.str("contract") ?: "").trim()
            val contract = contractFor(site, wanted)
            val own = if (wanted.isEmpty()) true else runCatching { siteContract(site) }.getOrNull() == contract
            val dry = app.perform { it.contractQuery(contract, entry, address, args.hex) }
            if (!dry.success) throw problem("This call would fail, so it was not sent: ${dry.error ?: "unknown error"}")
            val fresh = runCatching { app.perform { it.balance(address) }.uegoc }.getOrNull()
            val details = EoSendDetails(entry, args, contract, own, ContractCalls.FEE, fresh ?: app.state.value.balance)
            if (!page.canPrompt(pageNumber)) throw problem("This page isn't on screen, so it can't ask you anything.")
            val ok = page.ask(EoApproval(site, address, page.security, details, pageNumber))
            if (!ok) throw problem("You declined the transaction.")
            if (!app.codeGate.require(Authenticator.Action.SEND)) throw problem("You declined the transaction.")
            page.status = "Sending $entry()…"
            val info = app.perform { it.nonce(address) }
            val tx = withContext(Dispatchers.Default) { Transactions.contractCall(key, contract, entry, args.hex, info.next) }
            page.status = "Waiting for a second gateway to see it…"
            val (hash, confirmed) = app.submitContractCall(tx)
            sentFrom.add(site)
            return buildJsonObject {
                put("txHash", hash)
                put("status", if (confirmed) "confirmed" else "pending")
            }
        } finally {
            busy = false
            page.status = null
        }
    }

    companion object {
        const val HANDLER = "egoBridge"

        val SOURCE = """
(() => {
  if (location.protocol !== 'https:' || !location.hostname.endsWith('.eo') || window.top !== window || Object.prototype.hasOwnProperty.call(window, 'ego')) return;
  const bridge = window.$HANDLER;
  if (!bridge) return;
  const post = bridge.postMessage.bind(bridge);
  const waiting = new Map();
  let next = 1;
  bridge.onmessage = (event) => {
    let m;
    try { m = JSON.parse(event.data); } catch (e) { return; }
    const w = waiting.get(m.id);
    if (!w) return;
    waiting.delete(m.id);
    if (m.error !== undefined) w.reject(new Error(String(m.error))); else w.resolve(m.value);
  };
  const call = (op, args) => new Promise((resolve, reject) => {
    const id = next++;
    waiting.set(id, { resolve, reject });
    post(JSON.stringify(Object.assign({ id, op }, args)));
  });
  const name = (v, what) => {
    if (typeof v !== 'string' || !v) throw new TypeError(what + ' must be a non-empty string');
    return v;
  };
  const encodeArgs = (a) => {
    if (a === undefined || a === null || a === '') return { t: 'none' };
    if (typeof a === 'string') return { t: 'text', v: a };
    if (typeof a === 'number' || typeof a === 'bigint') return { t: 'u64', v: [String(a)] };
    if (Array.isArray(a)) return { t: 'u64', v: a.map((x) => String(x)) };
    if (typeof a === 'object' && typeof a.hex === 'string') return { t: 'hex', v: a.hex };
    throw new TypeError('Arguments must be text, a number, a list of numbers, or { hex: "…" }');
  };
  const pick = (opts) => (opts && typeof opts.contract === 'string' ? opts.contract : '');
  let appContract = '';
  const api = {
    version: 1,
    get contract() { return appContract; },
    app: () => call('app', {}).then((a) => { if (a && a.contract) appContract = a.contract; return a; }),
    account: () => call('account', {}),
    read: (fn, args, opts) => call('c.read', { entry: name(fn, 'function'), args: encodeArgs(args), contract: pick(opts) }),
    send: (fn, args, opts) => call('c.send', { entry: name(fn, 'function'), args: encodeArgs(args), contract: pick(opts) }),
    activity: (limit, opts) => call('c.activity', { limit: Math.max(1, Math.min(1000, Number(limit) || 100)), contract: pick(opts) }),
    state: (key, prefix, opts) => call('c.state', { key: key || '', prefix: prefix || '', contract: pick(opts) }),
  };
  Object.defineProperty(window, 'ego', { value: Object.freeze(api), writable: false, configurable: false, enumerable: false });
})();
""".trimIndent()
    }
}
