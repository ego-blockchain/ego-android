package com.egoblockchain.egokit

import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import org.bouncycastle.crypto.digests.SHA256Digest
import org.bouncycastle.crypto.generators.HKDFBytesGenerator
import org.bouncycastle.crypto.params.HKDFParameters
import java.io.File
import java.math.BigInteger

object EgoStorage {
    val poolAddress: String get() = EgoNetwork.system("storagefees000000000000000000000000000000")
    val feeSink: String get() = EgoNetwork.system("feesink0000000000000000000000000000000")
    const val EGOC_PLAN_TOLERANCE = 0.5
    const val FREE_BYTES: Long = 5_000_000_000
    const val GRACE_SECONDS: Long = 30 * 86_400
    const val RENEW_WARNING_SECONDS: Long = 10 * 86_400
    const val BLOCK_SIZE = 256 * 1024
    const val MAX_FILE_BYTES = 250 * 1024 * 1024
    const val PRICE_CUT_FROM_HEIGHT: Long = 176_000
    const val BIG_PLANS_FROM_HEIGHT: Long = 109_635

    enum class Billing(val key: String) {
        MONTHLY("monthly"), ANNUAL("annual");

        val seconds: Long get() = if (this == ANNUAL) 365 * 86_400L else 30 * 86_400L

        companion object {
            fun of(key: String): Billing? = entries.firstOrNull { it.key == key }
        }
    }

    data class Price(val monthly: Double, val annual: Double)

    data class Plan(
        val id: String,
        val name: String,
        val gb: Long,
        val monthlyUsd: Double,
        val annualUsd: Double,
        val highlight: Boolean = false,
        val opensAtHeight: Long = 0,
    ) {
        val bytes: Long get() = gb * 1_000_000_000
        fun priceUsd(billing: Billing) = if (billing == Billing.ANNUAL) annualUsd else monthlyUsd
        fun credits(billing: Billing): Long = Math.round(priceUsd(billing) * 100)
        val isFree: Boolean get() = monthlyUsd == 0.0
        fun repriced(price: Price) = copy(monthlyUsd = price.monthly, annualUsd = price.annual)
    }

    data class Listing(val names: Set<String>, val prices: Map<String, Price>)

    private val priceCuts = mapOf(
        "Basic" to Price(0.59, 5.90),
        "Pro" to Price(1.49, 14.90),
        "Max" to Price(3.99, 39.90),
    )

    fun priced(plan: Plan, height: Long): Plan {
        if (height < PRICE_CUT_FROM_HEIGHT) return plan
        val cut = priceCuts[plan.name] ?: return plan
        return plan.repriced(cut)
    }

    private fun knownPrices(plan: Plan): List<Price> = listOf(Price(plan.monthlyUsd, plan.annualUsd)) + listOfNotNull(priceCuts[plan.name])

    fun current(plan: Plan, open: List<Plan>): Plan = open.firstOrNull { it.name == plan.name } ?: plan

    val plans = listOf(
        Plan("free", "Free", 5, 0.0, 0.0),
        Plan("basic", "Basic", 50, 0.79, 7.90),
        Plan("pro", "Pro", 200, 1.99, 19.90, highlight = true),
        Plan("max", "Max", 1024, 4.99, 49.90),
        Plan("ultra", "Ultra", 2048, 7.99, 79.90, opensAtHeight = BIG_PLANS_FROM_HEIGHT),
        Plan("mega", "Mega", 10240, 39.99, 399.90, opensAtHeight = BIG_PLANS_FROM_HEIGHT),
    )

    fun openPlans(listed: Set<String>?, prices: Map<String, Price> = emptyMap()): List<Plan> =
        plans.filter { it.opensAtHeight == 0L || listed?.contains(it.name) == true }.map { plan ->
            val price = prices[plan.name]
            if (price != null && knownPrices(plan).contains(price)) plan.repriced(price) else plan
        }

