package com.egoblockchain.egokit

import java.text.BreakIterator

data class EgoShareLink(val cid: String, val key: ByteArray, val name: String, val from: String) {
    val text: String get() = "egoshare1:$cid:${Hex.encode(key)}:${b64(name.toByteArray())}:$from"

    override fun equals(other: Any?): Boolean = other is EgoShareLink && other.text == text

    override fun hashCode(): Int = text.hashCode()

    companion object {
        fun parse(text: String): EgoShareLink? {
            val parts = text.trim().split(":")
            if (parts.size != 5 || parts[0] != "egoshare1" || !parts[1].startsWith("egomfd1")) return null
            val key = Hex.decode(parts[2]) ?: return null
            if (key.size < 32) return null
            val nameBytes = unb64(parts[3]) ?: return null
            val name = runCatching { String(nameBytes, Charsets.UTF_8) }.getOrNull() ?: return null
            return EgoShareLink(parts[1], key.copyOfRange(0, 32), name, parts[4])
        }
    }
}

sealed class ChatPart {
    data class Text(val text: String) : ChatPart()
    data class Code(val language: String, val code: String) : ChatPart()
    data class Media(val link: EgoShareLink) : ChatPart()
}

object ChatContent {
    fun parse(body: String): List<ChatPart> {
        val parts = mutableListOf<ChatPart>()
        val text = mutableListOf<String>()
        var code: MutableList<String>? = null
        var language = ""
        fun flushText() {
            val joined = text.joinToString("\n").trim()
            if (joined.isNotEmpty()) parts.add(ChatPart.Text(joined))
            text.clear()
        }
        for (line in body.split("\n")) {
            val trimmed = line.trim(' ', '\t')
            val open = code
            if (open != null) {
                if (trimmed == "```") {
                    parts.add(ChatPart.Code(language, open.joinToString("\n")))
                    code = null
                } else {
                    open.add(line)
                }
            } else if (trimmed.startsWith("```")) {
                flushText()
                language = trimmed.drop(3).trim().lowercase()
                code = mutableListOf()
            } else if (trimmed.startsWith("egoshare1:") && EgoShareLink.parse(trimmed) != null) {
                flushText()
                parts.add(ChatPart.Media(EgoShareLink.parse(trimmed)!!))
            } else {
                text.add(line)
            }
        }
        code?.let { parts.add(ChatPart.Code(language, it.joinToString("\n"))) }
        flushText()
        return parts
    }

    private fun isEmojiPoint(cp: Int): Boolean =
        cp in 0x1F000..0x1FAFF || cp in 0x2600..0x27BF || cp in 0x2B00..0x2BFF || cp in 0x2300..0x23FF ||
            cp in 0x2190..0x21FF || cp == 0x203C || cp == 0x2049 || cp == 0x2122 || cp == 0x2139 || cp in 0x3030..0x303D ||
            cp == 0x3297 || cp == 0x3299 || cp in 0x1F1E6..0x1F1FF

    private fun graphemes(s: String): List<String> {
        val it = BreakIterator.getCharacterInstance()
        it.setText(s)
        val out = mutableListOf<String>()
        var start = it.first()
        var end = it.next()
        while (end != BreakIterator.DONE) {
            out.add(s.substring(start, end))
            start = end
            end = it.next()
        }
        return out
    }

    fun isOnlyEmoji(body: String): Boolean {
        val chars = graphemes(body.filter { !it.isWhitespace() })
        return chars.isNotEmpty() && chars.size <= 6 && chars.all { g -> g.codePoints().anyMatch { isEmojiPoint(it) } }
    }

    fun isReactionEmoji(s: String): Boolean {
        if (s.isEmpty() || s.codePointCount(0, s.length) > 16) return false
        return s.codePoints().noneMatch { cp ->
            Character.isWhitespace(cp) || Character.getType(cp) == Character.CONTROL.toInt() ||
                (cp < 0x80 && Character.isLetter(cp)) || cp in 0x30..0x39
        }
    }
}
