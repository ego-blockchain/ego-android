package com.egoblockchain.egokit

import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import java.io.ByteArrayOutputStream

@Serializable
data class EoSiteFile(val path: String, val cid: String, val mime: String = "", val size: Long)

@Serializable
data class EoManifest(
    val owner: String,
    val name: String,
    val domain: String,
    val files: List<EoSiteFile>,
    @SerialName("updated_at") val updatedAt: Long,
    val pubkey: String,
    val signature: String,
    @SerialName("dil_pubkey") val dilPubkey: String? = null,
    @SerialName("dil_signature") val dilSignature: String? = null,
) {
    val hasDilithium: Boolean get() = !dilPubkey.isNullOrEmpty() && !dilSignature.isNullOrEmpty()
}

@Serializable
data class EoNameAnswer(
    val name: String,
    val owner: String? = null,
    @SerialName("expires_at") val expiresAt: Long? = null,
    @SerialName("switched_on") val switchedOn: Boolean = false,
    val synced: Boolean = false,
)

@Serializable
data class EoSiteAnswer(val owner: String, val manifest: EoManifest)

@Serializable
data class EoFileChunk(
    val cid: String,
    val size: Long,
    val offset: Long,
    @SerialName("data_b64") val dataB64: String,
    val done: Boolean,
)

sealed class ExplorerTarget {
    data class Eo(val name: String, val path: String) : ExplorerTarget()
    data class Web(val url: String) : ExplorerTarget()
}

object EoSites {
    const val SCHEME = "eo"
    const val MAX_FILES = 5_000
    const val MAX_FILE_BYTES: Long = 50L * 1024 * 1024
    const val SEARCH_URL = "https://www.google.com/search"

    fun name(input: String): String? {
        var s = input.trim().lowercase()
        if (s.endsWith(".eo")) s = s.dropLast(3)
        if (s.length !in 3..63 || s.startsWith("-") || s.endsWith("-")) return null
        if (!s.all { it in 'a'..'z' || it in '0'..'9' || it == '-' }) return null
        return s
    }

    fun cid(data: ByteArray): String = "egocid1" + Hex.encode(Blake2s.hash(data))

    fun signingBytes(m: EoManifest): ByteArray {
        val sb = StringBuilder("ego/site-manifest/v1\n${m.owner}\n${m.name}\n${m.domain}\n${m.updatedAt}\n")
        for (f in m.files) sb.append("${f.path}\t${f.cid}\t${f.mime}\t${f.size}\n")
        return sb.toString().toByteArray()
    }

    private fun validCid(cid: String) = cid.length == 71 && cid.startsWith("egocid1") && cid.drop(7).all { it in '0'..'9' || it in 'a'..'f' || it in 'A'..'F' }

    fun wellFormed(m: EoManifest): Boolean {
        if (m.files.isEmpty() || m.files.size > MAX_FILES) return false
        return m.files.all { f ->
            f.path.startsWith("/") && !f.path.split("/").contains("..") && !f.path.contains("\n") && !f.path.contains("\t") &&
                validCid(f.cid) && f.size in 0..MAX_FILE_BYTES
        }
    }

    fun verify(m: EoManifest, name: String, owner: String): Boolean {
        if (m.name != name || m.owner != owner || !wellFormed(m)) return false
        val pk = Hex.decode(m.pubkey) ?: return false
        val sig = Hex.decode(m.signature) ?: return false
        if (sig.size != 64 || pk.size < 32) return false
        if (EgoAddress.of(pk, EgoNetwork.current) != owner) return false
        return EgoKey.verify(sig, signingBytes(m), pk.copyOfRange(0, 32))
    }

