package com.egoblockchain.egokit

object RecoveryInput {
    sealed class Result {
        class Seed(val seed: ByteArray) : Result()
        data class UnknownWord(val word: String) : Result()
        data object InvalidPhrase : Result()
        data object InvalidSeed : Result()
    }

    const val SEED_HEX_LENGTH = 64

    private fun parts(text: String) = text.split(Regex("\\s+")).filter { it.isNotEmpty() }

    fun seed(text: String): Result {
        val parts = parts(text)
        seedHex(parts)?.let { hex ->
            val seed = Hex.decode(hex)
            return if (hex.length == SEED_HEX_LENGTH && seed != null) Result.Seed(seed) else Result.InvalidSeed
        }
        val words = parts.map { it.lowercase() }
        words.firstOrNull { !Mnemonic.isWord(it) }?.let { return Result.UnknownWord(it) }
        return Mnemonic.seed(words)?.let { Result.Seed(it) } ?: Result.InvalidPhrase
    }

    fun looksComplete(text: String): Boolean {
        val parts = parts(text)
        seedHex(parts)?.let { return it.length == SEED_HEX_LENGTH }
        return parts.size == Mnemonic.WORD_COUNT
    }

    private fun seedHex(parts: List<String>): String? {
        var joined = parts.joinToString("")
        if (joined.startsWith("0x") || joined.startsWith("0X")) joined = joined.substring(2)
        if (joined.isEmpty()) return null
        if (!joined.all { it in '0'..'9' || it in 'a'..'f' || it in 'A'..'F' }) return null
        if (!(joined.any { it.isDigit() } || joined.length == SEED_HEX_LENGTH)) return null
        return joined.lowercase()
    }
}