    data class ListedRow(val name: String, val billing: String?, val priceUsd: Double?)

    fun listing(rows: List<ListedRow>): Listing {
        val monthly = mutableMapOf<String, Double>()
        val annual = mutableMapOf<String, Double>()
        for (row in rows) {
            val usd = row.priceUsd ?: continue
            if (row.billing == Billing.MONTHLY.key) monthly[row.name] = usd
            if (row.billing == Billing.ANNUAL.key) annual[row.name] = usd
        }
        val prices = monthly.mapNotNull { (name, m) -> annual[name]?.let { name to Price(m, it) } }.toMap()
        return Listing(rows.map { it.name }.toSet(), prices)
    }

    fun openPlans(listing: Listing?): List<Plan> = openPlans(listing?.names, listing?.prices ?: emptyMap())

    data class Subscription(val plan: Plan, val billing: Billing, val paidAt: Long, val confirmed: Boolean, val hash: String) {
        val expiresAt: Long get() = paidAt + billing.seconds
        fun active(now: Long) = now < expiresAt
        fun inGrace(now: Long) = !active(now) && now < expiresAt + GRACE_SECONDS
        fun renewsSoon(now: Long) = confirmed && !plan.isFree && active(now) && now >= expiresAt - RENEW_WARNING_SECONDS
        fun renewalShortfall(credits: Long, open: List<Plan> = emptyList()): Long? {
            val cost = current(plan, open).credits(billing)
            return if (credits < cost) cost - credits else null
        }
    }

    fun planMemo(plan: Plan, billing: Billing) = "credits_pay:${plan.credits(billing)}:plan:${plan.name}:${billing.key}"

    fun memo(plan: Plan, billing: Billing) = "Ego Storage ${plan.name} – ${billing.key} (${String.format(java.util.Locale.US, "$%.2f", plan.priceUsd(billing))})"

    private fun paid(name: String, billing: String, height: Long): Pair<Plan, Billing>? {
        val plan = plans.firstOrNull { !it.isFree && it.name == name && height >= it.opensAtHeight } ?: return null
        val b = Billing.of(billing) ?: return null
        return priced(plan, height) to b
    }

    fun planOf(item: HistoryItem, egocPriceMicroUsd: Long?): Pair<Plan, Billing>? {
        val memo = item.memo ?: ""
        val height = item.blockHeight ?: Long.MAX_VALUE
        if (item.txType == "credits_pay" && item.to == feeSink) {
            val parts = memo.split(":")
            if (parts.size != 5 || parts[0] != "credits_pay" || parts[2] != "plan") return null
            val credits = parts[1].toLongOrNull() ?: return null
            val (plan, billing) = paid(parts[3], parts[4], height) ?: return null
            return if (credits >= plan.credits(billing)) plan to billing else null
        }
        if ((item.txType ?: "transfer") == "transfer" && item.to == poolAddress && memo.startsWith("Ego Storage ")) {
            val rest = memo.removePrefix("Ego Storage ")
            val space = rest.indexOf(' ')
            val price = egocPriceMicroUsd ?: return null
            if (space < 0 || price <= 0) return null
            val name = rest.substring(0, space)
            val billing = rest.substring(space).dropWhile { it == ' ' || it == '–' || it == '-' }.takeWhile { it != ' ' }
            val (plan, b) = paid(name, billing, height) ?: return null
            val paidUsd = item.amount.toDouble() / 1e6 * price.toDouble() / 1e6
            return if (paidUsd >= plan.priceUsd(b) * EGOC_PLAN_TOLERANCE) plan to b else null
        }
        return null
    }

    fun subscription(history: List<HistoryItem>, address: String, egocPriceMicroUsd: Long?): Subscription? {
        val found = history.filter { it.from == address }.mapNotNull { item -> planOf(item, egocPriceMicroUsd)?.let { item to it } }
        val (latest, pb) = found.maxByOrNull { it.first.timestamp } ?: return null
        return Subscription(pb.first, pb.second, latest.timestamp, latest.blockHeight != null, latest.hash)
    }