    fun percentDecode(s: String): String {
        if (!s.contains('%')) return s
        val out = ByteArrayOutputStream()
        var i = 0
        val bytes = s.toByteArray()
        while (i < bytes.size) {
            val b = bytes[i]
            if (b == '%'.code.toByte() && i + 2 < bytes.size) {
                val hi = Character.digit(bytes[i + 1].toInt().toChar(), 16)
                val lo = Character.digit(bytes[i + 2].toInt().toChar(), 16)
                if (hi >= 0 && lo >= 0) {
                    out.write(hi * 16 + lo)
                    i += 3
                    continue
                }
            }
            out.write(b.toInt())
            i++
        }
        return runCatching {
            Charsets.UTF_8.newDecoder().decode(java.nio.ByteBuffer.wrap(out.toByteArray())).toString()
        }.getOrDefault(s)
    }

    private const val PATH_ALLOWED = "-._~!$&'()*+,;=:@/"
    private const val QUERY_ALLOWED = "-._~!$&'()*+,;=:@/?"

    private fun encode(s: String, allowed: String): String {
        val sb = StringBuilder()
        for (b in s.toByteArray()) {
            val c = b.toInt() and 0xff
            val ch = c.toChar()
            if (c < 0x80 && (ch.isLetterOrDigit() || allowed.indexOf(ch) >= 0)) sb.append(ch) else sb.append("%" + String.format(java.util.Locale.ROOT, "%02X", c))
        }
        return sb.toString()
    }

    fun lookup(m: EoManifest, raw: String): EoSiteFile? {
        var path = raw.substringBefore('?')
        path = percentDecode(path)
        if (path.isEmpty()) path = "/"
        if (!path.startsWith("/")) path = "/$path"
        if (path.endsWith("/")) path += "index.html"
        m.files.firstOrNull { it.path == path }?.let { return it }
        val last = path.split("/").lastOrNull { it.isNotEmpty() } ?: ""
        if (last.contains(".")) return null
        return m.files.firstOrNull { it.path == "$path/index.html" } ?: m.files.firstOrNull { it.path == "/index.html" }
    }

    private val known = mapOf(
        "html" to "text/html", "htm" to "text/html", "css" to "text/css", "js" to "application/javascript", "mjs" to "application/javascript",
        "json" to "application/json", "png" to "image/png", "jpg" to "image/jpeg", "jpeg" to "image/jpeg", "gif" to "image/gif",
        "svg" to "image/svg+xml", "webp" to "image/webp", "ico" to "image/x-icon", "txt" to "text/plain", "xml" to "application/xml",
        "woff" to "font/woff", "woff2" to "font/woff2", "ttf" to "font/ttf", "pdf" to "application/pdf", "mp4" to "video/mp4",
        "webm" to "video/webm", "mp3" to "audio/mpeg", "wav" to "audio/wav", "wasm" to "application/wasm",
    )

    fun mime(file: EoSiteFile): String {
        if (file.mime.isNotEmpty() && file.mime.all { it.code < 0x80 }) return file.mime
        val ext = file.path.substringAfterLast('.', "").lowercase()
        return known[ext] ?: "application/octet-stream"
    }

    private fun parts(path: String): Pair<String, String?> {
        var raw = if (path.startsWith("/")) path else "/$path"
        raw = raw.substringBefore('#')
        var query: String? = null
        val q = raw.indexOf('?')
        if (q >= 0) {
            query = raw.substring(q + 1)
            raw = raw.substring(0, q)
        }
        return encode(percentDecode(raw), PATH_ALLOWED) to query?.takeIf { it.isNotEmpty() }?.let { encode(percentDecode(it), QUERY_ALLOWED) }
    }

    fun url(name: String, path: String = "/"): String {
        val (p, q) = parts(path)
        return "$SCHEME://$name$p" + (q?.let { "?$it" } ?: "")
    }

    fun webUrl(name: String, path: String = "/"): String {
        val (p, q) = parts(path)
        return "https://$name.eo$p" + (q?.let { "?$it" } ?: "")
    }

