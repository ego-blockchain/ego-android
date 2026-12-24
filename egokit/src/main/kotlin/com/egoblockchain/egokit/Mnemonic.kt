package com.egoblockchain.egokit

object Wordlist {
    val words: List<String> by lazy {
        val stream = Wordlist::class.java.getResourceAsStream("wordlist.txt")
            ?: error("wordlist.txt is missing from egokit")
        stream.bufferedReader(Charsets.UTF_8).use { r -> r.readLines().map { it.trim() }.filter { it.isNotEmpty() } }
    }

    internal val positions: Map<String, List<Int>> by lazy {
        val map = HashMap<String, MutableList<Int>>()
        words.forEachIndexed { i, w -> map.getOrPut(w) { ArrayList() }.add(i) }
        map
    }
}

object Mnemonic {
    const val WORD_COUNT = 24
    private const val MAX_COMBINATIONS = 256

    fun words(seed: ByteArray): List<String> {
        require(seed.size == 32) { "seed must be 32 bytes" }
        val list = Wordlist.words
        val data = IntArray(33)
        for (i in 0 until 32) data[i] = seed[i].toInt() and 0xff
        data[32] = Blake2s.hash(seed)[0].toInt() and 0xff
        return (0 until WORD_COUNT).map { i ->
            val bitOffset = i * 11
            val byteIndex = bitOffset / 8
            val shift = bitOffset % 8
            val b0 = data[byteIndex]
            val b1 = if (byteIndex + 1 < data.size) data[byteIndex + 1] else 0
            val b2 = if (byteIndex + 2 < data.size) data[byteIndex + 2] else 0
            val raw = (b0 shl 16) or (b1 shl 8) or b2
            list[((raw ushr (13 - shift)) and 0x7FF) % list.size]
        }
    }

    fun seed(phrase: String): ByteArray? =
        seed(phrase.trim().split(Regex("\\s+")).filter { it.isNotEmpty() }.map { it.lowercase() })

    fun seed(words: List<String>): ByteArray? {
        if (words.size != WORD_COUNT) return null
        val candidates = words.map { Wordlist.positions[it.lowercase()] ?: return null }
        var combos = 1L
        for (c in candidates) {
            combos *= c.size
            if (combos > MAX_COMBINATIONS) return null
        }
        return search(0, candidates, IntArray(WORD_COUNT))
    }

    fun isWord(word: String): Boolean = Wordlist.positions.containsKey(word.lowercase())

    private fun search(position: Int, candidates: List<List<Int>>, combo: IntArray): ByteArray? {
        if (position == WORD_COUNT) return attempt(combo)
        for (index in candidates[position]) {
            combo[position] = index
            search(position + 1, candidates, combo)?.let { return it }
        }
        return null
    }

    private fun attempt(indices: IntArray): ByteArray? {
        val buffer = IntArray(33)
        for (i in 0 until WORD_COUNT) {
            val bitOffset = i * 11
            val byteIndex = bitOffset / 8
            val shift = bitOffset % 8
            val raw = (indices[i] and 0x7FF) shl (13 - shift)
            buffer[byteIndex] = buffer[byteIndex] or ((raw ushr 16) and 0xFF)
            if (byteIndex + 1 < 33) buffer[byteIndex + 1] = buffer[byteIndex + 1] or ((raw ushr 8) and 0xFF)
            if (byteIndex + 2 < 33) buffer[byteIndex + 2] = buffer[byteIndex + 2] or (raw and 0xFF)
        }
        val seed = ByteArray(32) { buffer[it].toByte() }
        return if ((Blake2s.hash(seed)[0].toInt() and 0xff) == buffer[32]) seed else null
    }
}