    fun quotaBytes(subscription: Subscription?, now: Long): Long {
        val s = subscription ?: return FREE_BYTES
        if (!s.confirmed || now >= s.expiresAt + GRACE_SECONDS) return FREE_BYTES
        return maxOf(s.plan.bytes, FREE_BYTES)
    }
}

class StorageError(message: String) : Exception(message) {
    companion object {
        val tooLarge get() = StorageError("Files can be up to 250 MB.")
        val empty get() = StorageError("That file is empty.")
        val missingBlock get() = StorageError("Part of this file isn't available yet. Try again shortly.")
        val corrupt get() = StorageError("This file couldn't be decrypted. It may have been changed.")
        val badShareLink get() = StorageError("That isn't an Ego share link.")
    }
}

class StorageBlock(val cid: String, val nonce: ByteArray, val size: Int, val sealed: ByteArray) {
    companion object {
        fun cid(sealed: ByteArray): String = "egoblk1" + Hex.encode(Blake2s.hash(sealed))
    }
}

@Serializable
data class StorageManifest(
    @SerialName("file_name") val fileName: String = "",
    @SerialName("total_size") val totalSize: Long,
    val blocks: List<Entry>,
) {
    @Serializable
    data class Entry(
        @SerialName("block_cid") val blockCid: String,
        @SerialName("nonce_hex") val nonceHex: String,
        val size: Int,
        @SerialName("comm_r") val commR: String = "",
    )

    val data: ByteArray
        get() = JsonObject(
            linkedMapOf(
                "blocks" to JsonArray(blocks.map { e ->
                    JsonObject(linkedMapOf(
                        "block_cid" to JsonPrimitive(e.blockCid),
                        "comm_r" to JsonPrimitive(e.commR),
                        "nonce_hex" to JsonPrimitive(e.nonceHex),
                        "size" to JsonPrimitive(e.size),
                    ))
                }),
                "file_name" to JsonPrimitive(fileName),
                "total_size" to JsonPrimitive(totalSize),
            ),
        ).toString().replace("/", "\\/").toByteArray()

    val cid: String get() = "egomfd1" + Hex.encode(Blake2s.hash(data))
}

class EncryptedFile(val manifest: StorageManifest, val key: ByteArray, val blocks: List<StorageBlock>) {
    val cid: String get() = manifest.cid
}

object FileCrypto {
    fun encrypt(plaintext: ByteArray, onBlock: ((StorageBlock) -> Unit)? = null): EncryptedFile {
        if (plaintext.isEmpty()) throw StorageError.empty
        if (plaintext.size > EgoStorage.MAX_FILE_BYTES) throw StorageError.tooLarge
        val key = SecureBytes.random(32)
        val blocks = mutableListOf<StorageBlock>()
        var offset = 0
        while (offset < plaintext.size) {
            val end = minOf(offset + EgoStorage.BLOCK_SIZE, plaintext.size)
            val chunk = plaintext.copyOfRange(offset, end)
            val nonce = SecureBytes.random(12)
            val sealed = AesGcm.seal(key, nonce, chunk)
            val block = StorageBlock(StorageBlock.cid(sealed), nonce, chunk.size, sealed)
            if (onBlock != null) {
                onBlock(block)
                blocks.add(StorageBlock(block.cid, nonce, chunk.size, ByteArray(0)))
            } else {
                blocks.add(block)
            }
            offset = end
        }
        val manifest = StorageManifest(totalSize = plaintext.size.toLong(), blocks = blocks.map { StorageManifest.Entry(it.cid, Hex.encode(it.nonce), it.size) })
        return EncryptedFile(manifest, key, blocks)
    }

