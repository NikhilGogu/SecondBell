package phd.nikhil.secondbell.news.core

/** A parsed JSON value. Numbers keep their literal, so 3, 3.0 and 3e0 stay distinguishable. */
internal sealed interface JsonValue

internal data class JsonObject(val fields: Map<String, JsonValue>) : JsonValue

internal data class JsonArray(val items: List<JsonValue>) : JsonValue

internal data class JsonString(val value: String) : JsonValue

internal data class JsonNumber(val literal: String) : JsonValue {
    /** The value when [literal] is a plain integer that fits a [Long], otherwise null. */
    fun wholeOrNull(): Long? = if (literal.any { it in FRACTION_OR_EXPONENT }) null else literal.toLongOrNull()
}

internal data class JsonBoolean(val value: Boolean) : JsonValue

internal data object JsonNull : JsonValue

internal class MalformedJsonException(message: String) : Exception(message)

/**
 * Parses [text] as exactly one RFC 8259 JSON value and refuses anything a lenient parser would
 * guess at: comments, trailing commas, repeated field names, a byte order mark and content after
 * the value. Nesting stops at [MAX_DEPTH] levels, far beyond any desk, so hostile input cannot
 * exhaust the stack.
 */
internal fun parseJson(text: String): JsonValue = JsonParser(text).document()

private const val MAX_DEPTH = 16
private const val WHITESPACE = " \t\n\r"
private const val FRACTION_OR_EXPONENT = ".eE"
private const val NUMBER_CHARS = "+-.0123456789eE"
private val NUMBER = Regex("""-?(0|[1-9][0-9]*)(\.[0-9]+)?([eE][+-]?[0-9]+)?""")
private val KEYWORDS = mapOf("true" to JsonBoolean(true), "false" to JsonBoolean(false), "null" to JsonNull)

private class JsonParser(private val text: String) {
    private var position = 0

    fun document(): JsonValue {
        val value = value(depth = 1)
        skipWhitespace()
        if (position < text.length) fail("unexpected content after the value")
        return value
    }

    private fun value(depth: Int): JsonValue {
        if (depth > MAX_DEPTH) fail("values nested too deeply")
        skipWhitespace()
        val first = text.getOrNull(position) ?: fail("expected a value")
        return when (first) {
            '{' -> jsonObject(depth)
            '[' -> jsonArray(depth)
            '"' -> JsonString(string())
            '-', in '0'..'9' -> number()
            else -> keyword()
        }
    }

    private fun jsonObject(depth: Int): JsonObject {
        expect('{')
        val fields = LinkedHashMap<String, JsonValue>()
        if (!consumeIf('}')) {
            do {
                skipWhitespace()
                if (text.getOrNull(position) != '"') fail("expected a field name")
                val name = string()
                if (name in fields) fail("repeated field name")
                expect(':')
                fields[name] = value(depth + 1)
            } while (consumeIf(','))
            expect('}')
        }
        return JsonObject(fields)
    }

    private fun jsonArray(depth: Int): JsonArray {
        expect('[')
        val items = mutableListOf<JsonValue>()
        if (!consumeIf(']')) {
            do {
                items += value(depth + 1)
            } while (consumeIf(','))
            expect(']')
        }
        return JsonArray(items)
    }

    /** Reads a string from its opening quote, which the caller has seen. */
    private fun string(): String {
        position++
        val out = StringBuilder()
        while (true) {
            when (val char = text.getOrNull(position++) ?: fail("unterminated string")) {
                '"' -> return out.toString()
                '\\' -> out.append(escaped())
                in '\u0000'..'\u001f' -> fail("control character in a string")
                else -> out.append(char)
            }
        }
    }

    private fun escaped(): Char = when (text.getOrNull(position++)) {
        '"' -> '"'
        '\\' -> '\\'
        '/' -> '/'
        'b' -> '\b'
        'f' -> '\u000C'
        'n' -> '\n'
        'r' -> '\r'
        't' -> '\t'
        'u' -> unicodeEscape()
        else -> fail("unknown escape")
    }

    private fun unicodeEscape(): Char {
        val digits = text.substring(position, minOf(position + 4, text.length))
        if (digits.length < 4 || !digits.all(::isHexDigit)) fail("malformed unicode escape")
        position += 4
        return digits.toInt(16).toChar()
    }

    private fun number(): JsonNumber {
        val start = position
        while (position < text.length && text[position] in NUMBER_CHARS) position++
        val literal = text.substring(start, position)
        if (!NUMBER.matches(literal)) fail("malformed number")
        return JsonNumber(literal)
    }

    private fun keyword(): JsonValue {
        val (word, value) = KEYWORDS.entries.firstOrNull { text.startsWith(it.key, position) } ?: fail("expected a value")
        position += word.length
        return value
    }

    /** Skips whitespace, then consumes [char] if it comes next. */
    private fun consumeIf(char: Char): Boolean {
        skipWhitespace()
        if (text.getOrNull(position) != char) return false
        position++
        return true
    }

    private fun expect(char: Char) {
        if (!consumeIf(char)) fail("expected '$char'")
    }

    private fun skipWhitespace() {
        while (position < text.length && text[position] in WHITESPACE) position++
    }

    private fun fail(problem: String): Nothing = throw MalformedJsonException("$problem at character ${position + 1}")
}

private fun isHexDigit(char: Char) = char in '0'..'9' || char in 'a'..'f' || char in 'A'..'F'
