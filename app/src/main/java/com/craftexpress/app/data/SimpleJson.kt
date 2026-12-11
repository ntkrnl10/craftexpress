package com.craftexpress.app.data

import java.io.File
import java.io.IOException

/**
 * Lightweight pure-Kotlin JSON & atomic file helper so local repositories stay
 * 100% deterministic and unit-testable on the JVM without Android `org.json` stubs.
 */
internal object SimpleJson {

    fun escape(value: String): String = buildString(value.length + 4) {
        for (ch in value) {
            when (ch) {
                '"' -> append("\\\"")
                '\\' -> append("\\\\")
                '\b' -> append("\\b")
                '\u000C' -> append("\\f")
                '\n' -> append("\\n")
                '\r' -> append("\\r")
                '\t' -> append("\\t")
                else -> if (ch.code < 0x20) {
                    append("\\u").append(ch.code.toString(16).padStart(4, '0'))
                } else {
                    append(ch)
                }
            }
        }
    }

    fun writeTextAtomically(targetFile: File, payload: String) {
        val parent = targetFile.parentFile
        if (parent != null && !parent.exists()) {
            parent.mkdirs()
        }
        val tempFile = File(targetFile.parentFile, "${targetFile.name}.tmp")
        tempFile.writeText(payload, Charsets.UTF_8)
        if (targetFile.exists() && !targetFile.delete()) {
            tempFile.delete()
            throw IOException("Failed to replace file '${targetFile.name}'")
        }
        if (!tempFile.renameTo(targetFile)) {
            targetFile.writeText(payload, Charsets.UTF_8)
            tempFile.delete()
        }
    }

    fun parseObject(raw: String): Map<String, Any?> = Parser(raw).readObjectComplete()

    private class Parser(private val input: String) {
        private var index = 0

        fun readObjectComplete(): Map<String, Any?> {
            skipWhitespace()
            val obj = readObject()
            skipWhitespace()
            return obj
        }

        private fun readObject(): Map<String, Any?> {
            expect('{')
            val map = LinkedHashMap<String, Any?>()
            skipWhitespace()
            if (peek() == '}') {
                index++
                return map
            }
            while (true) {
                skipWhitespace()
                val key = readString()
                skipWhitespace()
                expect(':')
                val value = readValue()
                map[key] = value
                skipWhitespace()
                when (peek()) {
                    ',' -> index++
                    '}' -> {
                        index++
                        return map
                    }
                    else -> throw IllegalArgumentException("Expected ',' or '}' at position $index")
                }
            }
        }

        private fun readValue(): Any? {
            skipWhitespace()
            return when (val ch = peek()) {
                '{' -> readObject()
                '[' -> readArray()
                '"' -> readString()
                't' -> readLiteral("true", true)
                'f' -> readLiteral("false", false)
                'n' -> readLiteral("null", null)
                '-', in '0'..'9' -> readNumber()
                else -> throw IllegalArgumentException("Unexpected '$ch' at position $index")
            }
        }

        private fun readArray(): List<Any?> {
            expect('[')
            val list = ArrayList<Any?>()
            skipWhitespace()
            if (peek() == ']') {
                index++
                return list
            }
            while (true) {
                list += readValue()
                skipWhitespace()
                when (peek()) {
                    ',' -> index++
                    ']' -> {
                        index++
                        return list
                    }
                    else -> throw IllegalArgumentException("Expected ',' or ']' at position $index")
                }
            }
        }

        private fun readString(): String {
            expect('"')
            val sb = StringBuilder()
            while (index < input.length) {
                val ch = input[index++]
                if (ch == '"') return sb.toString()
                if (ch == '\\') {
                    if (index >= input.length) throw IllegalArgumentException("Unterminated escape")
                    when (val esc = input[index++]) {
                        '"' -> sb.append('"')
                        '\\' -> sb.append('\\')
                        '/' -> sb.append('/')
                        'b' -> sb.append('\b')
                        'f' -> sb.append('\u000C')
                        'n' -> sb.append('\n')
                        'r' -> sb.append('\r')
                        't' -> sb.append('\t')
                        'u' -> {
                            val hex = input.substring(index, index + 4)
                            index += 4
                            sb.append(hex.toInt(16).toChar())
                        }
                        else -> throw IllegalArgumentException("Invalid escape '\\$esc'")
                    }
                } else {
                    sb.append(ch)
                }
            }
            throw IllegalArgumentException("Unterminated string")
        }

        private fun readNumber(): Number {
            val start = index
            if (input[index] == '-') index++
            while (index < input.length && input[index] in '0'..'9') index++
            var isFloating = false
            if (index < input.length && input[index] == '.') {
                isFloating = true
                index++
                while (index < input.length && input[index] in '0'..'9') index++
            }
            val token = input.substring(start, index)
            return if (isFloating) token.toDouble() else token.toLong()
        }

        private fun readLiteral(expected: String, value: Any?): Any? {
            if (!input.startsWith(expected, index)) {
                throw IllegalArgumentException("Expected '$expected' at position $index")
            }
            index += expected.length
            return value
        }

        private fun skipWhitespace() {
            while (index < input.length && input[index].isWhitespace()) {
                index++
            }
        }

        private fun expect(ch: Char) {
            if (index >= input.length || input[index] != ch) {
                throw IllegalArgumentException("Expected '$ch' at position $index")
            }
            index++
        }

        private fun peek(): Char {
            if (index >= input.length) throw IllegalArgumentException("Unexpected end of JSON")
            return input[index]
        }
    }
}