    fun decrypt(manifest: StorageManifest, key: ByteArray, block: (String) -> ByteArray?): ByteArray {
        val out = java.io.ByteArrayOutputStream(manifest.totalSize.toInt().coerceAtLeast(0))
        for (entry in manifest.blocks) {
            val sealed = block(entry.blockCid) ?: throw StorageError.missingBlock
            if (StorageBlock.cid(sealed) != entry.blockCid || sealed.size < 16) throw StorageError.corrupt
            val nonce = Hex.decode(entry.nonceHex) ?: throw StorageError.corrupt
            if (nonce.size != 12) throw StorageError.corrupt
            val plain = AesGcm.open(key, nonce, sealed) ?: throw StorageError.corrupt
            if (plain.size != entry.size) throw StorageError.corrupt
            out.write(plain)
        }
        val bytes = out.toByteArray()
        if (bytes.size.toLong() != manifest.totalSize) throw StorageError.corrupt
        return bytes
    }
}

@Serializable
data class LibraryFile(
    val cid: String,
    val name: String,
    val size: Long,
    val kind: Kind,
    val addedAt: Long,
    val keyHex: String,
    val manifest: StorageManifest,
    val state: State = State.WAITING,
    val thumbnail: String? = null,
) {
    @Serializable
    enum class Kind {
        @SerialName("photo") PHOTO,
        @SerialName("video") VIDEO,
        @SerialName("document") DOCUMENT;

        companion object {
            fun of(name: String): Kind = when (name.substringAfterLast('.', "").lowercase()) {
                "jpg", "jpeg", "png", "heic", "heif", "gif", "webp", "tiff", "bmp", "dng", "raw" -> PHOTO
                "mov", "mp4", "m4v", "avi", "mkv", "webm", "3gp", "hevc" -> VIDEO
                else -> DOCUMENT
            }
        }
    }

    @Serializable
    enum class State {
        @SerialName("waiting") WAITING,
        @SerialName("stored") STORED,
    }

    val key: ByteArray get() = Hex.decode(keyHex) ?: ByteArray(0)

    companion object {
        fun of(file: EncryptedFile, name: String, addedAt: Long = System.currentTimeMillis() / 1000) =
            LibraryFile(file.cid, name, file.manifest.totalSize, Kind.of(name), addedAt, Hex.encode(file.key), file.manifest)
    }
}

class FileLibrary(private val file: File, seed: ByteArray) {
    private val key = indexKey(seed)
    var files: List<LibraryFile> = load()
        private set

    companion object {
        fun indexKey(seed: ByteArray): ByteArray {
            val gen = HKDFBytesGenerator(SHA256Digest())
            gen.init(HKDFParameters(seed, null, "ego/storage-library/v1".toByteArray()))
            val out = ByteArray(32)
            gen.generateBytes(out, 0, 32)
            return out
        }
    }

    private fun load(): List<LibraryFile> = runCatching {
        val data = file.readBytes()
        val plain = AesGcm.open(key, data.copyOfRange(0, 12), data.copyOfRange(12, data.size)) ?: return emptyList()
        egoJson.decodeFromString(kotlinx.serialization.builtins.ListSerializer(LibraryFile.serializer()), String(plain, Charsets.UTF_8))
    }.getOrDefault(emptyList())

    val usedBytes: Long get() = files.sumOf { it.size }

    fun add(entry: LibraryFile) {
        files = listOf(entry) + files.filter { it.cid != entry.cid }
        save()
    }

    fun update(entry: LibraryFile) {
        if (files.none { it.cid == entry.cid }) return
        files = files.map { if (it.cid == entry.cid) entry else it }
        save()
    }

    fun remove(cid: String) {
        files = files.filter { it.cid != cid }
        save()
    }

    private fun save() {
        val plain = egoJson.encodeToString(kotlinx.serialization.builtins.ListSerializer(LibraryFile.serializer()), files).toByteArray()
        val nonce = SecureBytes.random(12)
        val sealed = nonce + AesGcm.seal(key, nonce, plain)
        file.parentFile?.mkdirs()
        val tmp = File(file.parentFile, file.name + ".tmp")
        tmp.writeSynced(sealed)
        if (!tmp.renameTo(file)) {
            file.delete()
            if (!tmp.renameTo(file)) throw StorageError.corrupt
        }
    }
}

