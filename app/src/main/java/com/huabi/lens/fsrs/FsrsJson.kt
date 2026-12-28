package com.huabi.lens.fsrs

import java.util.Locale

private typealias JsonObject = Map<String, Any?>

/**
 * Dependency-free JSON codec for the plain FSRS-7 data models
 * ([CardState], [ReviewLog], [Parameters], [SchedulingInfo]).
 *
 * The app already ships kotlinx.serialization and org.json, but the FSRS core
 * is pure Kotlin with no Android or serialization-plugin dependency so it can
 * be unit-tested on a plain JVM and reused from any storage layer. This codec
 * is a small, strict RFC 8259 reader/writer for exactly the shapes the models
 * produce:
 *
 *  - enums are encoded as their names (`"NEW"`, `"AGAIN"`, ...);
 *  - timestamps are JSON integers (epoch milliseconds); fractional days are
 *    JSON numbers (`Double.toString` form);
 *  - unknown keys are ignored when decoding, missing optional keys fall back
 *    to the model defaults, and malformed JSON or wrong types throw
 *    [IllegalArgumentException];
 *  - [decodeParameters] validates through [Parameters.of]; pass `clip = true`
 *    to adapt an out-of-bounds stored vector instead.
 *
 * Example [CardState]:
 * `{"cardId":"ja|猫","state":"REVIEW","stability":4.77,"stabilityFast":3.14,"difficulty":3.53,"dueAtMs":1700000000000,"lastReviewedAtMs":1699587200000,"lastRating":"GOOD","reps":1,"lapses":0,"learningStep":0,"scheduledDays":4.77,"createdAtMs":1699587200000}`
 */
object FsrsJson {

    // ------------------------------------------------------------- CardState

    fun encodeCardState(card: CardState): String = buildString {
        append('{')
        append("\"cardId\":").append(quote(card.cardId)).append(',')
        append("\"state\":").append(quote(card.state.name)).append(',')
        append("\"stability\":").append(number(card.stability)).append(',')
        append("\"stabilityFast\":").append(number(card.stabilityFast)).append(',')
        append("\"difficulty\":").append(number(card.difficulty)).append(',')
        append("\"dueAtMs\":").append(card.dueAtMs).append(',')
        append("\"lastReviewedAtMs\":").append(card.lastReviewedAtMs?.toString() ?: "null").append(',')
        append("\"lastRating\":").append(card.lastRating?.let { quote(it.name) } ?: "null").append(',')
        append("\"reps\":").append(card.reps).append(',')
        append("\"lapses\":").append(card.lapses).append(',')
        append("\"learningStep\":").append(card.learningStep).append(',')
        append("\"scheduledDays\":").append(number(card.scheduledDays)).append(',')
        append("\"createdAtMs\":").append(card.createdAtMs)
        append('}')
    }

    fun decodeCardState(json: String): CardState =
        decodeCardStateObject(asObject(Parser(json).parse(), "CardState"))

    private fun decodeCardStateObject(obj: JsonObject): CardState {
        val state = obj.stringOrNull("state")?.let { raw ->
            FsrsState.parseOrNull(raw) ?: throw IllegalArgumentException("Unknown FsrsState '$raw'")
        } ?: FsrsState.NEW
        val lastRating = obj.stringOrNull("lastRating")?.let { raw ->
            Rating.parseOrNull(raw) ?: throw IllegalArgumentException("Unknown Rating '$raw'")
        }
        return CardState(
            cardId = obj.string("cardId", ""),
            state = state,
            stability = obj.double("stability", 0.0),
            stabilityFast = obj.double("stabilityFast", 0.0),
            difficulty = obj.double("difficulty", 0.0),
            dueAtMs = obj.long("dueAtMs", 0L),
            lastReviewedAtMs = obj.longOrNull("lastReviewedAtMs"),
            lastRating = lastRating,
            reps = obj.int("reps", 0),
            lapses = obj.int("lapses", 0),
            learningStep = obj.int("learningStep", 0),
            scheduledDays = obj.double("scheduledDays", 0.0),
            createdAtMs = obj.long("createdAtMs", 0L),
        )
    }

    // -------------------------------------------------------------- ReviewLog

    fun encodeReviewLog(log: ReviewLog): String = encodeReviewLogObject(log)

    fun decodeReviewLog(json: String): ReviewLog =
        decodeReviewLogObject(asObject(Parser(json).parse(), "ReviewLog"))

