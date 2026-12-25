package com.egoblockchain.wallet

import android.Manifest
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import androidx.core.content.ContextCompat
import androidx.work.Constraints
import androidx.work.CoroutineWorker
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.NetworkType
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import com.egoblockchain.egokit.writeSyncedText
import com.egoblockchain.egokit.replaceSynced
import com.egoblockchain.egokit.AccountRecord
import com.egoblockchain.egokit.Dao
import com.egoblockchain.egokit.EGUSD
import com.egoblockchain.egokit.EgoChain
import com.egoblockchain.egokit.EgoKey
import com.egoblockchain.egokit.EgoNetwork
import com.egoblockchain.egokit.EgoStorage
import com.egoblockchain.egokit.FileGatewayStore
import com.egoblockchain.egokit.GatewayClient
import com.egoblockchain.egokit.GatewayDirectory
import com.egoblockchain.egokit.HistoryItem
import com.egoblockchain.egokit.MailAlerts
import com.egoblockchain.egokit.Outbox
import com.egoblockchain.egokit.NodeWatch
import com.egoblockchain.egokit.PaymentAlerts
import com.egoblockchain.egokit.QueuedPayment
import com.egoblockchain.egokit.SecureBytes
import com.egoblockchain.egokit.askNodeStatus
import com.egoblockchain.egokit.credits
import com.egoblockchain.egokit.daoProposal
import com.egoblockchain.egokit.egoJson
import com.egoblockchain.egokit.egocPriceUsd
import com.egoblockchain.egokit.peekMail
import com.egoblockchain.egokit.storagePlanList
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.serialization.builtins.ListSerializer
import kotlinx.serialization.builtins.MapSerializer
import kotlinx.serialization.builtins.serializer
import java.io.File
import java.text.DateFormat
import java.util.Date
import java.util.concurrent.TimeUnit

sealed class AlertTarget {
    data class Chat(val peer: String) : AlertTarget()
    data object Chats : AlertTarget()
    data object Wallet : AlertTarget()
}

object Notify {
    const val PAYMENTS = "payments"
    const val CHATS = "chats"
    const val REMINDERS = "reminders"

    fun channels(context: Context) {
        if (Build.VERSION.SDK_INT < 26) return
        val manager = context.getSystemService(NotificationManager::class.java) ?: return
        manager.createNotificationChannel(NotificationChannel(PAYMENTS, "Payments", NotificationManager.IMPORTANCE_DEFAULT))
        manager.createNotificationChannel(NotificationChannel(CHATS, "Chat", NotificationManager.IMPORTANCE_HIGH))
        manager.createNotificationChannel(NotificationChannel(REMINDERS, "Reminders", NotificationManager.IMPORTANCE_DEFAULT))
    }