    fun siteOf(url: String?): String? {
        val u = url ?: return null
        val lower = u.lowercase()
        val rest = when {
            lower.startsWith("https://") -> u.substring(8)
            lower.startsWith("$SCHEME://") -> u.substring(SCHEME.length + 3)
            else -> return null
        }
        val host = rest.takeWhile { it != '/' && it != '?' && it != '#' }.lowercase()
        if (lower.startsWith("https://")) {
            if (!host.endsWith(".eo")) return null
            return name(host)
        }
        return name(host)
    }

    fun pathOf(url: String): String {
        val rest = url.substringAfter("://")
        val i = rest.indexOfFirst { it == '/' || it == '?' || it == '#' }
        if (i < 0) return "/"
        val tail = rest.substring(i).substringBefore('#')
        return if (tail.startsWith("/")) tail else "/$tail"
    }

    fun search(text: String): String = "$SEARCH_URL?q=" + encode(text, "")

    fun target(input: String): ExplorerTarget? {
        val t = input.trim()
        if (t.isEmpty()) return null
        val lower = t.lowercase()
        if (lower.startsWith("eo://")) {
            val rest = t.substring(5)
            val host = rest.takeWhile { it != '/' && it != '?' && it != '#' }
            val n = name(host)
            if (n != null) {
                val p = rest.substring(host.length).substringBefore('?').substringBefore('#')
                return ExplorerTarget.Eo(n, p.ifEmpty { "/" })
            }
        }
        if (lower.startsWith("http://") || lower.startsWith("https://")) {
            val uri = runCatching { java.net.URI(t) }.getOrNull()
            val host = uri?.host?.lowercase() ?: return ExplorerTarget.Web(search(t))
            if (host.endsWith(".eo")) {
                val n = name(host)
                if (n != null) return ExplorerTarget.Eo(n, uri.rawPath.ifEmpty { "/" })
            }
            return ExplorerTarget.Web("https" + t.substring(t.indexOf("://")))
        }
        if (t.none { it.isWhitespace() }) {
            val host = t.takeWhile { it != '/' && it != '?' && it != '#' }
            val bare = host.substringBefore(':').lowercase()
            val rest = t.substring(host.length)
            if (bare.endsWith(".eo")) {
                val n = name(bare)
                if (n != null) return ExplorerTarget.Eo(n, if (rest.isEmpty()) "/" else if (rest.startsWith("/")) rest else "/$rest")
            }
            val dot = bare.lastIndexOf('.')
            if (dot >= 0) {
                val tld = bare.substring(dot + 1)
                if (tld.length in 2..63 && tld.all { it in 'a'..'z' } && runCatching { java.net.URI("https://$t") }.isSuccess) {
                    return ExplorerTarget.Web("https://$t")
                }
            }
        }
        return ExplorerTarget.Web(search(t))
    }

    fun display(url: String?): String {
        val u = url ?: return ""
        if (u.isEmpty() || u == "about:blank") return ""
        val site = siteOf(u)
        if (site != null) {
            val path = pathOf(u)
            return if (path == "/" || path.isEmpty()) "$site.eo" else "$site.eo$path"
        }
        val uri = runCatching { java.net.URI(u) }.getOrNull()
        if (uri != null && (uri.rawPath.isNullOrEmpty() || uri.rawPath == "/") && uri.rawQuery == null && u.endsWith("/")) return u.dropLast(1)
        return u
    }
}

suspend fun GatewayClient.eoName(name: String): EoNameAnswer =
    call("eo.name", buildJsonObject { put("name", name) }, EoNameAnswer.serializer())

suspend fun GatewayClient.eoSite(name: String): EoSiteAnswer =
    call("eo.site", buildJsonObject { put("name", name) }, EoSiteAnswer.serializer())

suspend fun GatewayClient.eoFile(name: String, cid: String, offset: Long): EoFileChunk =
    call("eo.file", buildJsonObject {
        put("name", name)
        put("cid", cid)
        put("offset", offset)
    }, EoFileChunk.serializer())

