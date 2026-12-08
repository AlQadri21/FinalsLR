package com.finals.lr.update

internal object MinimalJson {
    fun parse(input: String): Any? {
        val parser = Parser(input)
        val value = parser.readValue()
        parser.skipWhitespace()
        require(parser.isAtEnd()) { "Unexpected trailing JSON data at index ${parser.position}" }
        return value
    }

    @Suppress("UNCHECKED_CAST")
    fun asObject(value: Any?): Map<String, Any?>? = value as? Map<String, Any?>

    @Suppress("UNCHECKED_CAST")
    fun asArray(value: Any?): List<Any?>? = value as? List<Any?>

    private class Parser(private val source: String) {
        var position: Int = 0
            private set

        fun isAtEnd(): Boolean = position >= source.length

        fun skipWhitespace() {
            while (position < source.length && source[position].isJsonWhitespace()) {
                position++
            }
        }

        fun readValue(): Any? {
            skipWhitespace()
            require(!isAtEnd()) { "Unexpected end of JSON" }
            return when (val ch = source[position]) {
                '{' -> readObject()
                '[' -> readArray()
                '"' -> readString()
                't', 'f' -> readBoolean()
                'n' -> readNull()
                '-', in '0'..'9' -> readNumber()
                else -> throw IllegalArgumentException("Unexpected JSON character '$ch' at index $position")
            }
        }

        private fun readObject(): Map<String, Any?> {
            expect('{')
            skipWhitespace()
            val map = LinkedHashMap<String, Any?>()
            if (peek() == '}') {
                position++
                return map
            }
            while (true) {
                skipWhitespace()
                require(peek() == '"') { "Expected JSON object key at index $position" }
                val key = readString()
                skipWhitespace()
                expect(':')
                val value = readValue()
                map[key] = value
                skipWhitespace()
                when (peek()) {
                    ',' -> position++
                    '}' -> {
                        position++
                        return map
                    }
                    else -> throw IllegalArgumentException("Expected ',' or '}' in JSON object at index $position")
                }
            }
        }

        private fun readArray(): List<Any?> {
            expect('[')
            skipWhitespace()
            val list = ArrayList<Any?>()
            if (peek() == ']') {
                position++
                return list
            }
            while (true) {
                list += readValue()
                skipWhitespace()
                when (peek()) {
                    ',' -> position++
                    ']' -> {
                        position++
                        return list
                    }
                    else -> throw IllegalArgumentException("Expected ',' or ']' in JSON array at index $position")
                }
            }
        }

        private fun readString(): String {
            expect('"')
            val out = StringBuilder()
            while (position < source.length) {
                val ch = source[position++]
                when (ch) {
                    '"' -> return out.toString()
                    '\\' -> {
                        require(position < source.length) { "Unterminated escape in JSON string" }
                        val esc = source[position++]
                        when (esc) {
                            '"' -> out.append('"')
                            '\\' -> out.append('\\')
                            '/' -> out.append('/')
                            'b' -> out.append('\b')
                            'f' -> out.append('\u000C')
                            'n' -> out.append('\n')
                            'r' -> out.append('\r')
                            't' -> out.append('\t')
                            'u' -> {
                                require(position + 4 <= source.length) { "Invalid unicode escape in JSON string" }
                                val hex = source.substring(position, position + 4)
                                position += 4
                                out.append(hex.toInt(16).toChar())
                            }
                            else -> throw IllegalArgumentException("Invalid JSON escape '\\$esc'")
                        }
                    }
                    else -> {
                        require(ch.code >= 0x20) { "Unescaped control char in JSON string" }
                        out.append(ch)
                    }
                }
            }
            throw IllegalArgumentException("Unterminated JSON string")
        }

        private fun readBoolean(): Boolean = if (source.startsWith("true", position)) {
            position += 4
            true
        } else if (source.startsWith("false", position)) {
            position += 5
            false
        } else {
            throw IllegalArgumentException("Invalid JSON boolean at index $position")
        }

        private fun readNull(): Any? {
            require(source.startsWith("null", position)) { "Invalid JSON token at index $position" }
            position += 4
            return null
        }

        private fun readNumber(): Number {
            val start = position
            if (peek() == '-') position++
            require(position < source.length && source[position] in '0'..'9') {
                "Invalid JSON number at index $start"
            }
            if (source[position] == '0') {
                position++
            } else {
                while (position < source.length && source[position] in '0'..'9') position++
            }
            var isFloating = false
            if (position < source.length && source[position] == '.') {
                isFloating = true
                position++
                require(position < source.length && source[position] in '0'..'9') {
                    "Invalid JSON fraction at index $position"
                }
                while (position < source.length && source[position] in '0'..'9') position++
            }
            if (position < source.length && (source[position] == 'e' || source[position] == 'E')) {
                isFloating = true
                position++
                if (position < source.length && (source[position] == '+' || source[position] == '-')) position++
                require(position < source.length && source[position] in '0'..'9') {
                    "Invalid JSON exponent at index $position"
                }
                while (position < source.length && source[position] in '0'..'9') position++
            }
            val token = source.substring(start, position)
            return if (isFloating) {
                token.toDouble()
            } else {
                token.toLongOrNull() ?: token.toDouble()
            }
        }

        private fun expect(expected: Char) {
            require(position < source.length && source[position] == expected) {
                "Expected '$expected' at index $position"
            }
            position++
        }

        private fun peek(): Char? = source.getOrNull(position)

        private fun Char.isJsonWhitespace(): Boolean =
            this == ' ' || this == '\n' || this == '\r' || this == '\t'
    }
}

internal fun Map<String, Any?>.stringOrNull(key: String): String? = this[key] as? String

internal fun Map<String, Any?>.longOrNull(key: String): Long? = (this[key] as? Number)?.toLong()

internal fun Map<String, Any?>.intOrNull(key: String): Int? = (this[key] as? Number)?.toInt()

internal fun Map<String, Any?>.floatOrNull(key: String): Float? = (this[key] as? Number)?.toFloat()
