package com.egoblockchain.egokit

import kotlinx.serialization.builtins.MapSerializer
import kotlinx.serialization.builtins.serializer

interface SaveStore {
    fun string(key: String): String?
    fun setString(key: String, value: String)
    fun int(key: String): Int
    fun keys(): Set<String>
}

class NodeLinkSaves(private val store: SaveStore, private val net: String, private val address: String) {
    private val starsSerializer = MapSerializer(String.serializer(), Int.serializer())
    private val reachedKey = "nodelink2.reached.$net.$address"
    private val hopKey = "blockhop.best.$net.$address"

    private fun boardKey(day: Int, level: Int) = "nodelink3.board.$net.$address.$day.$level"
    private fun starsKey(day: Int) = "nodelink3.stars.$net.$address.$day"

    fun board(day: Int, level: Int): String? = store.string(boardKey(day, level)) ?: old("nodelink2.$net.$day.$level")

    fun setBoard(text: String, day: Int, level: Int) = store.setString(boardKey(day, level), text)

    fun stars(day: Int): Map<Int, Int> {
        val text = store.string(starsKey(day)) ?: old("nodelink2.local.$net.$day") ?: return emptyMap()
        return runCatching { egoJson.decodeFromString(starsSerializer, text) }.getOrNull()
            ?.mapNotNull { (k, v) -> k.toIntOrNull()?.let { it to v } }?.toMap() ?: emptyMap()
    }

    fun setStars(stars: Map<Int, Int>, day: Int) =
        store.setString(starsKey(day), egoJson.encodeToString(starsSerializer, stars.mapKeys { it.key.toString() }))

    fun reached(today: Int): Int =
        store.string(reachedKey)?.toIntOrNull() ?: (today - 30..today).maxOf { d -> (stars(d).keys.maxOrNull() ?: -1) + 1 }

    fun setReached(level: Int) {
        ownsOldSaves()
        store.setString(reachedKey, "$level")
    }

    fun hopBest(): Int {
        store.string(hopKey)?.toIntOrNull()?.let { return it }
        val before = if (net == EgoChain.TESTNET.key) store.int("blockhop.best") else 0
        return if (before > 0 && ownsOldSaves()) before else 0
    }

    fun setHopBest(metres: Int) = store.setString(hopKey, "$metres")

    private fun old(key: String): String? = store.string(key)?.takeIf { ownsOldSaves() }

    private fun ownsOldSaves(): Boolean {
        if (address.isEmpty()) return false
        val key = "nodelink3.owner.$net"
        store.string(key)?.let { return it == address }
        val prefix = "nodelink2.reached.$net."
        if (store.string(reachedKey) == null) {
            val played = store.keys().filter { it.startsWith(prefix) && it.length > prefix.length }
                .maxWithOrNull(compareBy({ store.string(it)?.toIntOrNull() ?: 0 }, { it }))
            if (played != null) {
                store.setString(key, played.removePrefix(prefix))
                return false
            }
        }
        store.setString(key, address)
        return true
    }
}