    fun allowed(context: Context): Boolean {
        if (Build.VERSION.SDK_INT >= 33 &&
            ContextCompat.checkSelfPermission(context, Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED
        ) return false
        return NotificationManagerCompat.from(context).areNotificationsEnabled()
    }

    fun post(context: Context, id: String, title: String, body: String, target: AlertTarget? = null) {
        if (!allowed(context)) return
        channels(context)
        val channel = when (target) {
            is AlertTarget.Chat, AlertTarget.Chats -> CHATS
            AlertTarget.Wallet -> PAYMENTS
            null -> REMINDERS
        }
        val intent = Intent(context, MainActivity::class.java).apply {
            flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP
            when (target) {
                is AlertTarget.Chat -> {
                    putExtra("open", "chat")
                    putExtra("peer", target.peer)
                }
                AlertTarget.Chats -> putExtra("open", "chats")
                AlertTarget.Wallet -> putExtra("open", "wallet")
                null -> {}
            }
        }
        val pending = PendingIntent.getActivity(context, id.hashCode(), intent, PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE)
        val group = when (target) {
            is AlertTarget.Chat -> "chat/${target.peer}"
            AlertTarget.Chats -> "chats"
            AlertTarget.Wallet -> "wallet"
            null -> null
        }
        val n = NotificationCompat.Builder(context, channel)
            .setSmallIcon(R.drawable.ic_alert)
            .setContentTitle(title)
            .setContentText(body)
            .setStyle(NotificationCompat.BigTextStyle().bigText(body))
            .setContentIntent(pending)
            .setAutoCancel(true)
            .setVisibility(NotificationCompat.VISIBILITY_PRIVATE)
            .apply { if (group != null) setGroup(group) }
            .build()
        runCatching { NotificationManagerCompat.from(context).notify(id, 0, n) }
    }

    fun cancel(context: Context, id: String) {
        runCatching { NotificationManagerCompat.from(context).cancel(id, 0) }
    }

    fun target(intent: Intent?): AlertTarget? = when (intent?.getStringExtra("open")) {
        "chat" -> intent.getStringExtra("peer")?.let { AlertTarget.Chat(it) }
        "chats" -> AlertTarget.Chats
        "wallet" -> AlertTarget.Wallet
        else -> null
    }
}

class AlertStore(private val context: Context) {
    private val prefs = context.getSharedPreferences("ego.alerts", Context.MODE_PRIVATE)
    private val readerFile = File(context.noBackupFilesDir, "alert-reader.key")
    private val strings = ListSerializer(String.serializer())
    private val longs = MapSerializer(String.serializer(), Long.serializer())

    private fun net(name: String) = "$name.${EgoNetwork.current.key}"

    @Synchronized
    fun seen(): MutableSet<String> = runCatching { egoJson.decodeFromString(strings, prefs.getString(net("seen"), "[]")!!) }.getOrDefault(emptyList()).toCollection(LinkedHashSet())

    @Synchronized
    fun saveSeen(seen: Set<String>) {
        prefs.edit().putString(net("seen"), egoJson.encodeToString(strings, seen.toList().takeLast(500))).apply()
    }

    @Synchronized
    fun markSeen(ids: Collection<String>) {
        if (ids.isEmpty()) return
        val s = seen()
        if (s.addAll(ids)) saveSeen(s)
    }

    fun wasSeen(id: String) = seen().contains(id)

    @Synchronized
    fun paymentBook(owner: String): PaymentAlerts.Book =
        prefs.getString("tx.$owner", null)?.let { runCatching { egoJson.decodeFromString(PaymentAlerts.Book.serializer(), it) }.getOrNull() } ?: PaymentAlerts.Book()

    @Synchronized
    fun savePaymentBook(owner: String, book: PaymentAlerts.Book) {
        prefs.edit().putString("tx.$owner", egoJson.encodeToString(PaymentAlerts.Book.serializer(), book)).apply()
    }

    fun nodeAlertOn(owner: String): Boolean = prefs.getBoolean("node.alert.$owner", true)

    fun setNodeAlert(owner: String, on: Boolean) {
        prefs.edit().putBoolean("node.alert.$owner", on).apply()
    }

    @Synchronized
    fun noteNode(owner: String, summary: NodeWatch.Summary): NodeWatch.Book? {
        val book = prefs.getString("node.book.$owner", null)
            ?.let { runCatching { egoJson.decodeFromString(NodeWatch.Book.serializer(), it) }.getOrNull() } ?: NodeWatch.Book()
        val (next, alert) = NodeWatch.note(book, summary, System.currentTimeMillis() / 1000)
        if (next != book) prefs.edit().putString("node.book.$owner", egoJson.encodeToString(NodeWatch.Book.serializer(), next)).apply()
        return if (alert && nodeAlertOn(owner)) next else null
    }

    fun cursors(owner: String): Map<String, Long> =
        prefs.getString("peek.$owner", null)?.let { runCatching { egoJson.decodeFromString(longs, it) }.getOrNull() } ?: emptyMap()