    private fun encodeReviewLogObject(log: ReviewLog): String = buildString {
        append('{')
        append("\"cardId\":").append(quote(log.cardId)).append(',')
        append("\"rating\":").append(quote(log.rating.name)).append(',')
        append("\"reviewedAtMs\":").append(log.reviewedAtMs).append(',')
        append("\"elapsedDays\":").append(number(log.elapsedDays)).append(',')
        append("\"scheduledDays\":").append(number(log.scheduledDays)).append(',')
        append("\"stateBefore\":").append(quote(log.stateBefore.name)).append(',')
        append("\"stateAfter\":").append(quote(log.stateAfter.name)).append(',')
        append("\"learningStepBefore\":").append(log.learningStepBefore).append(',')
        append("\"learningStepAfter\":").append(log.learningStepAfter).append(',')
        append("\"stabilityBefore\":").append(number(log.stabilityBefore)).append(',')
        append("\"stabilityFastBefore\":").append(number(log.stabilityFastBefore)).append(',')
        append("\"difficultyBefore\":").append(number(log.difficultyBefore)).append(',')
        append("\"stabilityAfter\":").append(number(log.stabilityAfter)).append(',')
        append("\"stabilityFastAfter\":").append(number(log.stabilityFastAfter)).append(',')
        append("\"difficultyAfter\":").append(number(log.difficultyAfter)).append(',')
        append("\"retrievabilityBefore\":").append(log.retrievabilityBefore?.let { number(it) } ?: "null").append(',')
        append("\"fuzzed\":").append(log.fuzzed)
        append('}')
    }

    private fun decodeReviewLogObject(obj: JsonObject): ReviewLog {
        val rawRating = obj.stringOrNull("rating")
            ?: throw IllegalArgumentException("ReviewLog requires a 'rating' field")
        val rating = Rating.parseOrNull(rawRating)
            ?: throw IllegalArgumentException("Unknown Rating '$rawRating'")
        return ReviewLog(
            cardId = obj.string("cardId", ""),
            rating = rating,
            reviewedAtMs = obj.long("reviewedAtMs", 0L),
            elapsedDays = obj.double("elapsedDays", 0.0),
            scheduledDays = obj.double("scheduledDays", 0.0),
            stateBefore = obj.state("stateBefore", FsrsState.NEW),
            stateAfter = obj.state("stateAfter", FsrsState.NEW),
            learningStepBefore = obj.int("learningStepBefore", 0),
            learningStepAfter = obj.int("learningStepAfter", 0),
            stabilityBefore = obj.double("stabilityBefore", 0.0),
            stabilityFastBefore = obj.double("stabilityFastBefore", 0.0),
            difficultyBefore = obj.double("difficultyBefore", 0.0),
            stabilityAfter = obj.double("stabilityAfter", 0.0),
            stabilityFastAfter = obj.double("stabilityFastAfter", 0.0),
            difficultyAfter = obj.double("difficultyAfter", 0.0),
            retrievabilityBefore = obj.doubleOrNull("retrievabilityBefore"),
            fuzzed = obj.boolean("fuzzed", false),
        )
    }

    // ------------------------------------------------------------- Parameters

    /** Encodes parameters as `{"weights":[w0,...,w33]}`. */
    fun encodeParameters(parameters: Parameters = Parameters.DEFAULT): String = buildString {
        append("{\"weights\":[")
        parameters.weights.forEachIndexed { index, weight ->
            if (index > 0) append(',')
            append(number(weight))
        }
        append("]}")
    }

    /**
     * Decodes `{"weights":[...]}` (or a bare `[...]` array) into [Parameters].
     * With `clip = false` the stored vector must already satisfy FSRS-7 bounds.
     */
    fun decodeParameters(json: String, clip: Boolean = false): Parameters {
        val root = Parser(json).parse()
        val list: List<*> = when (root) {
            is List<*> -> root
            is Map<*, *> -> (root["weights"] as? List<*>)
                ?: throw IllegalArgumentException("Parameters JSON object requires a 'weights' array")
            else -> throw IllegalArgumentException("Parameters JSON must be an object with 'weights' or a bare array")
        }
        val weights = list.mapIndexed { index, value ->
            val number = value as? Number
                ?: throw IllegalArgumentException("Parameter at index $index must be a number")
            number.toDouble()
        }
        return Parameters.of(weights, clip)
    }

    // ---------------------------------------------------------- SchedulingInfo

    fun encodeSchedulingInfo(info: SchedulingInfo): String = buildString {
        append("{\"card\":")
        append(encodeCardState(info.card))
        append(",\"reviewLog\":")
        append(info.reviewLog?.let { encodeReviewLogObject(it) } ?: "null")
        append(",\"fuzzed\":").append(info.fuzzed)
        append('}')
    }

