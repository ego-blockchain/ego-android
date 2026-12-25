package com.egoblockchain.egokit

import java.io.File
import java.util.Base64
import kotlinx.serialization.Serializable
import kotlinx.serialization.builtins.ListSerializer

object GameWins {
    const val MAX_PER_CLAIM = 20
    const val IDLE_SECONDS = 60L
    const val RESEND_SECONDS = 600L
    private const val DAY = 86_400L
    private const val GRACE = 600L
    private const val DAY_END = 300L

    @Serializable
    data class Win(
        val net: String,
        val address: String,
        val day: Int,
        val level: Int,
        val moves: List<Int>,
        val points: Int,
        val stars: Int,
        val at: Long,
        val sentAt: Long = 0,
    ) {
        fun sameLevel(o: Win) = net == o.net && address == o.address && day == o.day && level == o.level
    }

    fun add(win: Win, wins: List<Win>): List<Win> =
        if (wins.any { it.sameLevel(win) && it.points >= win.points }) wins else wins.filterNot { it.sameLevel(win) } + win

    fun prune(wins: List<Win>, view: GameChain.View, now: Long): List<Win> {
        val today = (now / DAY).toInt()
        return wins.filter { w ->
            if (w.day == today) {
                w.day != view.day || (view.dayInfo.me?.levels?.get(w.level.toString())?.points ?: -1) < w.points
            } else {
                w.day == today - 1 && now % DAY < GRACE
            }
        }
    }

    fun unsent(wins: List<Win>, now: Long): List<Win> = wins.filter { it.sentAt == 0L || now - it.sentAt >= RESEND_SECONDS }

    fun due(wins: List<Win>, clockRunning: Boolean, now: Long): Boolean {
        val list = unsent(wins, now)
        val last = list.maxOfOrNull { it.at } ?: return false
        return !clockRunning || list.size >= MAX_PER_CLAIM || now - last >= IDLE_SECONDS ||
            DAY - now % DAY <= DAY_END || list.any { it.day < (now / DAY).toInt() }
    }

    fun nextClaim(wins: List<Win>, now: Long): List<Win> {
        val list = unsent(wins, now)
        val day = list.minOfOrNull { it.day } ?: return emptyList()
        return list.filter { it.day == day }.take(MAX_PER_CLAIM)
    }

    fun body(wins: List<Win>): String {
        val list = wins.joinToString(",") { w ->
            val bytes = ByteArray(w.moves.size) { w.moves[it].coerceIn(0, 255).toByte() }
            "{\"level\":${w.level},\"moves\":\"${Base64.getEncoder().encodeToString(bytes)}\"}"
        }
        return "{\"game\":\"batch\",\"day\":${wins.firstOrNull()?.day ?: 0},\"wins\":[$list]}"
    }

    fun mark(wins: List<Win>, sent: List<Win>, at: Long): List<Win> =
        wins.map { w -> if (sent.any { it.sameLevel(w) && it.points == w.points }) w.copy(sentAt = at) else w }

    fun layOver(view: GameChain.View, wins: List<Win>, balance: Long?): GameChain.View =
        wins.filter { it.day == view.day }.fold(view) { v, w ->
            v.copy(dayInfo = v.dayInfo.copy(me = GameChain.project(v, w.level, w.points, w.stars, w.moves.size, balance).me))
        }
}

class GameWinStore(private val file: File) {
    private val serializer = ListSerializer(GameWins.Win.serializer())

    @Synchronized
    fun of(net: String, address: String): List<GameWins.Win> = read().filter { it.net == net && it.address == address }

    @Synchronized
    fun change(edit: (List<GameWins.Win>) -> List<GameWins.Win>) {
        val before = read()
        val after = edit(before)
        if (after == before) return
        runCatching {
            file.parentFile?.mkdirs()
            val tmp = File(file.path + ".tmp")
            tmp.writeSyncedText(egoJson.encodeToString(serializer, after))
            if (!tmp.renameTo(file)) {
                file.delete()
                tmp.renameTo(file)
            }
        }
    }

    private fun read(): List<GameWins.Win> = runCatching { egoJson.decodeFromString(serializer, file.readText()) }.getOrDefault(emptyList())
}