object StorageRequest {
    const val BLOCK_DOMAIN = "ego/storage-block/v1"
    const val MANIFEST_DOMAIN = "ego/storage-manifest/v1"
    const val DELETE_DOMAIN = "ego/storage-delete/v1"

    fun signingBytes(domain: String, owner: String, cid: String, ts: Long): ByteArray = "$domain\n$owner\n$cid\n$ts".toByteArray()
}

object EGUSD {
    val burnAddress: String get() = EgoNetwork.system("burncredits00000000000000000000000000000")
    const val MICRO_USD_PER_CREDIT: Long = 10_000
    const val PRICE_TOLERANCE_PERCENT: Long = 25

    fun credits(burningUegoc: Long, priceMicroUsd: Long): Long =
        BigInteger.valueOf(burningUegoc).multiply(BigInteger.valueOf(priceMicroUsd))
            .divide(BigInteger.valueOf(1_000_000L * MICRO_USD_PER_CREDIT)).toLong()

    fun priceMicroUsd(usd: Double): Long = if (!usd.isFinite() || usd <= 0) 0 else (usd * 1_000_000).toLong()

    fun format(credits: Long): String = "$" + (credits / 100) + "." + String.format(java.util.Locale.US, "%02d", credits % 100)

    fun parse(text: String): Long? {
        val trimmed = text.trim().replace("$", "")
        val parts = trimmed.split(".")
        if (parts.size !in 1..2 || !parts.all { p -> p.all { it.isDigit() } }) return null
        val dollars = (parts[0].ifEmpty { "0" }).toLongOrNull() ?: return null
        var cents = 0L
        if (parts.size == 2) {
            val digits = parts[1]
            if (digits.length > 2) return null
            cents = digits.padEnd(2, '0').toLongOrNull() ?: 0
        }
        if (dollars > Long.MAX_VALUE / 100) return null
        val total = dollars * 100 + cents
        return if (total > 0) total else null
    }
}

object StorageRecord {
    const val PIECE_SIZE = 1024
    const val TX_TYPE = "storage_file"

    @Serializable
    data class Record(
        val cid: String,
        @SerialName("comm_d") val commD: String,
        @SerialName("n_real_leaves") val nRealLeaves: Long,
        @SerialName("n_padded_leaves") val nPaddedLeaves: Long,
        val bytes: Long,
    ) {
        companion object {
            fun removal(cid: String) = Record(cid, "", 0, 0, 0)
        }
    }

    fun record(cid: String, next: () -> ByteArray?): Record {
        val leaves = java.io.ByteArrayOutputStream()
        val piece = java.io.ByteArrayOutputStream(PIECE_SIZE)
        var total = 0L
        while (true) {
            val block = next() ?: break
            total += block.size
            var i = 0
            while (i < block.size) {
                val take = minOf(PIECE_SIZE - piece.size(), block.size - i)
                piece.write(block, i, take)
                i += take
                if (piece.size() == PIECE_SIZE) {
                    leaves.write(Blake3.hash(piece.toByteArray()))
                    piece.reset()
                }
            }
        }
        if (piece.size() > 0) leaves.write(Blake3.hash(piece.toByteArray()))
        val (root, real, padded) = root(leaves.toByteArray())
        return Record(cid, Hex.encode(root), real.toLong(), padded.toLong(), total)
    }

    fun record(cid: String, blocks: List<ByteArray>): Record {
        val it = blocks.iterator()
        return record(cid) { if (it.hasNext()) it.next() else null }
    }