    fun decodeSchedulingInfo(json: String): SchedulingInfo {
        val obj = asObject(Parser(json).parse(), "SchedulingInfo")
        val cardObj = asObject(
            obj["card"] ?: throw IllegalArgumentException("SchedulingInfo requires 'card'"),
            "SchedulingInfo.card",
        )
        val card = decodeCardStateObject(cardObj)
        val reviewLog = when (val raw = obj["reviewLog"]) {
            null -> null
            is Map<*, *> -> decodeReviewLogObject(asObject(raw, "SchedulingInfo.reviewLog"))
            else -> throw IllegalArgumentException("SchedulingInfo.reviewLog must be an object or null")
        }
        return SchedulingInfo(card = card, reviewLog = reviewLog, fuzzed = obj.boolean("fuzzed", false))
    }

    // ---------------------------------------------------------------- helpers

    @Suppress("UNCHECKED_CAST")
    private fun asObject(value: Any?, what: String): JsonObject =
        value as? Map<String, Any?> ?: throw IllegalArgumentException("$what must be a JSON object")

    private fun quote(value: String): String = buildString(value.length + 2) {
        append('"')
        for (char in value) {
            when (char) {
                '"' -> append("\\\"")
                '\\' -> append("\\\\")
                '\b' -> append("\\b")
                '\u000C' -> append("\\f")
                '\n' -> append("\\n")
                '\r' -> append("\\r")
                '\t' -> append("\\t")
                else -> if (char < ' ') {
                    append(String.format(Locale.ROOT, "\\u%04x", char.code))
                } else {
                    append(char)
                }
            }
        }
        append('"')
    }

    private fun number(value: Double): String {
        require(value.isFinite()) { "Cannot encode non-finite number $value as JSON" }
        return java.lang.Double.toString(value)
    }

    private fun JsonObject.stringOrNull(key: String): String? {
        val value = this[key] ?: return null
        return value as? String ?: throw IllegalArgumentException("Field '$key' must be a string")
    }

    private fun JsonObject.string(key: String, default: String): String =
        if (!containsKey(key) || this[key] == null) default else stringOrNull(key)!!

    private fun JsonObject.state(key: String, default: FsrsState): FsrsState {
        val raw = stringOrNull(key) ?: return default
        return FsrsState.parseOrNull(raw) ?: throw IllegalArgumentException("Unknown FsrsState '$raw' in '$key'")
    }

    private fun JsonObject.double(key: String, default: Double): Double {
        if (!containsKey(key) || this[key] == null) return default
        return doubleOrNull(key)!!
    }

    private fun JsonObject.doubleOrNull(key: String): Double? {
        val value = this[key] ?: return null
        val number = value as? Number ?: throw IllegalArgumentException("Field '$key' must be a number")
        val result = number.toDouble()
        require(result.isFinite()) { "Field '$key' must be finite" }
        return result
    }

    private fun JsonObject.long(key: String, default: Long): Long {
        if (!containsKey(key) || this[key] == null) return default
        return longOrNull(key)!!
    }

    private fun JsonObject.longOrNull(key: String): Long? {
        val value = this[key] ?: return null
        val number = value as? Number ?: throw IllegalArgumentException("Field '$key' must be a number")
        return number.toLong()
    }

    private fun JsonObject.int(key: String, default: Int): Int {
        if (!containsKey(key) || this[key] == null) return default
        val value = this[key]
        val number = value as? Number ?: throw IllegalArgumentException("Field '$key' must be a number")
        return number.toInt()
    }

    private fun JsonObject.boolean(key: String, default: Boolean): Boolean {
        if (!containsKey(key) || this[key] == null) return default
        val value = this[key]
        return value as? Boolean ?: throw IllegalArgumentException("Field '$key' must be a boolean")
    }

    /** Minimal strict JSON reader: objects, arrays, strings, numbers, booleans, null. */
    private class Parser(private val text: String) {
        private var pos: Int = 0

        fun parse(): Any? {
            skipWhitespace()
            val value = parseValue(0)
            skipWhitespace()
            if (pos != text.length) fail("Unexpected trailing content at position $pos")
            return value
        }

        private fun parseValue(depth: Int): Any? {
            if (depth > MAX_DEPTH) fail("JSON nesting exceeds $MAX_DEPTH levels")
            if (pos >= text.length) fail("Unexpected end of JSON input")
            return when (val char = text[pos]) {
                '{' -> parseObject(depth)
                '[' -> parseArray(depth)
                '"' -> parseString()
                't' -> {
                    expectLiteral("true")
                    true
                }
                'f' -> {
                    expectLiteral("false")
                    false
                }
                'n' -> {
                    expectLiteral("null")
                    null
                }
                '-', in '0'..'9' -> parseNumber()
                else -> fail("Unexpected character '$char' at position $pos")
            }
        }

