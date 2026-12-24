package com.egoblockchain.egokit

import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.builtins.ListSerializer
import java.io.File
import java.util.UUID

@Serializable
data class QueuedPayment(
    val id: String = UUID.randomUUID().toString(),
    val kind: Kind,
    val from: String,
    val to: String,
    val amount: Long,
    val memo: String = "",
    val createdAt: Long = System.currentTimeMillis() / 1000,
    val signed: SignedTransaction? = null,
    val rejected: String? = null,
) {
    @Serializable
    enum class Kind {
        @SerialName("egoc") EGOC,
        @SerialName("egusd") EGUSD,
    }

    val waiting: Boolean get() = rejected == null
}

class Outbox(private val file: File) {
    private val list = ListSerializer(QueuedPayment.serializer())
    private var stored: List<QueuedPayment> = runCatching { egoJson.decodeFromString(list, file.readText()) }.getOrDefault(emptyList())

    val items: List<QueuedPayment> @Synchronized get() = stored

    @Synchronized
    fun items(from: String): List<QueuedPayment> = stored.filter { it.from == from }

    @Synchronized
    fun committed(kind: QueuedPayment.Kind, from: String): Long =
        stored.filter { it.from == from && it.kind == kind && it.waiting }.sumOf { item ->
            item.amount + if (kind == QueuedPayment.Kind.EGOC) item.signed?.feeUegoc ?: 0L else 0L
        }

    @Synchronized
    fun add(item: QueuedPayment) {
        stored = stored + item
        save()
    }

    @Synchronized
    fun update(item: QueuedPayment) {
        if (stored.none { it.id == item.id }) return
        stored = stored.map { if (it.id == item.id) item else it }
        save()
    }

    @Synchronized
    fun remove(id: String) {
        stored = stored.filter { it.id != id }
        save()
    }

    @Synchronized
    fun removeAll(from: String) {
        stored = stored.filter { it.from != from }
        save()
    }

    private fun save() {
        runCatching {
            if (stored.isEmpty()) {
                file.delete()
                return
            }
            file.parentFile?.mkdirs()
            val tmp = File(file.parentFile, file.name + ".tmp")
            tmp.writeSyncedText(egoJson.encodeToString(list, stored))
            if (!tmp.renameTo(file)) {
                file.writeText(tmp.readText())
                tmp.delete()
            }
        }
    }
}
