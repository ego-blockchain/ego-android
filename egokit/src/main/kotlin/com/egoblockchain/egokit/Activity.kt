package com.egoblockchain.egokit

import kotlinx.serialization.Serializable
import java.io.File

enum class ActivityDirection {
    SENT, RECEIVED, REWARD;

    companion object {
        fun of(kind: String): ActivityDirection? = when (kind) {
            "sent" -> SENT
            "received" -> RECEIVED
            "rewards" -> REWARD
            else -> null
        }
    }
}

object Activity {
    val nodePool: String get() = EgoNetwork.system("nodepool000000000000000000000000000000000")
    val rewardTypes = setOf("reward", "coinbase", "fee_distribution", "post_reward", "uptime_reward", "storage_reward")

    fun isSystemAddress(address: String) = address.isEmpty() || address.contains("0000000000")

    fun only(list: List<HistoryItem>, kind: String, me: String): List<HistoryItem> {
        val wanted = ActivityDirection.of(kind) ?: return list
        return list.filter { it.direction(me) == wanted }
    }

    fun union(lists: List<List<HistoryItem>>, keep: Int): List<HistoryItem> {
        val seen = HashSet<String>()
        val out = ArrayList<HistoryItem>()
        for (list in lists) for (item in list) if (seen.add(item.hash)) out.add(item)
        out.sortWith(compareByDescending<HistoryItem> { it.timestamp }.thenBy { it.hash })
        return out.take(keep)
    }

    fun confirmations(hash: String, answers: List<HistoryItem?>): Pair<Int, Long?> {
        val inBlock = answers.filterNotNull().filter { it.hash == hash && it.blockHeight != null }
        return inBlock.size to inBlock.mapNotNull { it.blockHeight }.minOrNull()
    }

    fun memoNumber(memo: String?, prefix: String): Long? {
        if (memo == null || !memo.startsWith(prefix)) return null
        return memo.removePrefix(prefix).split(":").firstOrNull()?.toLongOrNull()
    }

    fun rewardTitle(type: String?): String = when (type) {
        "uptime_reward" -> "Uptime reward"
        "storage_reward" -> "Storage reward"
        "post_reward" -> "Post reward"
        "fee_distribution" -> "Share of network fees"
        "reward", "coinbase" -> "Block reward"
        else -> "Reward"
    }
}

fun HistoryItem.isReward(me: String): Boolean =
    to == me && from != me && (Activity.rewardTypes.contains(txType ?: "") || from == Activity.nodePool)

val HistoryItem.isBetweenUsers: Boolean
    get() = from != to && !Activity.isSystemAddress(from) && !Activity.isSystemAddress(to) && (amount > 0 || txType == "credits_pay")

val HistoryItem.isNetworkRecord: Boolean
    get() = amount == 0L && txType != "credits_pay" && (from.isEmpty() || Activity.isSystemAddress(to))

fun HistoryItem.direction(me: String): ActivityDirection? {
    if (isReward(me)) return ActivityDirection.REWARD
    if (!isBetweenUsers) return null
    if (from == me) return ActivityDirection.SENT
    if (to == me) return ActivityDirection.RECEIVED
    return null
}

@Serializable
data class KindHistorySnapshot(val address: String, val lists: Map<String, List<HistoryItem>> = emptyMap()) {
    fun save(file: File) {
        runCatching {
            file.parentFile?.mkdirs()
            val tmp = File(file.parentFile, file.name + ".tmp")
            tmp.writeSyncedText(egoJson.encodeToString(serializer(), this))
            if (!tmp.renameTo(file)) {
                file.delete()
                tmp.renameTo(file)
            }
        }
    }

    companion object {
        fun load(file: File): KindHistorySnapshot? =
            runCatching { egoJson.decodeFromString(serializer(), file.readText()) }.getOrNull()
    }
}
