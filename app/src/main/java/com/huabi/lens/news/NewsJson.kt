package com.huabi.lens.news

/**
 * Thrown when a JSON document is malformed. Feed parsers translate this into a
 * normal load error so cached content can still be shown.
 */
class NewsJsonException(message: String) : Exception(message)

/**
 * Tiny dependency-free JSON reader/writer for the News cache and the NHK Easy
 * list. Keeping it in pure Kotlin means the whole News data layer (and its
 * tests) runs on a plain JVM without android.jar stubs or org.json.
 *
 * Supported values: Map<String, Any?>, List<Any?>, String, Long, Double,
 * Boolean and null.
 */
object NewsJson {

    fun parse(text: String): Any? {
        val cleaned = text.removePrefix("\uFEFF")
        return Parser(cleaned).parseDocument()
    }

    fun stringify(value: Any?): String = StringBuilder(256).also { write(it, value) }.toString()

    private class Parser(private val src: String) {
        private var pos = 0
        private var depth = 0

        fun parseDocument(): Any? {
            skipWhitespace()
            val value = parseValue()
            skipWhitespace()
            if (pos < src.length) throw NewsJsonException("Trailing content at position $pos")
            return value
        }

        private fun parseValue(): Any? {
            skipWhitespace()
            if (pos >= src.length) throw NewsJsonException("Unexpected end of JSON")
            return when (val c = src[pos]) {
                '{' -> parseObject()
                '[' -> parseArray()
                '"' -> parseString()
                't' -> { expectLiteral("true"); true }
                'f' -> { expectLiteral("false"); false }
                'n' -> { expectLiteral("null"); null }
                else -> if (c == '-' || c.isDigit()) parseNumber() else throw NewsJsonException("Unexpected '$c' at $pos")
            }
        }

        private fun parseObject(): Map<String, Any?> {
            if (++depth > 64) throw NewsJsonException("JSON nesting too deep")
            pos++ // {
            val out = LinkedHashMap<String, Any?>()
            skipWhitespace()
            if (peek() == '}') {
                pos++
                depth--
                return out
            }
            while (true) {
                skipWhitespace()
                if (peek() != '"') throw NewsJsonException("Expected object key at $pos")
                val key = parseString()
                skipWhitespace()
                if (peek() != ':') throw NewsJsonException("Expected ':' at $pos")
                pos++
                out[key] = parseValue()
                skipWhitespace()
                when (peek()) {
                    ',' -> pos++
                    '}' -> {
                        pos++
                        depth--
                        return out
                    }
                    else -> throw NewsJsonException("Expected ',' or '}' at $pos")
                }
            }
        }

        private fun parseArray(): List<Any?> {
            if (++depth > 64) throw NewsJsonException("JSON nesting too deep")
            pos++ // [
            val out = ArrayList<Any?>()
            skipWhitespace()
            if (peek() == ']') {
                pos++
                depth--
                return out
            }
            while (true) {
                out.add(parseValue())
                skipWhitespace()
                when (peek()) {
                    ',' -> pos++
                    ']' -> {
                        pos++
                        depth--
                        return out
                    }
                    else -> throw NewsJsonException("Expected ',' or ']' at $pos")
                }
            }
        }

        private fun parseString(): String {
            pos++ // opening quote
            val sb = StringBuilder()
            while (pos < src.length) {
                val c = src[pos++]
                when (c) {
                    '"' -> return sb.toString()
                    '\\' -> {
                        if (pos >= src.length) throw NewsJsonException("Unterminated escape")
                        when (val e = src[pos++]) {
                            '"' -> sb.append('"')
                            '\\' -> sb.append('\\')
                            '/' -> sb.append('/')
                            'b' -> sb.append('\b')
                            'f' -> sb.append('\u000C')
                            'n' -> sb.append('\n')
                            'r' -> sb.append('\r')
                            't' -> sb.append('\t')
                            'u' -> {
                                if (pos + 4 > src.length) throw NewsJsonException("Bad unicode escape")
                                val hex = src.substring(pos, pos + 4)
                                val code = hex.toIntOrNull(16) ?: throw NewsJsonException("Bad unicode escape $hex")
                                sb.append(code.toChar())
                                pos += 4
                            }
                            else -> throw NewsJsonException("Unknown escape \\$e")
                        }
                    }
                    else -> sb.append(c)
                }
            }
            throw NewsJsonException("Unterminated string")
        }