    fun saveCursors(owner: String, cursors: Map<String, Long>) {
        prefs.edit().putString("peek.$owner", egoJson.encodeToString(longs, cursors)).apply()
    }

    fun grant(): MailAlerts.ReaderGrant? =
        prefs.getString(net("grant"), null)?.let { runCatching { egoJson.decodeFromString(MailAlerts.ReaderGrant.serializer(), it) }.getOrNull() }

    @Synchronized
    fun readerSeed(create: Boolean): ByteArray? {
        runCatching { readerFile.readBytes() }.getOrNull()?.takeIf { it.size == 32 }?.let { return it }
        if (!create) return null
        val seed = SecureBytes.random(32)
        return runCatching {
            readerFile.replaceSynced(seed)
            seed
        }.getOrNull()
    }

    fun renewGrant(key: EgoKey) {
        val now = System.currentTimeMillis() / 1000
        val seed = readerSeed(true) ?: return
        val reader = MailAlerts.readerPublic(seed)
        val readerHex = com.egoblockchain.egokit.Hex.encode(reader)
        grant()?.let { if (it.owner == key.address && it.reader == readerHex && !it.needsRenewal(now)) return }
        val made = runCatching { MailAlerts.ReaderGrant.make(reader, key, now) }.getOrNull() ?: return
        prefs.edit().putString(net("grant"), egoJson.encodeToString(MailAlerts.ReaderGrant.serializer(), made)).apply()
    }

    fun forget() {
        prefs.edit().clear().apply()
        runCatching { readerFile.delete() }
    }

    companion object {
        fun namesFile(folder: File) = File(folder, "alert-names.json")

        fun names(folder: File): Map<String, String> = runCatching {
            egoJson.decodeFromString(MapSerializer(String.serializer(), String.serializer()), namesFile(folder).readText())
        }.getOrDefault(emptyMap())

        fun saveNames(folder: File, names: Map<String, String>) {
            runCatching {
                val f = namesFile(folder)
                val tmp = File(folder, f.name + ".tmp")
                tmp.writeSyncedText(egoJson.encodeToString(MapSerializer(String.serializer(), String.serializer()), names))
                if (!tmp.renameTo(f)) {
                    f.delete()
                    tmp.renameTo(f)
                }
            }
        }

        fun shortAddress(address: String) = if (address.length > 18) "${address.take(10)}…${address.takeLast(6)}" else address
    }
}

class AlertCheck(private val context: Context) {
    private val store = AlertStore(context)
    private val prefs = context.getSharedPreferences("ego", Context.MODE_PRIVATE)

    private fun folder(chain: EgoChain): File = if (chain == EgoChain.MAINNET) File(context.filesDir, "Mainnet") else context.filesDir

    suspend fun run() {
        val chain = EgoChain.of(prefs.getString("ego.network", null)) ?: EgoNetwork.defaultChain()
        if (EgoNetwork.current != chain) EgoNetwork.current = chain
        val owner = prefs.getString(if (chain == EgoChain.MAINNET) "ego.wallet.address.mainnet" else "ego.wallet.address", null) ?: return
        if (owner.isEmpty()) return
        val dir = folder(chain)
        val directory = GatewayDirectory(FileGatewayStore(File(dir, "gateways.json")))
        val client = runCatching { directory.client() }.getOrNull() ?: return
        val names = AlertStore.names(dir)
        runCatching { client.history(owner, 50) }.getOrNull()?.let { notePayments(context, store, it, owner, names) }
        checkMailbox(directory, client, owner)
        checkNode(directory, client, owner)
        val alerts = reveals(client, owner) + storage(client, owner, dir)
        val seen = store.seen()
        for ((id, title, body) in alerts) {
            if (!seen.add(id)) continue
            Notify.post(context, id, title, body)
        }
        store.saveSeen(seen)
    }