    internal fun root(leaves: ByteArray): Triple<ByteArray, Int, Int> {
        val real = maxOf(leaves.size / 32, 1)
        var padded = 1
        while (padded < real) padded = padded shl 1
        val nodes = ByteArray(2 * padded * 32)
        System.arraycopy(leaves, 0, nodes, padded * 32, leaves.size)
        var i = padded - 1
        while (i >= 1) {
            val pair = nodes.copyOfRange(2 * i * 32, (2 * i + 2) * 32)
            System.arraycopy(Blake3.hash(pair), 0, nodes, i * 32, 32)
            i--
        }
        return Triple(nodes.copyOfRange(32, 64), real, padded)
    }

    fun body(record: Record): String = buildJsonObject {
        put("bytes", record.bytes)
        put("cid", record.cid)
        put("comm_d", record.commD)
        put("n_padded_leaves", record.nPaddedLeaves)
        put("n_real_leaves", record.nRealLeaves)
    }.toString()

    fun memo(body: String, delete: Boolean): String = (if (delete) "storage_file:delete:" else "storage_file:") + Blake3.hex(body.toByteArray())

    @Serializable
    data class Status(val recorded: Boolean = false, val owner: String? = null)
}

@Serializable
data class CreditsBalance(val credits: Long)

fun Transactions.storagePlan(
    key: EgoKey, plan: EgoStorage.Plan, billing: EgoStorage.Billing, nonce: Long, fee: Long,
    timestamp: Long = System.currentTimeMillis() / 1000, version: Int = 2,
): SignedTransaction {
    if (plan.isFree) throw TransactionError.zeroAmount
    return sign(key, EgoStorage.feeSink, 0, nonce, fee, EgoStorage.planMemo(plan, billing), "credits_pay", timestamp, version)
}

fun Transactions.creditsMint(
    key: EgoKey, amount: Long, priceMicroUsd: Long, nonce: Long, fee: Long,
    timestamp: Long = System.currentTimeMillis() / 1000, version: Int = 2,
): SignedTransaction {
    if (amount <= 0 || priceMicroUsd <= 0) throw TransactionError.zeroAmount
    return sign(key, EGUSD.burnAddress, amount, nonce, fee, "credits_mint:$priceMicroUsd", "credits_mint", timestamp, version)
}

fun Transactions.creditsPay(
    key: EgoKey, to: String, credits: Long, nonce: Long, fee: Long,
    timestamp: Long = System.currentTimeMillis() / 1000, version: Int = 2,
): SignedTransaction {
    if (!EgoAddress.isValid(to) || to == key.address || to == EGUSD.burnAddress) throw TransactionError.badRecipient
    if (credits <= 0) throw TransactionError.zeroAmount
    return sign(key, to, 0, nonce, fee, "credits_pay:$credits", "credits_pay", timestamp, version)
}

fun Transactions.storageFile(
    key: EgoKey, record: StorageRecord.Record, delete: Boolean = false, nonce: Long, fee: Long,
    timestamp: Long = System.currentTimeMillis() / 1000, version: Int = 3,
): SignedTransaction {
    val body = StorageRecord.body(record)
    return sign(key, key.address, 0, nonce, fee, StorageRecord.memo(body, delete), StorageRecord.TX_TYPE, timestamp, version).copy(callArgs = body)
}

@Serializable
private data class Stored(val stored: Boolean = false, val missing: List<String>? = null)

@Serializable
private data class BlockAnswer(val data: String? = null, val pending: Boolean? = null)

@Serializable
private data class ManifestAnswer(@SerialName("total_size") val totalSize: Long? = null, val blocks: List<ManifestBlock>? = null)

@Serializable
private data class ManifestBlock(@SerialName("block_cid") val blockCid: String, @SerialName("nonce_hex") val nonceHex: String, val size: Int)

@Serializable
private data class UsageAnswer(val files: List<String>? = null)

@Serializable
private data class RemovedAnswer(val removed: Boolean = false)

@Serializable
private data class PlansAnswer(val plans: List<PlanRow> = emptyList())

