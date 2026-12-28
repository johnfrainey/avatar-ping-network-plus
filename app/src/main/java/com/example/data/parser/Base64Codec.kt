package com.example.data.parser

/**
 * Pure-Kotlin Base64 decoder supporting standard and URL-safe alphabets, optional padding, and
 * ignoring ASCII whitespace. Works on all Android API levels (24+) and plain JVM tests.
 */
object Base64Codec {
    private val decodeTable = IntArray(128) { -1 }.apply {
        for (i in 0..25) {
            this['A'.code + i] = i
            this['a'.code + i] = i + 26
        }
        for (i in 0..9) {
            this['0'.code + i] = i + 52
        }
        this['+'.code] = 62
        this['-'.code] = 62
        this['/'.code] = 63
        this['_'.code] = 63
    }

    fun decodeToBytesOrNull(input: String): ByteArray? {
        if (input.isBlank()) return null
        val cleaned = StringBuilder(input.length)
        for (ch in input) {
            when {
                ch == ' ' || ch == '\n' || ch == '\r' || ch == '\t' -> continue
                ch == '=' -> break
                ch.code >= 128 || decodeTable[ch.code] == -1 -> return null
                else -> cleaned.append(ch)
            }
        }
        if (cleaned.isEmpty()) return null
        if (cleaned.length % 4 == 1) return null

        val out = ByteArray((cleaned.length * 6) / 8)
        var outIndex = 0
        var buffer = 0
        var bitsCollected = 0

        for (i in 0 until cleaned.length) {
            val value = decodeTable[cleaned[i].code]
            buffer = (buffer shl 6) or value
            bitsCollected += 6
            if (bitsCollected >= 8) {
                bitsCollected -= 8
                if (outIndex < out.size) {
                    out[outIndex++] = ((buffer shr bitsCollected) and 0xFF).toByte()
                }
            }
        }
        return if (outIndex == out.size) out else out.copyOf(outIndex)
    }

    fun decodeToStringOrNull(input: String): String? {
        val bytes = decodeToBytesOrNull(input) ?: return null
        return try {
            String(bytes, Charsets.UTF_8)
        } catch (_: Exception) {
            null
        }
    }
}