    private suspend fun checkNode(directory: GatewayDirectory, first: GatewayClient, owner: String) {
        if (!store.nodeAlertOn(owner)) return
        val clients = mutableListOf(first)
        for (entry in runCatching { directory.known() }.getOrDefault(emptyList())) {
            val g = entry.announcement.gateway
            if (clients.size < NodeWatch.SOURCES && clients.none { it.gateway.endpoint == g.endpoint }) clients.add(GatewayClient(g, 8))
        }
        val summary = askNodeStatus(clients, owner) ?: return
        val down = store.noteNode(owner, summary) ?: return
        postNodeOffline(context, down)
    }

    private suspend fun checkMailbox(directory: GatewayDirectory, first: GatewayClient, owner: String) {
        val now = System.currentTimeMillis()
        val grant = store.grant() ?: return
        if (grant.owner != owner || grant.until <= now / 1000) return
        val reader = store.readerSeed(false) ?: return
        val known = runCatching { directory.known() }.getOrDefault(emptyList())
        val chosen = AccountRecord.places(owner, known.map { it.announcement.node })
        val clients = mutableListOf(first)
        for (entry in known) {
            if (!chosen.contains(entry.announcement.node)) continue
            val g = entry.announcement.gateway
            if (clients.none { it.gateway.endpoint == g.endpoint }) clients.add(GatewayClient(g, 10))
        }
        val cursors = store.cursors(owner).toMutableMap()
        val floor = now - MailAlerts.LOOK_BACK_MS
        val answers = coroutineScope {
            clients.map { c ->
                async {
                    val name = c.gateway.endpoint
                    name to runCatching { c.peekMail(grant, reader, maxOf(cursors[name] ?: floor, floor)) }.getOrNull()
                }
            }.map { it.await() }
        }
        val found = mutableListOf<MailAlerts.Peeked>()
        for ((name, answer) in answers) {
            if (answer == null) continue
            found += answer.first
            cursors[name] = answer.second
        }
        store.saveCursors(owner, cursors)
        val seen = store.seen()
        val counts = MailAlerts.count(found, seen) { false }
        store.saveSeen(seen)
        if (counts.chats > 0) Notify.post(context, "chats", "New message", "Open Ego Wallet to read it.", AlertTarget.Chats)
        if (counts.requests > 0) Notify.post(context, "requests", "New contact request", "Someone wants to connect with you in Chat.", AlertTarget.Chats)
    }

    private suspend fun reveals(client: GatewayClient, owner: String): List<Triple<String, String, String>> {
        val raw = context.getSharedPreferences("ego.dao", Context.MODE_PRIVATE).getString("dao.secrets.$owner", null) ?: return emptyList()
        val secrets = runCatching { egoJson.decodeFromString(ListSerializer(Dao.Secret.serializer()), raw) }.getOrDefault(emptyList())
        val now = System.currentTimeMillis() / 1000
        val out = mutableListOf<Triple<String, String, String>>()
        for (secret in secrets) {
            val p = runCatching { client.daoProposal(secret.id, owner).proposal }.getOrNull() ?: continue
            if (!Dao.revealDue(secret, p, now)) continue
            out.add(Triple(
                "reveal/${secret.id}/${secret.isCreator}", "Time to reveal your answers",
                "Voting on \"${p.title}\" ended. Open Governance in Ego Wallet so your answers count.",
            ))
        }
        return out
    }