        private fun parseNumber(): Any {
            val start = pos
            if (peek() == '-') pos++
            while (pos < src.length && src[pos].isDigit()) pos++
            var floating = false
            if (peek() == '.') {
                floating = true
                pos++
                while (pos < src.length && src[pos].isDigit()) pos++
            }
            if (peek() == 'e' || peek() == 'E') {
                floating = true
                pos++
                if (peek() == '+' || peek() == '-') pos++
                while (pos < src.length && src[pos].isDigit()) pos++
            }
            val raw = src.substring(start, pos)
            if (raw.isEmpty() || raw == "-") throw NewsJsonException("Bad number at $start")
            if (!floating) raw.toLongOrNull()?.let { return it }
            return raw.toDoubleOrNull() ?: throw NewsJsonException("Bad number $raw")
        }

        private fun expectLiteral(literal: String) {
            if (!src.startsWith(literal, pos)) throw NewsJsonException("Expected $literal at $pos")
            pos += literal.length
        }

        private fun peek(): Char = if (pos < src.length) src[pos] else '\u0000'

        private fun skipWhitespace() {
            while (pos < src.length) {
                val c = src[pos]
                if (c == ' ' || c == '\n' || c == '\r' || c == '\t') pos++ else break
            }
        }
    }

    private fun write(sb: StringBuilder, value: Any?) {
        when (value) {
            null -> sb.append("null")
            is String -> writeString(sb, value)
            is Boolean -> sb.append(if (value) "true" else "false")
            is Int, is Long -> sb.append(value.toString())
            is Float, is Double -> {
                val d = value.toString().toDoubleOrNull()
                if (d != null && d.isFinite()) sb.append(value.toString()) else sb.append("null")
            }
            is Number -> sb.append(value.toString())
            is Map<*, *> -> {
                sb.append('{')
                var first = true
                for ((k, v) in value) {
                    if (!first) sb.append(',')
                    first = false
                    writeString(sb, k?.toString() ?: "")
                    sb.append(':')
                    write(sb, v)
                }
                sb.append('}')
            }
            is Iterable<*> -> {
                sb.append('[')
                var first = true
                for (item in value) {
                    if (!first) sb.append(',')
                    first = false
                    write(sb, item)
                }
                sb.append(']')
            }
            is Array<*> -> write(sb, value.toList())
            else -> writeString(sb, value.toString())
        }
    }

    private fun writeString(sb: StringBuilder, s: String) {
        sb.append('"')
        for (c in s) {
            when (c) {
                '"' -> sb.append("\\\"")
                '\\' -> sb.append("\\\\")
                '\n' -> sb.append("\\n")
                '\r' -> sb.append("\\r")
                '\t' -> sb.append("\\t")
                '\b' -> sb.append("\\b")
                '\u000C' -> sb.append("\\f")
                else -> if (c.code < 0x20) sb.append("\\u%04x".format(c.code)) else sb.append(c)
            }
        }
        sb.append('"')
    }
}

@Suppress("UNCHECKED_CAST")
fun Any?.jsonMap(): Map<String, Any?>? = this as? Map<String, Any?>

fun Any?.jsonList(): List<Any?>? = this as? List<Any?>

fun Any?.jsonString(): String? = when (this) {
    null -> null
    is String -> this
    is Number, is Boolean -> this.toString()
    else -> null
}

fun Any?.jsonLong(): Long? = when (this) {
    null -> null
    is Number -> this.toLong()
    is String -> this.trim().toLongOrNull()
    else -> null
}

fun Any?.jsonBoolean(): Boolean? = when (this) {
    is Boolean -> this
    is String -> when (this.trim().lowercase()) {
        "true", "1", "yes" -> true
        "false", "0", "no" -> false
        else -> null
    }
    is Number -> this.toInt() != 0
    else -> null
}

/** First non-blank string among [keys]. */
fun Map<String, Any?>.firstString(vararg keys: String): String? {
    for (key in keys) {
        val v = this[key]?.jsonString()
        if (!v.isNullOrBlank()) return v
    }
    return null
}

/** First readable long among [keys] (also accepts numeric strings). */
fun Map<String, Any?>.firstLong(vararg keys: String): Long? {
    for (key in keys) {
        val v = this[key]?.jsonLong()
        if (v != null) return v
    }
    return null
}

fun Map<String, Any?>.boolOr(key: String, default: Boolean): Boolean = this[key]?.jsonBoolean() ?: default

/** Serialization of the News models to/from plain JSON maps. */
object NewsCodec {

    fun articleToMap(article: NewsArticle): Map<String, Any?> = linkedMapOf(
        "id" to article.id,
        "title" to article.title,
        "sourceId" to article.sourceId,
        "sourceName" to article.sourceName,
        "url" to article.url,
        "publishedAt" to article.publishedAt,
        "summary" to article.summary,
        "bodyHtml" to article.bodyHtml,
        "paragraphs" to article.paragraphs,
        "imageUrls" to article.imageUrls,
        "thumbnailUrl" to article.thumbnailUrl,
        "level" to article.level,
        "levelIsEstimate" to article.levelIsEstimate,
        "language" to article.language,
        "saved" to article.saved,
        "read" to article.read,
        "fetchedAt" to article.fetchedAt,
        "cachedAt" to article.cachedAt,
        "savedAt" to article.savedAt,
        "readAt" to article.readAt,
    )