        private fun parseObject(depth: Int): Map<String, Any?> {
            pos++ // '{'
            val map = LinkedHashMap<String, Any?>()
            skipWhitespace()
            if (peek() == '}') {
                pos++
                return map
            }
            while (true) {
                skipWhitespace()
                if (peek() != '"') fail("Expected object key string at position $pos")
                val key = parseString()
                skipWhitespace()
                expect(':')
                skipWhitespace()
                map[key] = parseValue(depth + 1)
                skipWhitespace()
                when (peek()) {
                    ',' -> pos++
                    '}' -> {
                        pos++
                        return map
                    }
                    else -> fail("Expected ',' or '}' in object at position $pos")
                }
            }
        }

        private fun parseArray(depth: Int): List<Any?> {
            pos++ // '['
            val list = ArrayList<Any?>()
            skipWhitespace()
            if (peek() == ']') {
                pos++
                return list
            }
            while (true) {
                skipWhitespace()
                list.add(parseValue(depth + 1))
                skipWhitespace()
                when (peek()) {
                    ',' -> pos++
                    ']' -> {
                        pos++
                        return list
                    }
                    else -> fail("Expected ',' or ']' in array at position $pos")
                }
            }
        }

        private fun parseString(): String {
            pos++ // opening quote
            val builder = StringBuilder()
            while (pos < text.length) {
                val char = text[pos++]
                when {
                    char == '"' -> return builder.toString()
                    char == '\\' -> {
                        if (pos >= text.length) fail("Unterminated escape sequence")
                        when (val escape = text[pos++]) {
                            '"' -> builder.append('"')
                            '\\' -> builder.append('\\')
                            '/' -> builder.append('/')
                            'b' -> builder.append('\b')
                            'f' -> builder.append('\u000C')
                            'n' -> builder.append('\n')
                            'r' -> builder.append('\r')
                            't' -> builder.append('\t')
                            'u' -> {
                                if (pos + 4 > text.length) fail("Incomplete \\u escape at position $pos")
                                val hex = text.substring(pos, pos + 4)
                                val code = hex.toIntOrNull(16) ?: fail("Invalid \\u escape '$hex'")
                                builder.append(code.toChar())
                                pos += 4
                            }
                            else -> fail("Invalid escape '\\$escape' at position ${pos - 1}")
                        }
                    }
                    char < ' ' -> fail("Unescaped control character in string at position ${pos - 1}")
                    else -> builder.append(char)
                }
            }
            fail("Unterminated string literal")
        }

        private fun parseNumber(): Number {
            val start = pos
            if (peek() == '-') pos++
            if (pos >= text.length) fail("Incomplete number at position $start")
            when (val first = text[pos]) {
                '0' -> pos++
                in '1'..'9' -> {
                    pos++
                    while (pos < text.length && text[pos] in '0'..'9') pos++
                }
                else -> fail("Invalid number at position $start (unexpected '$first')")
            }
            var isInteger = true
            if (pos < text.length && text[pos] == '.') {
                isInteger = false
                pos++
                if (pos >= text.length || text[pos] !in '0'..'9') fail("Expected digits after decimal point at position $pos")
                while (pos < text.length && text[pos] in '0'..'9') pos++
            }
            if (pos < text.length && (text[pos] == 'e' || text[pos] == 'E')) {
                isInteger = false
                pos++
                if (pos < text.length && (text[pos] == '+' || text[pos] == '-')) pos++
                if (pos >= text.length || text[pos] !in '0'..'9') fail("Expected digits in exponent at position $pos")
                while (pos < text.length && text[pos] in '0'..'9') pos++
            }
            val token = text.substring(start, pos)
            if (isInteger) {
                token.toLongOrNull()?.let { return it }
            }
            val value = token.toDoubleOrNull() ?: fail("Invalid number '$token'")
            if (!value.isFinite()) fail("Number '$token' is out of range")
            return value
        }

        private fun expectLiteral(literal: String) {
            if (!text.startsWith(literal, pos)) fail("Expected '$literal' at position $pos")
            pos += literal.length
        }

        private fun expect(char: Char) {
            if (pos >= text.length || text[pos] != char) fail("Expected '$char' at position $pos")
            pos++
        }

        private fun peek(): Char = if (pos < text.length) text[pos] else '\u0000'

        private fun skipWhitespace() {
            while (pos < text.length) {
                when (text[pos]) {
                    ' ', '\t', '\n', '\r' -> pos++
                    else -> return
                }
            }
        }

        private fun fail(message: String): Nothing = throw IllegalArgumentException("Invalid JSON: $message")

        companion object {
            private const val MAX_DEPTH = 64
        }
    }
}