    private suspend fun storage(client: GatewayClient, owner: String, dir: File): List<Triple<String, String, String>> {
        val on = context.getSharedPreferences("ego.storage", Context.MODE_PRIVATE).getBoolean("autoRenew.$owner", true)
        if (!on) return emptyList()
        val history = runCatching { client.history(owner, AppModel.HISTORY_MAX) }.getOrNull() ?: return emptyList()
        val price = runCatching { EGUSD.priceMicroUsd(client.egocPriceUsd()) }.getOrNull()
        val s = EgoStorage.subscription(history, owner, price) ?: return emptyList()
        val now = System.currentTimeMillis() / 1000
        if (s.plan.isFree || !(s.renewsSoon(now) || (s.confirmed && s.inGrace(now)))) return emptyList()
        val have = runCatching { client.credits(owner).credits }.getOrNull() ?: return emptyList()
        val held = runCatching { Outbox(File(dir, "outbox.json")).committed(QueuedPayment.Kind.EGUSD, owner) }.getOrDefault(0L)
        val spendable = maxOf(0L, have - held)
        val open = EgoStorage.openPlans(runCatching { client.storagePlanList() }.getOrNull())
        val short = s.renewalShortfall(spendable, open) != null
        val cost = EGUSD.format(EgoStorage.current(s.plan, open).credits(s.billing))
        val fmt = DateFormat.getDateInstance(DateFormat.MEDIUM)
        val date = fmt.format(Date(s.expiresAt * 1000))
        if (s.renewsSoon(now)) {
            if (!short) return emptyList()
            return listOf(Triple(
                "storage-renew/${s.expiresAt}", "Not enough EGUSD to renew Storage",
                "Your ${s.plan.name} plan renews on $date for $cost EGUSD, and you have ${EGUSD.format(spendable)}. Convert some EGOC to EGUSD in Ego Wallet before then.",
            ))
        }
        val keeps = fmt.format(Date((s.expiresAt + EgoStorage.GRACE_SECONDS) * 1000))
        return listOf(Triple(
            "storage-ended/${s.expiresAt}", "Open Ego Wallet to renew Storage",
            if (short) {
                "Your ${s.plan.name} plan ended. Renewing takes $cost EGUSD and you have ${EGUSD.format(spendable)}: convert some EGOC to EGUSD, and it renews when you open Ego Wallet. Your files keep their space until $keeps."
            } else {
                "Your ${s.plan.name} plan ended. Open Ego Wallet to renew it for $cost EGUSD. Your files keep their space until $keeps."
            },
        ))
    }

    companion object {
        fun postNodeOffline(context: Context, book: NodeWatch.Book) {
            val at = DateFormat.getDateTimeInstance(DateFormat.MEDIUM, DateFormat.SHORT).format(Date(book.lastOnline * 1000))
            Notify.post(
                context, "node/offline", "Your computer is offline",
                "Ego Desktop was last heard from on $at. It makes no blocks and earns nothing until it is back online.",
            )
        }

        fun notePayments(context: Context, store: AlertStore, items: List<HistoryItem>, owner: String, names: Map<String, String>) {
            val (book, alerts) = PaymentAlerts.note(items, owner, store.paymentBook(owner)) { a -> names[a]?.takeIf { it.isNotBlank() } ?: AlertStore.shortAddress(a) }
            store.savePaymentBook(owner, book)
            for (a in alerts) Notify.post(context, a.id, a.title, a.body, AlertTarget.Wallet)
        }
    }
}

class AlertWorker(context: Context, params: WorkerParameters) : CoroutineWorker(context, params) {
    override suspend fun doWork(): Result {
        if (AppModel.inFront) return Result.success()
        runCatching { AlertCheck(applicationContext).run() }
        return Result.success()
    }

    companion object {
        private const val NAME = "ego.alerts"

        fun schedule(context: Context) {
            val request = PeriodicWorkRequestBuilder<AlertWorker>(15, TimeUnit.MINUTES)
                .setConstraints(Constraints.Builder().setRequiredNetworkType(NetworkType.CONNECTED).build())
                .build()
            runCatching { WorkManager.getInstance(context).enqueueUniquePeriodicWork(NAME, ExistingPeriodicWorkPolicy.KEEP, request) }
        }

        fun stop(context: Context) {
            runCatching { WorkManager.getInstance(context).cancelUniqueWork(NAME) }
        }
    }
}