    fun articleFromMap(map: Map<String, Any?>?): NewsArticle? {
        if (map == null) return null
        val id = map.firstString("id") ?: return null
        val title = map.firstString("title") ?: return null
        val paragraphs = map["paragraphs"]?.jsonList().orEmpty().mapNotNull { it.jsonString() }
        val images = map["imageUrls"]?.jsonList().orEmpty().mapNotNull { it.jsonString() }
        return NewsArticle(
            id = id,
            title = title,
            sourceId = map.firstString("sourceId").orEmpty(),
            sourceName = map.firstString("sourceName").orEmpty(),
            url = map.firstString("url").orEmpty(),
            publishedAt = map.firstLong("publishedAt"),
            summary = map.firstString("summary").orEmpty(),
            bodyHtml = map.firstString("bodyHtml").orEmpty(),
            paragraphs = paragraphs,
            imageUrls = images,
            thumbnailUrl = map.firstString("thumbnailUrl"),
            level = map.firstString("level") ?: "N3",
            levelIsEstimate = map.boolOr("levelIsEstimate", false),
            language = map.firstString("language") ?: "ja",
            saved = map.boolOr("saved", false),
            read = map.boolOr("read", false),
            fetchedAt = map.firstLong("fetchedAt") ?: 0L,
            cachedAt = map.firstLong("cachedAt") ?: 0L,
            savedAt = map.firstLong("savedAt"),
            readAt = map.firstLong("readAt"),
        )
    }

    fun sourceToMap(source: NewsSource): Map<String, Any?> = linkedMapOf(
        "id" to source.id,
        "name" to source.name,
        "url" to source.url,
        "language" to source.language,
        "level" to source.level,
        "levelNote" to source.levelNote,
        "kind" to source.kind.name,
        "homepageUrl" to source.homepageUrl,
        "attribution" to source.attribution,
        "builtIn" to source.builtIn,
    )

    fun sourceFromMap(map: Map<String, Any?>?): NewsSource? {
        if (map == null) return null
        val id = map.firstString("id") ?: return null
        val url = map.firstString("url") ?: return null
        val kind = runCatching { NewsSourceKind.valueOf(map.firstString("kind") ?: "RSS") }
            .getOrDefault(NewsSourceKind.RSS)
        return NewsSource(
            id = id,
            name = map.firstString("name") ?: id,
            url = url,
            language = map.firstString("language") ?: "ja",
            level = map.firstString("level") ?: "N3",
            levelNote = map.firstString("levelNote").orEmpty(),
            kind = kind,
            homepageUrl = map.firstString("homepageUrl").orEmpty(),
            attribution = map.firstString("attribution").orEmpty(),
            builtIn = map.boolOr("builtIn", false),
        )
    }

    fun wordToMap(word: SavedWord): Map<String, Any?> = linkedMapOf(
        "id" to word.id,
        "word" to word.word,
        "reading" to word.reading,
        "meaning" to word.meaning,
        "sentence" to word.sentence,
        "articleId" to word.articleId,
        "articleTitle" to word.articleTitle,
        "articleUrl" to word.articleUrl,
        "language" to word.language,
        "savedAt" to word.savedAt,
    )

    fun wordFromMap(map: Map<String, Any?>?): SavedWord? {
        if (map == null) return null
        val id = map.firstString("id") ?: return null
        val word = map.firstString("word") ?: return null
        return SavedWord(
            id = id,
            word = word,
            reading = map.firstString("reading").orEmpty(),
            meaning = map.firstString("meaning").orEmpty(),
            sentence = map.firstString("sentence").orEmpty(),
            articleId = map.firstString("articleId").orEmpty(),
            articleTitle = map.firstString("articleTitle").orEmpty(),
            articleUrl = map.firstString("articleUrl").orEmpty(),
            language = map.firstString("language") ?: "ja",
            savedAt = map.firstLong("savedAt") ?: 0L,
        )
    }

    fun progressToMap(progress: ArticleProgress): Map<String, Any?> = linkedMapOf(
        "sentenceIndex" to progress.sentenceIndex,
        "totalSentences" to progress.totalSentences,
        "updatedAt" to progress.updatedAt,
    )

    fun progressFromMap(map: Map<String, Any?>?): ArticleProgress? {
        if (map == null) return null
        return ArticleProgress(
            sentenceIndex = (map.firstLong("sentenceIndex") ?: 0L).toInt(),
            totalSentences = (map.firstLong("totalSentences") ?: 0L).toInt(),
            updatedAt = map.firstLong("updatedAt") ?: 0L,
        )
    }
}