@Serializable
private data class PlanRow(val name: String, val billing: String? = null, @SerialName("price_usd") val priceUsd: Double? = null)

@Serializable
private data class PriceAnswer(val usd: Double)

private fun signedStorage(domain: String, cid: String, key: EgoKey, now: Long, extra: Map<String, String> = emptyMap()): JsonObject {
    val sig = key.sign(StorageRequest.signingBytes(domain, key.address, cid, now))
    return buildJsonObject {
        put("owner", key.address)
        put("pubkey", key.wireKey)
        put("sig", Hex.encode(sig))
        put("ts", now)
        put("cid", cid)
        extra.forEach { (k, v) -> put(k, v) }
    }
}

suspend fun GatewayClient.putBlock(cid: String, sealed: ByteArray, key: EgoKey, now: Long = System.currentTimeMillis() / 1000) {
    call("storage.putBlock", signedStorage(StorageRequest.BLOCK_DOMAIN, cid, key, now, mapOf("data" to b64(sealed))), Stored.serializer(), "storage")
}

suspend fun GatewayClient.putManifest(manifest: StorageManifest, key: EgoKey, now: Long = System.currentTimeMillis() / 1000): List<String> {
    val answer = call("storage.putManifest", signedStorage(StorageRequest.MANIFEST_DOMAIN, manifest.cid, key, now, mapOf("manifest" to b64(manifest.data))), Stored.serializer(), "storage")
    return if (answer.stored) emptyList() else answer.missing ?: emptyList()
}

suspend fun GatewayClient.getBlock(cid: String): ByteArray? {
    val answer = call("storage.getBlock", buildJsonObject { put("cid", cid) }, BlockAnswer.serializer(), "storage")
    val data = answer.data ?: return null
    return unb64(data) ?: throw GatewayError.BadResponse()
}

suspend fun GatewayClient.getManifest(cid: String): StorageManifest? {
    val answer = call("storage.getManifest", buildJsonObject { put("cid", cid) }, ManifestAnswer.serializer(), "storage")
    val blocks = answer.blocks ?: return null
    val total = answer.totalSize ?: return null
    val manifest = StorageManifest(totalSize = total, blocks = blocks.map { StorageManifest.Entry(it.blockCid, it.nonceHex, it.size) })
    if (manifest.cid != cid) throw StorageError.corrupt
    return manifest
}

suspend fun GatewayClient.storedFiles(owner: String): Set<String> =
    call("storage.usage", buildJsonObject { put("owner", owner) }, UsageAnswer.serializer()).files?.toSet() ?: emptySet()

suspend fun GatewayClient.deleteFile(cid: String, key: EgoKey, now: Long = System.currentTimeMillis() / 1000) {
    call("storage.delete", signedStorage(StorageRequest.DELETE_DOMAIN, cid, key, now), RemovedAnswer.serializer())
}

suspend fun GatewayClient.storagePlanList(): EgoStorage.Listing =
    EgoStorage.listing(call("storage.plans", JsonObject(emptyMap()), PlansAnswer.serializer()).plans.map { EgoStorage.ListedRow(it.name, it.billing, it.priceUsd) })

suspend fun GatewayClient.storageRecorded(cid: String): StorageRecord.Status =
    call("storage.recorded", buildJsonObject { put("cid", cid) }, StorageRecord.Status.serializer())

suspend fun GatewayClient.storageCommitment(cid: String): StorageRecord.Record =
    call("storage.commitment", buildJsonObject { put("cid", cid) }, StorageRecord.Record.serializer())

suspend fun GatewayClient.credits(address: String): CreditsBalance =
    call("wallet.getCredits", buildJsonObject { put("address", address) }, CreditsBalance.serializer())

suspend fun GatewayClient.egocPriceUsd(): Double = call("chain.getEgocPrice", JsonObject(emptyMap()), PriceAnswer.serializer()).usd
