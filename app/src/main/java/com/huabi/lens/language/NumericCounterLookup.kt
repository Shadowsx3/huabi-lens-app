package com.huabi.lens.language

/**
 * Built-in Japanese number and counter understanding.
 *
 * This is a small, pure (Android-free) helper used when a numeric token has no
 * dictionary entry: OCR of game text routinely produces standalone digits such
 * as `3` next to `日`, or `47` next to `分`, and a plain dictionary lookup on
 * the digit alone finds nothing. The helper:
 *
 *  - parses ASCII digits, full-width digits and kanji numerals (`一`..`十`,
 *    `百`, `千`, `万`, `億`) into a numeric value;
 *  - recognises a numeral followed by a known Japanese counter (`3日`, `8月`,
 *    `9時`, `47分`, `2階`, `3人`, `1本`, ...), an ordinal prefix plus numeral
 *    (`第2`, optionally with a following counter like `第2回`), and standalone
 *    numerals;
 *  - produces hiragana readings (including the irregular/native readings for
 *    the first ten days, hours, months, ages, people and the common sound
 *    changes: `1本` いっぽん, `3人` さんにん, `2階` にかい, `47分`
 *    よんじゅうななふん, ...);
 *  - produces English and neutral Latin American Spanish glosses.
 *
 * Only digit runs, kanji numeral runs immediately followed by a known counter,
 * and `第` + numeral are recognised. Ordinary kanji words are never split by
 * [matchExact] (`一日中` is not a counter expression), and callers only use
 * this helper when the dictionary has no entry for the token.
 */
object NumericCounterLookup {

    enum class Kind { NUMBER, COUNTER, ORDINAL }

    /** Part-of-speech category used by UI layers to pick a localized label. */
    enum class Pos { NUMBER, NUMERAL, COUNTER }

    /**
     * One recognised numeric expression. [start]/[endExclusive] are offsets in
     * the string passed to [matchAt] / [findExpressions], or in the combined
     * `contextBefore + surface + contextAfter` text for [lookup].
     *
     * [reading] is the primary reading; [otherReadings] carries the remaining
     * accepted readings (for example `いちにち` for `1日`, `きゅうじ` for `9時`).
     */
    data class Match(
        val start: Int,
        val endExclusive: Int,
        val surface: String,
        val value: Long,
        val kind: Kind,
        val counter: String? = null,
        val counterKey: String? = null,
        val reading: String,
        val otherReadings: List<String> = emptyList(),
    ) {
        val primaryReading: String get() = reading
        val allReadings: List<String> get() = (listOf(reading) + otherReadings).distinct()
    }

    /** One definition row: [pos] are localized-label keys, [definition] is text. */
    data class Sense(val pos: List<Pos>, val definition: String)

    // ── Public API ─────────────────────────────────────────────────────────

    /** True for ASCII `0`-`9` and full-width `０`-`９`. */
    fun isDigitChar(c: Char): Boolean = c in '0'..'9' || c in '０'..'９'

    /**
     * Parses a standalone number: ASCII digits, full-width digits, or a kanji
     * numeral (`三`, `十`, `二十三`, `百`, `千`, `一万`, ...). Returns null for
     * anything else (including mixed text and malformed kanji numerals).
     */
    fun parseNumber(raw: String): Long? {
        if (raw.isEmpty()) return null
        if (raw.all { isDigitChar(it) }) return normalizeDigits(raw).toLongOrNull()
        if (raw.all { isKanjiNumeralChar(it) }) return parseKanjiNumber(raw)
        return null
    }

    /** Standard Japanese (on-yomi based) reading of a non-negative integer. */
    fun onReading(value: Long): String {
        if (value < 0L) return value.toString()
        if (value == 0L) return "ゼロ"
        if (value < 10_000L) return fourDigitReading(value.toInt())
        val units = longArrayOf(1_000_000_000_000L, 100_000_000L, 10_000L)
        val names = arrayOf("ちょう", "おく", "まん")
        val sb = StringBuilder()
        var rest = value
        for (i in units.indices) {
            val unit = units[i]
            val group = rest / unit
            rest %= unit
            if (group > 0L && group < 10_000L) {
                val g = group.toInt()
                val reading = if (g == 1000) "いっせん" else fourDigitReading(g)
                sb.append(reading).append(names[i])
            }
        }
        if (rest > 0L) sb.append(fourDigitReading(rest.toInt()))
        return sb.toString()
    }

    /** Native Japanese count for 1-10 (`ひとつ`..`とお`), null outside 1-10. */
    fun nativeCountReading(value: Long): String? = NATIVE_COUNTS[value]

    /** Primary standalone reading of [value] (on-yomi for digits). */
    fun standaloneReading(value: Long): String = standaloneReadingEntries(value).first().first

    /** All standalone readings of [value], primary first. */
    fun standaloneReadings(value: Long): List<String> = standaloneReadingEntries(value).map { it.first }

    /**
     * Matches a numeric expression starting exactly at [start] in [text].
     * Prefers a counter (`3日`), then `第` + numeral (`第2`, `第2回`), then a
     * standalone number (`3`). Returns null when no numeric run starts there.
     */
    fun matchAt(text: String, start: Int): Match? {
        if (start < 0 || start >= text.length) return null
        if (text[start] == '第') {
            val num = matchNumberAt(text, start + 1) ?: return null
            val counter = counterAt(text, num.endExclusive)
            if (counter != null) {
                val readings = counterReadings(counter.key, num.value).map { "だい$it" }.distinct()
                if (readings.isNotEmpty()) {
                    return Match(
                        start = start,
                        endExclusive = counter.endExclusive,
                        surface = text.substring(start, counter.endExclusive),
                        value = num.value,
                        kind = Kind.ORDINAL,
                        counter = counter.surface,
                        counterKey = counter.key,
                        reading = readings.first(),
                        otherReadings = readings.drop(1),
                    )
                }
            }
            val readings = ordinalBaseReadings(num.value).map { "だい$it" }.distinct()
            return Match(
                start = start,
                endExclusive = num.endExclusive,
                surface = text.substring(start, num.endExclusive),
                value = num.value,
                kind = Kind.ORDINAL,
                counter = null,
                counterKey = null,
                reading = readings.first(),
                otherReadings = readings.drop(1),
            )
        }
        val num = matchNumberAt(text, start) ?: return null
        val counter = counterAt(text, num.endExclusive)
        if (counter != null) {
            val readings = counterReadings(counter.key, num.value)
            if (readings.isNotEmpty()) {
                return Match(
                    start = start,
                    endExclusive = counter.endExclusive,
                    surface = text.substring(start, counter.endExclusive),
                    value = num.value,
                    kind = Kind.COUNTER,
                    counter = counter.surface,
                    counterKey = counter.key,
                    reading = readings.first(),
                    otherReadings = readings.drop(1),
                )
            }
        }
        val entries = standaloneReadingEntries(num.value)
        return Match(
            start = start,
            endExclusive = num.endExclusive,
            surface = text.substring(start, num.endExclusive),
            value = num.value,
            kind = Kind.NUMBER,
            counter = null,
            counterKey = null,
            reading = entries.first().first,
            otherReadings = entries.drop(1).map { it.first },
        )
    }

    /** [matchAt] that must consume all of [surface] (no trailing text). */
    fun matchExact(surface: String): Match? {
        if (surface.isEmpty()) return null
        val match = matchAt(surface, 0) ?: return null
        return if (match.endExclusive == surface.length) match else null
    }

    /** All numeric expressions in [text], in order, left to right. */
    fun findExpressions(text: String): List<Match> {
        val out = ArrayList<Match>()
        var i = 0
        while (i < text.length) {
            val c = text[i]
            if (c == '第' || isDigitChar(c) || isKanjiNumeralChar(c)) {
                val match = matchAt(text, i)
                if (match != null) {
                    out.add(match)
                    i = match.endExclusive
                    continue
                }
            }
            i++
        }
        return out
    }

    /**
     * Context-aware lookup for a tapped numeric token.
     *
     * [surface] is the token's displayed text; [contextBefore]/[contextAfter]
     * are the text immediately before/after it in the same displayed line.
     * The token is merged with an adjacent counter or `第` prefix when present:
     *
     *  - `3` + after `日` → `3日`
     *  - `9` + after `時` → `9時`
     *  - `2` + before `第` → `第2`
     *  - `日` + before `3` → `3日`
     *  - `第` + after `2` → `第2`
     *  - `47` + after `分` → `47分`
     *
     * A standalone numeric token with no matching neighbour still returns its
     * own [Kind.NUMBER] match. Non-numeric tokens with no numeric neighbour
     * return null so normal dictionary lookup is unaffected. Offsets in the
     * result are relative to `contextBefore + surface + contextAfter`.
     */
    fun lookup(
        surfaceRaw: String,
        contextBefore: String = "",
        contextAfter: String = "",
    ): Match? {
        if (surfaceRaw.isBlank()) return null
        val lead = surfaceRaw.indexOfFirst { !it.isWhitespace() }
        val trail = surfaceRaw.indexOfLast { !it.isWhitespace() } + 1
        if (lead < 0 || trail <= lead) return null
        val core = surfaceRaw.substring(lead, trail)
        val combined = contextBefore + surfaceRaw + contextAfter
        val start = contextBefore.length + lead
        val end = contextBefore.length + trail

        val direct = matchAt(combined, start)
        if (direct != null && direct.start == start) {
            if (direct.endExclusive >= end) {
                // Absorbs the tapped surface (and possibly a following counter).
                if (direct.kind != Kind.ORDINAL) {
                    ordinalBefore(combined, start)?.let { return it }
                }
                if (direct.kind == Kind.NUMBER) {
                    expandLeftDigits(combined, start, direct)?.let { return it }
                } else if (isDigitChar(combined[start])) {
                    // The number at the start of a counter may begin earlier.
                    expandLeftDigits(combined, start, direct)?.let { return it }
                }
                return direct
            }
            // Expression ends inside the tapped surface: only trailing
            // punctuation may remain (3日。 → 3日).
            if (direct.kind != Kind.NUMBER &&
                isTrailingAttached(combined, direct.endExclusive, end)
            ) {
                return direct
            }
            val trailingOnly = isTrailingAttached(combined, direct.endExclusive, end)
            if (direct.kind == Kind.NUMBER && trailingOnly) {
                ordinalBefore(combined, start)?.let { return it }
                expandLeftDigits(combined, start, direct)?.let { return it }
                return direct
            }
        }

        // Tapped on 第 alone: absorb the numeral that follows.
        if (core == "第") {
            val ordinal = matchAt(combined, start)
            if (ordinal != null && ordinal.kind == Kind.ORDINAL) return ordinal
        }

        // Tapped on a counter alone: absorb the numeral that precedes it.
        val counter = counterAt(combined, start)
        if (counter != null && counter.surface.startsWith(core)) {
            val numberStart = numberStartEndingAt(combined, start)
            if (numberStart >= 0) {
                if (numberStart > 0 && combined[numberStart - 1] == '第') {
                    val ordinal = matchAt(combined, numberStart - 1)
                    if (ordinal != null && ordinal.endExclusive >= end) return ordinal
                }
                val expression = matchAt(combined, numberStart)
                if (expression != null && expression.kind != Kind.NUMBER &&
                    expression.endExclusive >= end
                ) {
                    return expression
                }
            }
        }
        return null
    }

    /**
     * Definition rows for [match] in [lang] (`"en"` or `"es"`; any other value
     * falls back to English). The caller turns [Sense.pos] into localized
     * labels.
     */
    fun senses(match: Match, lang: String = "en"): List<Sense> {
        val es = isSpanish(lang)
        val all = match.allReadings
        return when (match.kind) {
            Kind.NUMBER -> {
                val primaryPos = listOf(Pos.NUMBER)
                listOf(
                    Sense(primaryPos, numberGloss(match.value, es)),
                    Sense(primaryPos, standaloneReadingsLine(match.value, es)),
                )
            }
            Kind.ORDINAL -> {
                val pos = if (match.counter != null) listOf(Pos.NUMERAL, Pos.COUNTER) else listOf(Pos.NUMERAL)
                val main = Sense(pos, ordinalGloss(match, es))
                if (all.size > 1) {
                    listOf(main, Sense(emptyList(), plainReadingsLine(all, es)))
                } else {
                    listOf(main)
                }
            }
            Kind.COUNTER -> {
                val pos = listOf(Pos.NUMERAL, Pos.COUNTER)
                val main = Sense(pos, counterGloss(match.counterKey ?: match.counter ?: "", match.value, lang))
                if (all.size > 1) {
                    listOf(main, Sense(emptyList(), plainReadingsLine(all, es)))
                } else {
                    listOf(main)
                }
            }
        }
    }

    /** Plain definition strings for [match] (see [senses]). */
    fun definitions(match: Match, lang: String = "en"): List<String> =
        senses(match, lang).map { it.definition }

    // ── Number parsing ─────────────────────────────────────────────────────

    private val KANJI_DIGITS: Map<Char, Int> = mapOf(
        '零' to 0, '〇' to 0,
        '一' to 1, '二' to 2, '三' to 3, '四' to 4, '五' to 5,
        '六' to 6, '七' to 7, '八' to 8, '九' to 9,
    )
    private val KANJI_SMALL: Map<Char, Long> = mapOf('十' to 10L, '百' to 100L, '千' to 1000L)
    private val KANJI_LARGE: Map<Char, Long> = mapOf(
        '万' to 10_000L, '億' to 100_000_000L, '兆' to 1_000_000_000_000L,
    )

    private fun isKanjiNumeralChar(c: Char): Boolean =
        c in KANJI_DIGITS || c in KANJI_SMALL || c in KANJI_LARGE

    private fun normalizeDigits(s: String): String {
        val sb = StringBuilder(s.length)
        for (c in s) {
            sb.append(
                when (c) {
                    in '０'..'９' -> '0' + (c - '０')
                    else -> c
                },
            )
        }
        return sb.toString()
    }

    private fun parseKanjiNumber(raw: String): Long? {
        if (raw.isEmpty()) return null
        var total = 0L
        var section = 0L
        var current: Long? = null
        var lastSmall = Long.MAX_VALUE
        var lastLarge = Long.MAX_VALUE
        var sawAny = false
        var lastWasDigit = false
        for (c in raw) {
            val digit = KANJI_DIGITS[c]
            if (digit != null) {
                if (lastWasDigit || current != null) return null
                current = digit.toLong()
                lastWasDigit = true
                sawAny = true
                continue
            }
            val small = KANJI_SMALL[c]
            if (small != null) {
                if (small >= lastSmall) return null
                val d = current ?: 1L
                if (d == 0L) return null
                section += d * small
                current = null
                lastSmall = small
                lastWasDigit = false
                sawAny = true
                continue
            }
            val large = KANJI_LARGE[c]
            if (large != null) {
                if (large >= lastLarge) return null
                val sectionValue = if (section == 0L && current == null) 1L else section + (current ?: 0L)
                if (sectionValue == 0L) return null
                if (total > Long.MAX_VALUE / large) return null
                total += sectionValue * large
                section = 0L
                current = null
                lastSmall = Long.MAX_VALUE
                lastLarge = large
                lastWasDigit = false
                sawAny = true
                continue
            }
            return null
        }
        if (!sawAny) return null
        return total + section + (current ?: 0L)
    }

    private data class NumberRun(val start: Int, val endExclusive: Int, val value: Long)

    private fun matchNumberAt(text: String, start: Int): NumberRun? {
        if (start < 0 || start >= text.length) return null
        val c = text[start]
        if (isDigitChar(c)) {
            var end = start
            while (end < text.length && isDigitChar(text[end])) end++
            val value = normalizeDigits(text.substring(start, end)).toLongOrNull() ?: return null
            return NumberRun(start, end, value)
        }
        if (isKanjiNumeralChar(c)) {
            var end = start
            while (end < text.length && isKanjiNumeralChar(text[end])) end++
            var len = end - start
            while (len >= 1) {
                val value = parseKanjiNumber(text.substring(start, start + len))
                if (value != null) return NumberRun(start, start + len, value)
                len--
            }
        }
        return null
    }

    // ── Readings: numbers ──────────────────────────────────────────────────

    private val DIGIT_READINGS = arrayOf("", "いち", "に", "さん", "よん", "ご", "ろく", "なな", "はち", "きゅう")
    private val NATIVE_COUNTS = mapOf(
        1L to "ひとつ", 2L to "ふたつ", 3L to "みっつ", 4L to "よっつ", 5L to "いつつ",
        6L to "むっつ", 7L to "ななつ", 8L to "やっつ", 9L to "ここのつ", 10L to "とお",
    )

    private fun fourDigitReading(n: Int): String {
        if (n <= 0) return ""
        val sb = StringBuilder()
        val thousands = n / 1000
        val hundreds = (n / 100) % 10
        val tens = (n / 10) % 10
        val ones = n % 10
        if (thousands > 0) {
            sb.append(
                when (thousands) {
                    1 -> "せん"; 2 -> "にせん"; 3 -> "さんぜん"; 4 -> "よんせん"; 5 -> "ごせん"
                    6 -> "ろくせん"; 7 -> "ななせん"; 8 -> "はっせん"; else -> "きゅうせん"
                },
            )
        }
        if (hundreds > 0) {
            sb.append(
                when (hundreds) {
                    1 -> "ひゃく"; 2 -> "にひゃく"; 3 -> "さんびゃく"; 4 -> "よんひゃく"; 5 -> "ごひゃく"
                    6 -> "ろっぴゃく"; 7 -> "ななひゃく"; 8 -> "はっぴゃく"; else -> "きゅうひゃく"
                },
            )
        }
        if (tens > 0) {
            sb.append(
                when (tens) {
                    1 -> "じゅう"; 2 -> "にじゅう"; 3 -> "さんじゅう"; 4 -> "よんじゅう"; 5 -> "ごじゅう"
                    6 -> "ろくじゅう"; 7 -> "ななじゅう"; 8 -> "はちじゅう"; else -> "きゅうじゅう"
                },
            )
        }
        if (ones > 0) sb.append(DIGIT_READINGS[ones])
        return sb.toString()
    }

    /** `よんじゅう` for 40 / 47, `じゅう` for 14; empty below 10. */
    private fun tensPrefix(n: Long): String = if (n < 10L) "" else onReading(n - (n % 10L))

    private fun ordinalBaseReadings(value: Long): List<String> = when (value) {
        0L -> listOf("ゼロ", "れい")
        4L -> listOf("よん", "し")
        7L -> listOf("なな", "しち")
        9L -> listOf("きゅう", "く")
        in 1L..10L -> listOf(fourDigitReading(value.toInt()))
        else -> listOf(onReading(value))
    }

    private fun standaloneReadingEntries(value: Long): List<Pair<String, String>> {
        val list = ArrayList<Pair<String, String>>()
        when (value) {
            0L -> { list.add("ゼロ" to "on"); list.add("れい" to "on"); list.add("まる" to "on") }
            1L -> { list.add("いち" to "on"); list.add("ひとつ" to "native count") }
            2L -> { list.add("に" to "on"); list.add("ふたつ" to "native count") }
            3L -> { list.add("さん" to "on"); list.add("みっつ" to "native count"); list.add("み" to "on") }
            4L -> { list.add("よん" to "on"); list.add("し" to "on"); list.add("よっつ" to "native count") }
            5L -> { list.add("ご" to "on"); list.add("いつつ" to "native count") }
            6L -> { list.add("ろく" to "on"); list.add("むっつ" to "native count") }
            7L -> { list.add("なな" to "on"); list.add("しち" to "on"); list.add("ななつ" to "native count") }
            8L -> { list.add("はち" to "on"); list.add("やっつ" to "native count") }
            9L -> { list.add("きゅう" to "on"); list.add("く" to "on"); list.add("ここのつ" to "native count") }
            10L -> { list.add("じゅう" to "on"); list.add("とお" to "native count") }
            else -> {
                list.add(onReading(value) to "on")
                if (value == 10_000L) list.add("まん" to "on")
                if (value == 100_000_000L) list.add("おく" to "on")
            }
        }
        return list
    }

    // ── Counters ───────────────────────────────────────────────────────────

    private data class CounterHit(val surface: String, val key: String, val endExclusive: Int)

    /** Known counter surface forms → canonical key; longest surfaces first. */
    private val COUNTER_ALIASES: List<Pair<String, String>> = listOf(
        "日間" to "日間", "年間" to "年間", "月間" to "月間", "時間" to "時間", "週間" to "週間",
        "か月" to "か月", "ヶ月" to "か月", "カ月" to "か月", "ヵ月" to "か月", "箇月" to "か月",
        "日" to "日", "年" to "年", "月" to "月", "時" to "時", "分" to "分", "秒" to "秒",
        "階" to "階", "人" to "人", "個" to "個", "回" to "回", "歳" to "歳", "才" to "歳",
        "枚" to "枚", "本" to "本", "冊" to "冊", "匹" to "匹", "円" to "円", "台" to "台",
        "件" to "件", "番" to "番", "つ" to "つ", "週" to "週", "点" to "点", "度" to "度",
        "杯" to "杯", "名" to "名",
    ).sortedByDescending { it.first.length }

    private fun counterAt(text: String, pos: Int): CounterHit? {
        if (pos < 0 || pos >= text.length) return null
        for ((alias, key) in COUNTER_ALIASES) {
            if (text.startsWith(alias, pos)) {
                return CounterHit(alias, key, pos + alias.length)
            }
        }
        return null
    }

    private fun counterReadings(key: String, n: Long): List<String> {
        if (n < 0L) return emptyList()
        return when (key) {
            "日" -> readDays(n)
            "日間" -> readDaysDuration(n)
            "月" -> readMonths(n)
            "月間" -> readMonthsDuration(n).map { it + "かん" }
            "時" -> readHours(n)
            "時間" -> readHours(n).map { it + "かん" }
            "分" -> readMinutes(n)
            "秒" -> listOf(onReading(n) + "びょう")
            "階" -> readKai(n, rendakuThree = true)
            "回" -> readKai(n, rendakuThree = false)
            "人" -> readPeople(n)
            "個" -> readKo(n)
            "年" -> readYears(n)
            "年間" -> readYears(n).map { it + "かん" }
            "歳" -> readAge(n)
            "枚" -> listOf(onReading(n) + "まい")
            "本" -> readHon(n)
            "冊" -> readSatsu(n)
            "匹" -> readHiki(n)
            "円" -> readYen(n)
            "台" -> listOf(onReading(n) + "だい")
            "件" -> readKen(n)
            "番" -> listOf(onReading(n) + "ばん")
            "つ" -> NATIVE_COUNTS[n]?.let { listOf(it) } ?: emptyList()
            "週" -> readWeeks(n, withKan = false)
            "週間" -> readWeeks(n, withKan = true)
            "点" -> readTen(n)
            "度" -> listOf(onReading(n) + "ど")
            "杯" -> readHai(n)
            "名" -> listOf(onReading(n) + "めい")
            "か月" -> readMonthsDuration(n)
            else -> emptyList()
        }
    }

    private fun readDays(n: Long): List<String> = when (n) {
        0L -> listOf("ゼロにち")
        1L -> listOf("ついたち", "いちにち")
        2L -> listOf("ふつか")
        3L -> listOf("みっか")
        4L -> listOf("よっか")
        5L -> listOf("いつか")
        6L -> listOf("むいか")
        7L -> listOf("なのか")
        8L -> listOf("ようか")
        9L -> listOf("ここのか")
        10L -> listOf("とおか")
        14L -> listOf("じゅうよっか", "じゅうよんにち")
        20L -> listOf("はつか")
        24L -> listOf("にじゅうよっか", "にじゅうよんにち")
        else -> {
            val d = (n % 10L).toInt()
            if (n > 10L && d == 4) {
                listOf(tensPrefix(n) + "よっか", tensPrefix(n) + "よんにち")
            } else {
                listOf(onReading(n) + "にち")
            }
        }
    }

    private fun readDaysDuration(n: Long): List<String> {
        if (n < 0L) return emptyList()
        val base = if (n == 1L) listOf("いちにち") else readDays(n)
        return base.map { it + "かん" }
    }

    private fun readMonths(n: Long): List<String> = when (n) {
        0L -> listOf("れいがつ")
        1L -> listOf("いちがつ")
        2L -> listOf("にがつ")
        3L -> listOf("さんがつ")
        4L -> listOf("しがつ", "よんがつ")
        5L -> listOf("ごがつ")
        6L -> listOf("ろくがつ")
        7L -> listOf("しちがつ", "なながつ")
        8L -> listOf("はちがつ")
        9L -> listOf("くがつ", "きゅうがつ")
        10L -> listOf("じゅうがつ")
        11L -> listOf("じゅういちがつ")
        12L -> listOf("じゅうにがつ")
        else -> if (n > 0L) listOf(onReading(n) + "がつ") else emptyList()
    }

    private fun readMonthsDuration(n: Long): List<String> {
        if (n < 0L) return emptyList()
        if (n == 0L) return listOf("ゼロかげつ", "れいかげつ")
        if (n < 10L) {
            return when (n.toInt()) {
                1 -> listOf("いっかげつ"); 2 -> listOf("にかげつ"); 3 -> listOf("さんかげつ")
                4 -> listOf("よんかげつ"); 5 -> listOf("ごかげつ"); 6 -> listOf("ろっかげつ")
                7 -> listOf("ななかげつ"); 8 -> listOf("はっかげつ", "はちかげつ"); 9 -> listOf("きゅうかげつ")
                else -> emptyList()
            }
        }
        if (n == 10L) return listOf("じゅっかげつ", "じっかげつ")
        val d = (n % 10L).toInt()
        if (d == 0) {
            val base = onReading(n)
            return when {
                base.endsWith("じゅう") -> {
                    val p = base.dropLast(3)
                    listOf(p + "じゅっかげつ", p + "じっかげつ")
                }
                base.endsWith("ひゃく") -> listOf("ひゃっかげつ", base + "かげつ")
                else -> listOf(base + "かげつ")
            }
        }
        val p = tensPrefix(n)
        return when (d) {
            1 -> listOf(p + "いっかげつ")
            6 -> listOf(p + "ろっかげつ")
            8 -> listOf(p + "はっかげつ", p + "はちかげつ")
            else -> listOf(p + DIGIT_READINGS[d] + "かげつ")
        }
    }

    private fun readHours(n: Long): List<String> {
        if (n < 0L) return emptyList()
        if (n == 0L) return listOf("れいじ", "ゼロじ")
        val d = (n % 10L).toInt()
        if (d == 0) return listOf(onReading(n) + "じ")
        val p = tensPrefix(n)
        return when (d) {
            1 -> listOf(p + "いちじ")
            2 -> listOf(p + "にじ")
            3 -> listOf(p + "さんじ")
            4 -> listOf(p + "よじ")
            5 -> listOf(p + "ごじ")
            6 -> listOf(p + "ろくじ")
            7 -> listOf(p + "しちじ", p + "ななじ")
            8 -> listOf(p + "はちじ")
            9 -> listOf(p + "くじ", p + "きゅうじ")
            else -> emptyList()
        }
    }

    private fun readMinutes(n: Long): List<String> {
        if (n < 0L) return emptyList()
        if (n == 0L) return listOf("ゼロふん", "れいふん")
        if (n < 10L) {
            return when (n.toInt()) {
                1 -> listOf("いっぷん"); 2 -> listOf("にふん"); 3 -> listOf("さんぷん")
                4 -> listOf("よんぷん"); 5 -> listOf("ごふん"); 6 -> listOf("ろっぷん")
                7 -> listOf("ななふん"); 8 -> listOf("はっぷん", "はちふん"); 9 -> listOf("きゅうふん")
                else -> emptyList()
            }
        }
        if (n == 10L) return listOf("じゅっぷん", "じっぷん")
        val d = (n % 10L).toInt()
        if (d == 0) {
            val base = onReading(n)
            return when {
                base.endsWith("じゅう") -> {
                    val p = base.dropLast(3)
                    listOf(p + "じゅっぷん", p + "じっぷん")
                }
                base.endsWith("ひゃく") || base.endsWith("びゃく") || base.endsWith("ぴゃく") -> {
                    val p = base.dropLast(3)
                    val reading = when {
                        base.endsWith("びゃく") && p == "さん" -> "さんびゃっぷん"
                        base.endsWith("ぴゃく") && p == "ろっ" -> "ろっぴゃっぷん"
                        base.endsWith("ぴゃく") && p == "はっ" -> "はっぴゃっぷん"
                        else -> p + "ひゃっぷん"
                    }
                    listOf(reading)
                }
                // せんぷん / いちまんぷん: no sokuon after ん.
                base.endsWith("せん") || base.endsWith("まん") || base.endsWith("おく") ||
                    base.endsWith("ちょう") -> listOf(base + "ぷん")
                else -> listOf(base + "ぷん")
            }
        }
        val p = tensPrefix(n)
        return when (d) {
            1 -> listOf(p + "いっぷん")
            2 -> listOf(p + "にふん")
            3 -> listOf(p + "さんぷん")
            4 -> listOf(p + "よんぷん")
            5 -> listOf(p + "ごふん")
            6 -> listOf(p + "ろっぷん")
            7 -> listOf(p + "ななふん")
            8 -> listOf(p + "はっぷん", p + "はちふん")
            9 -> listOf(p + "きゅうふん")
            else -> emptyList()
        }
    }

    private fun readKai(n: Long, rendakuThree: Boolean): List<String> {
        if (n < 0L) return emptyList()
        if (n == 0L) return listOf("ゼロかい", "れいかい")
        if (n < 10L) {
            return when (n.toInt()) {
                1 -> listOf("いっかい")
                2 -> listOf("にかい")
                3 -> if (rendakuThree) listOf("さんがい", "さんかい") else listOf("さんかい")
                4 -> listOf("よんかい")
                5 -> listOf("ごかい")
                6 -> listOf("ろっかい")
                7 -> listOf("ななかい")
                8 -> listOf("はっかい", "はちかい")
                9 -> listOf("きゅうかい")
                else -> emptyList()
            }
        }
        if (n == 10L) return listOf("じゅっかい", "じっかい")
        val d = (n % 10L).toInt()
        if (d == 0) {
            val base = onReading(n)
            return when {
                base.endsWith("じゅう") -> {
                    val p = base.dropLast(3)
                    listOf(p + "じゅっかい", p + "じっかい")
                }
                base.endsWith("ひゃく") -> listOf("ひゃっかい", base + "かい")
                else -> listOf(base + "かい")
            }
        }
        val p = tensPrefix(n)
        return when (d) {
            1 -> listOf(p + "いっかい")
            2 -> listOf(p + "にかい")
            3 -> if (rendakuThree) listOf(p + "さんがい", p + "さんかい") else listOf(p + "さんかい")
            4 -> listOf(p + "よんかい")
            5 -> listOf(p + "ごかい")
            6 -> listOf(p + "ろっかい")
            7 -> listOf(p + "ななかい")
            8 -> listOf(p + "はっかい", p + "はちかい")
            9 -> listOf(p + "きゅうかい")
            else -> emptyList()
        }
    }

    private fun readPeople(n: Long): List<String> {
        if (n < 0L) return emptyList()
        if (n == 0L) return listOf("ゼロにん", "れいにん")
        return when (n) {
            1L -> listOf("ひとり")
            2L -> listOf("ふたり")
            3L -> listOf("さんにん")
            4L -> listOf("よにん")
            5L -> listOf("ごにん")
            6L -> listOf("ろくにん")
            7L -> listOf("しちにん", "ななにん")
            8L -> listOf("はちにん")
            9L -> listOf("きゅうにん")
            10L -> listOf("じゅうにん")
            else -> {
                val d = (n % 10L).toInt()
                if (d == 0) {
                    listOf(onReading(n) + "にん")
                } else {
                    val p = tensPrefix(n)
                    when (d) {
                        1 -> listOf(p + "いちにん")
                        2 -> listOf(p + "ににん")
                        3 -> listOf(p + "さんにん")
                        4 -> listOf(p + "よにん")
                        5 -> listOf(p + "ごにん")
                        6 -> listOf(p + "ろくにん")
                        7 -> listOf(p + "しちにん", p + "ななにん")
                        8 -> listOf(p + "はちにん")
                        9 -> listOf(p + "きゅうにん")
                        else -> emptyList()
                    }
                }
            }
        }
    }

    private fun readKo(n: Long): List<String> {
        if (n < 0L) return emptyList()
        if (n == 0L) return listOf("ゼロこ", "れいこ")
        if (n < 10L) {
            return when (n.toInt()) {
                1 -> listOf("いっこ"); 2 -> listOf("にこ"); 3 -> listOf("さんこ")
                4 -> listOf("よんこ"); 5 -> listOf("ごこ"); 6 -> listOf("ろっこ")
                7 -> listOf("ななこ"); 8 -> listOf("はっこ", "はちこ"); 9 -> listOf("きゅうこ")
                else -> emptyList()
            }
        }
        if (n == 10L) return listOf("じゅっこ", "じっこ")
        val d = (n % 10L).toInt()
        if (d == 0) {
            val base = onReading(n)
            return when {
                base.endsWith("じゅう") -> {
                    val p = base.dropLast(3)
                    listOf(p + "じゅっこ", p + "じっこ")
                }
                base.endsWith("ひゃく") -> listOf("ひゃっこ", base + "こ")
                else -> listOf(base + "こ")
            }
        }
        val p = tensPrefix(n)
        return when (d) {
            1 -> listOf(p + "いっこ")
            2 -> listOf(p + "にこ")
            3 -> listOf(p + "さんこ")
            4 -> listOf(p + "よんこ")
            5 -> listOf(p + "ごこ")
            6 -> listOf(p + "ろっこ")
            7 -> listOf(p + "ななこ")
            8 -> listOf(p + "はっこ", p + "はちこ")
            9 -> listOf(p + "きゅうこ")
            else -> emptyList()
        }
    }

    private fun readAge(n: Long): List<String> {
        if (n < 0L) return emptyList()
        if (n == 0L) return listOf("ゼロさい", "れいさい")
        if (n == 20L) return listOf("はたち", "にじゅっさい", "にじっさい")
        if (n < 10L) {
            return when (n.toInt()) {
                1 -> listOf("いっさい"); 2 -> listOf("にさい"); 3 -> listOf("さんさい")
                4 -> listOf("よんさい"); 5 -> listOf("ごさい"); 6 -> listOf("ろくさい")
                7 -> listOf("ななさい"); 8 -> listOf("はっさい"); 9 -> listOf("きゅうさい")
                else -> emptyList()
            }
        }
        if (n == 10L) return listOf("じゅっさい", "じっさい")
        val d = (n % 10L).toInt()
        if (d == 0) {
            val base = onReading(n)
            return if (base.endsWith("じゅう")) {
                val p = base.dropLast(3)
                listOf(p + "じゅっさい", p + "じっさい")
            } else {
                listOf(base + "さい")
            }
        }
        val p = tensPrefix(n)
        return when (d) {
            1 -> listOf(p + "いっさい")
            2 -> listOf(p + "にさい")
            3 -> listOf(p + "さんさい")
            4 -> listOf(p + "よんさい")
            5 -> listOf(p + "ごさい")
            6 -> listOf(p + "ろくさい")
            7 -> listOf(p + "ななさい")
            8 -> listOf(p + "はっさい")
            9 -> listOf(p + "きゅうさい")
            else -> emptyList()
        }
    }

    private fun readYears(n: Long): List<String> {
        if (n < 0L) return emptyList()
        if (n == 0L) return listOf("ゼロねん", "れいねん")
        val d = (n % 10L).toInt()
        if (d == 0) return listOf(onReading(n) + "ねん")
        if (d == 4) {
            val p = tensPrefix(n)
            return listOf(p + "よねん", p + "よんねん")
        }
        if (d == 7) return listOf(onReading(n) + "ねん", tensPrefix(n) + "しちねん")
        return listOf(onReading(n) + "ねん")
    }

    private fun readYen(n: Long): List<String> {
        if (n < 0L) return emptyList()
        if (n == 0L) return listOf("ゼロえん", "れいえん")
        val d = (n % 10L).toInt()
        if (d == 4) {
            val p = tensPrefix(n)
            return listOf(p + "よえん", p + "よんえん")
        }
        return listOf(onReading(n) + "えん")
    }

    private fun readHon(n: Long): List<String> {
        if (n < 0L) return emptyList()
        if (n == 0L) return listOf("ゼロほん", "れいほん")
        if (n < 10L) {
            return when (n.toInt()) {
                1 -> listOf("いっぽん"); 2 -> listOf("にほん"); 3 -> listOf("さんぼん")
                4 -> listOf("よんほん"); 5 -> listOf("ごほん"); 6 -> listOf("ろっぽん")
                7 -> listOf("ななほん"); 8 -> listOf("はっぽん", "はちほん"); 9 -> listOf("きゅうほん")
                else -> emptyList()
            }
        }
        if (n == 10L) return listOf("じゅっぽん", "じっぽん")
        val d = (n % 10L).toInt()
        if (d == 0) {
            val base = onReading(n)
            return when {
                base.endsWith("じゅう") -> {
                    val p = base.dropLast(3)
                    listOf(p + "じゅっぽん", p + "じっぽん")
                }
                base.endsWith("ひゃく") -> listOf("ひゃっぽん", base + "ほん")
                base.endsWith("ん") -> listOf(base + "ぼん")
                else -> listOf(base + "ぽん")
            }
        }
        val p = tensPrefix(n)
        return when (d) {
            1 -> listOf(p + "いっぽん")
            3 -> listOf(p + "さんぼん")
            6 -> listOf(p + "ろっぽん")
            8 -> listOf(p + "はっぽん", p + "はちほん")
            else -> listOf(p + DIGIT_READINGS[d] + "ほん")
        }
    }

    private fun readHiki(n: Long): List<String> {
        if (n < 0L) return emptyList()
        if (n == 0L) return listOf("ゼロひき", "れいひき")
        if (n < 10L) {
            return when (n.toInt()) {
                1 -> listOf("いっぴき"); 2 -> listOf("にひき"); 3 -> listOf("さんびき")
                4 -> listOf("よんひき"); 5 -> listOf("ごひき"); 6 -> listOf("ろっぴき")
                7 -> listOf("ななひき"); 8 -> listOf("はっぴき", "はちひき"); 9 -> listOf("きゅうひき")
                else -> emptyList()
            }
        }
        if (n == 10L) return listOf("じゅっぴき", "じっぴき")
        val d = (n % 10L).toInt()
        if (d == 0) {
            val base = onReading(n)
            return when {
                base.endsWith("じゅう") -> {
                    val p = base.dropLast(3)
                    listOf(p + "じゅっぴき", p + "じっぴき")
                }
                base.endsWith("ひゃく") -> listOf("ひゃっぴき", base + "ひき")
                base.endsWith("ん") -> listOf(base + "びき")
                else -> listOf(base + "ぴき")
            }
        }
        val p = tensPrefix(n)
        return when (d) {
            1 -> listOf(p + "いっぴき")
            3 -> listOf(p + "さんびき")
            6 -> listOf(p + "ろっぴき")
            8 -> listOf(p + "はっぴき", p + "はちひき")
            else -> listOf(p + DIGIT_READINGS[d] + "ひき")
        }
    }

    private fun readSatsu(n: Long): List<String> {
        if (n < 0L) return emptyList()
        if (n == 0L) return listOf("ゼロさつ", "れいさつ")
        if (n < 10L) {
            return when (n.toInt()) {
                1 -> listOf("いっさつ"); 2 -> listOf("にさつ"); 3 -> listOf("さんさつ")
                4 -> listOf("よんさつ"); 5 -> listOf("ごさつ"); 6 -> listOf("ろくさつ")
                7 -> listOf("ななさつ"); 8 -> listOf("はっさつ", "はちさつ"); 9 -> listOf("きゅうさつ")
                else -> emptyList()
            }
        }
        if (n == 10L) return listOf("じゅっさつ", "じっさつ")
        val d = (n % 10L).toInt()
        if (d == 0) {
            val base = onReading(n)
            return if (base.endsWith("じゅう")) {
                val p = base.dropLast(3)
                listOf(p + "じゅっさつ", p + "じっさつ")
            } else {
                listOf(base + "さつ")
            }
        }
        val p = tensPrefix(n)
        return when (d) {
            1 -> listOf(p + "いっさつ")
            8 -> listOf(p + "はっさつ", p + "はちさつ")
            else -> listOf(p + DIGIT_READINGS[d] + "さつ")
        }
    }

    private fun readKen(n: Long): List<String> {
        if (n < 0L) return emptyList()
        if (n == 0L) return listOf("ゼロけん", "れいけん")
        if (n < 10L) {
            return when (n.toInt()) {
                1 -> listOf("いっけん"); 2 -> listOf("にけん"); 3 -> listOf("さんけん")
                4 -> listOf("よんけん"); 5 -> listOf("ごけん"); 6 -> listOf("ろっけん")
                7 -> listOf("ななけん"); 8 -> listOf("はっけん", "はちけん"); 9 -> listOf("きゅうけん")
                else -> emptyList()
            }
        }
        if (n == 10L) return listOf("じゅっけん", "じっけん")
        val d = (n % 10L).toInt()
        if (d == 0) {
            val base = onReading(n)
            return if (base.endsWith("じゅう")) {
                val p = base.dropLast(3)
                listOf(p + "じゅっけん", p + "じっけん")
            } else {
                listOf(base + "けん")
            }
        }
        val p = tensPrefix(n)
        return when (d) {
            1 -> listOf(p + "いっけん")
            6 -> listOf(p + "ろっけん")
            8 -> listOf(p + "はっけん", p + "はちけん")
            else -> listOf(p + DIGIT_READINGS[d] + "けん")
        }
    }

    private fun readTen(n: Long): List<String> {
        if (n < 0L) return emptyList()
        if (n == 0L) return listOf("ゼロてん", "れいてん")
        if (n < 10L) {
            return when (n.toInt()) {
                1 -> listOf("いてん"); 2 -> listOf("にてん"); 3 -> listOf("さんてん")
                4 -> listOf("よんてん"); 5 -> listOf("ごてん"); 6 -> listOf("ろくてん")
                7 -> listOf("ななてん"); 8 -> listOf("はってん", "はちてん"); 9 -> listOf("きゅうてん")
                else -> emptyList()
            }
        }
        if (n == 10L) return listOf("じゅってん")
        val d = (n % 10L).toInt()
        if (d == 0) {
            val base = onReading(n)
            return if (base.endsWith("じゅう")) {
                listOf(base.dropLast(3) + "じゅってん")
            } else {
                listOf(base + "てん")
            }
        }
        val p = tensPrefix(n)
        return when (d) {
            1 -> listOf(p + "いてん")
            8 -> listOf(p + "はってん", p + "はちてん")
            else -> listOf(p + DIGIT_READINGS[d] + "てん")
        }
    }

    private fun readWeeks(n: Long, withKan: Boolean): List<String> {
        if (n < 0L) return emptyList()
        val suffix = if (withKan) "しゅうかん" else "しゅう"
        if (n == 0L) return listOf("ゼロ$suffix", "れい$suffix")
        if (n < 10L) {
            val stem = when (n.toInt()) {
                1 -> "いっ"; 2 -> "に"; 3 -> "さん"; 4 -> "よん"; 5 -> "ご"
                6 -> "ろく"; 7 -> "なな"; 8 -> "はっ"; 9 -> "きゅう"; else -> return emptyList()
            }
            val list = ArrayList<String>(2)
            list.add(stem + suffix)
            if (n == 8L) list.add("はち$suffix")
            return list
        }
        if (n == 10L) return listOf("じゅっ$suffix", "じっ$suffix")
        val d = (n % 10L).toInt()
        if (d == 0) {
            val base = onReading(n)
            return when {
                base.endsWith("じゅう") -> {
                    val p = base.dropLast(3)
                    listOf(p + "じゅっ$suffix", p + "じっ$suffix")
                }
                base.endsWith("ひゃく") -> listOf("ひゃっ$suffix", base + suffix)
                else -> listOf(base + suffix)
            }
        }
        val p = tensPrefix(n)
        return when (d) {
            1 -> listOf(p + "いっ$suffix")
            8 -> listOf(p + "はっ$suffix", p + "はち$suffix")
            else -> listOf(p + DIGIT_READINGS[d] + suffix)
        }
    }

    private fun readHai(n: Long): List<String> {
        if (n < 0L) return emptyList()
        if (n == 0L) return listOf("ゼロはい", "れいはい")
        if (n < 10L) {
            return when (n.toInt()) {
                1 -> listOf("いっぱい"); 2 -> listOf("にはい"); 3 -> listOf("さんばい")
                4 -> listOf("よんはい"); 5 -> listOf("ごはい"); 6 -> listOf("ろっぱい")
                7 -> listOf("ななはい"); 8 -> listOf("はっぱい", "はちはい"); 9 -> listOf("きゅうはい")
                else -> emptyList()
            }
        }
        if (n == 10L) return listOf("じゅっぱい", "じっぱい")
        val d = (n % 10L).toInt()
        if (d == 0) {
            val base = onReading(n)
            return when {
                base.endsWith("じゅう") -> {
                    val p = base.dropLast(3)
                    listOf(p + "じゅっぱい", p + "じっぱい")
                }
                base.endsWith("ひゃく") -> listOf("ひゃっぱい", base + "はい")
                base.endsWith("ん") -> listOf(base + "ばい")
                else -> listOf(base + "ぱい")
            }
        }
        val p = tensPrefix(n)
        return when (d) {
            1 -> listOf(p + "いっぱい")
            3 -> listOf(p + "さんばい")
            6 -> listOf(p + "ろっぱい")
            8 -> listOf(p + "はっぱい", p + "はちはい")
            else -> listOf(p + DIGIT_READINGS[d] + "はい")
        }
    }

    // ── Context extraction helpers ─────────────────────────────────────────

    private val TRAILING_ATTACHED = setOf(
        '。', '、', '，', '．', '！', '？', '!', '?', '.', ',', '）', ')', '」', '』',
        '】', '〕', '〉', '》', '”', '’', '・', '：', ':', '；', ';', '…', '‥', 'ー', 'ｰ',
    )

    private fun isTrailingAttached(text: String, from: Int, to: Int): Boolean {
        if (from >= to) return true
        for (i in from until to) {
            if (text[i] !in TRAILING_ATTACHED) return false
        }
        return true
    }

    private fun ordinalBefore(text: String, start: Int): Match? {
        if (start <= 0 || text[start - 1] != '第') return null
        val ordinal = matchAt(text, start - 1) ?: return null
        return if (ordinal.kind == Kind.ORDINAL) ordinal else null
    }

    private fun expandLeftDigits(text: String, start: Int, direct: Match): Match? {
        if (start <= 0 || start >= text.length) return null
        if (!isDigitChar(text[start]) || !isDigitChar(text[start - 1])) return null
        var left = start - 1
        while (left > 0 && isDigitChar(text[left - 1])) left--
        val from = if (left > 0 && text[left - 1] == '第') left - 1 else left
        val expanded = matchAt(text, from) ?: return null
        return if (expanded.endExclusive >= direct.endExclusive) expanded else null
    }

    private fun numberStartEndingAt(text: String, end: Int): Int {
        if (end <= 0 || end > text.length) return -1
        val last = text[end - 1]
        if (isDigitChar(last)) {
            var left = end - 1
            while (left > 0 && isDigitChar(text[left - 1])) left--
            return left
        }
        if (isKanjiNumeralChar(last)) {
            var left = end - 1
            while (left > 0 && isKanjiNumeralChar(text[left - 1])) left--
            for (s in left until end) {
                if (parseNumber(text.substring(s, end)) != null) return s
            }
        }
        return -1
    }

    // ── Glosses ────────────────────────────────────────────────────────────

    private fun isSpanish(lang: String): Boolean = lang.trim().lowercase().startsWith("es")

    private fun allReadings(match: Match): List<String> = match.allReadings

    private fun numberGloss(value: Long, es: Boolean): String {
        val word = if (es) numberWordEs(value) else numberWordEn(value)
        val tail = if (es) "número / numeral" else "number / numeral"
        return if (word != null) "$word ($value); $tail" else "$value; $tail"
    }

    private fun standaloneReadingsLine(value: Long, es: Boolean): String {
        val entries = standaloneReadingEntries(value)
        val label = if (es) "lecturas" else "readings"
        val parts = entries.joinToString(", ") { (reading, kind) ->
            val localizedKind = when (kind) {
                "native count" -> if (es) "conteo nativo" else "native count"
                else -> kind
            }
            "$reading ($localizedKind)"
        }
        return "$label: $parts"
    }

    private fun plainReadingsLine(readings: List<String>, es: Boolean): String {
        val label = if (es) "lecturas" else "readings"
        return "$label: ${readings.joinToString(", ")}"
    }

    private fun ordinalGloss(match: Match, es: Boolean): String {
        val n = match.value
        val ordinal = if (es) ordinalEs(n) else ordinalEn(n)
        val tail = if (es) "número $n" else "number $n"
        val key = match.counterKey
        if (key == null) return "$ordinal / $tail"
        val counter = counterGloss(key, n, if (es) "es" else "en")
        return "$ordinal ($counter) / $tail"
    }

    private fun countEn(n: Long, singular: String, plural: String): String =
        if (n == 1L) "1 $singular" else "$n $plural"

    private fun countEs(n: Long, singular: String, plural: String): String =
        if (n == 1L) "1 $singular" else "$n $plural"

    private fun counterGloss(key: String, n: Long, lang: String): String {
        val es = isSpanish(lang)
        return when (key) {
            "日" -> {
                val duration = when {
                    n == 1L -> if (es) "1 día" else "one day"
                    es -> "$n días"
                    else -> "${numberWordEn(n) ?: n.toString()} days"
                }
                val date = if (n in 1L..31L) {
                    if (es) "el día $n del mes" else "the ${ordinalNumEn(n)} day of the month"
                } else {
                    null
                }
                if (date != null) "$date / $duration" else duration
            }
            "日間" -> when {
                n == 1L -> if (es) "1 día (duración)" else "one day (duration)"
                es -> "$n días (duración)"
                else -> "${numberWordEn(n) ?: n.toString()} days (duration)"
            }
            "月" -> {
                if (n in 1L..12L) {
                    val index = n.toInt() - 1
                    if (es) MONTHS_ES[index] else MONTHS_EN[index]
                } else if (es) countEs(n, "mes", "meses") else countEn(n, "month", "months")
            }
            "月間" -> if (es) countEs(n, "mes", "meses") + " (duración)" else countEn(n, "month", "months") + " (duration)"
            "時" -> when {
                n == 0L -> if (es) "medianoche (0:00)" else "midnight (0:00)"
                es -> if (n == 1L) "la 1 en punto" else "las $n en punto"
                else -> "$n o'clock"
            }
            "時間" -> if (es) countEs(n, "hora", "horas") + " (duración)" else countEn(n, "hour", "hours") + " (duration)"
            "分" -> if (es) countEs(n, "minuto", "minutos") else countEn(n, "minute", "minutes")
            "秒" -> if (es) countEs(n, "segundo", "segundos") else countEn(n, "second", "seconds")
            "階" -> if (es) "${ordinalEsApocopated(n)} piso" else "${ordinalNumEn(n)} floor"
            "人" -> if (es) countEs(n, "persona", "personas") else countEn(n, "person", "people")
            "個" -> if (es) countEs(n, "unidad", "unidades") else countEn(n, "item", "items")
            "回" -> if (es) countEs(n, "vez", "veces") else countEn(n, "time", "times")
            "年" -> if (es) countEs(n, "año", "años") else countEn(n, "year", "years")
            "年間" -> if (es) countEs(n, "año", "años") + " (duración)" else countEn(n, "year", "years") + " (duration)"
            "歳" -> if (es) countEs(n, "año", "años") + " de edad" else countEn(n, "year", "years") + " old"
            "枚" -> when {
                n == 1L -> if (es) "1 objeto plano (hoja, plato, etc.)" else "1 flat object (sheet, plate, etc.)"
                es -> "$n objetos planos (hojas, platos, etc.)"
                else -> "$n flat objects (sheets, plates, etc.)"
            }
            "本" -> when {
                n == 1L -> if (es) "1 objeto largo (botella, lápiz, etc.)" else "1 long object (bottle, pencil, etc.)"
                es -> "$n objetos largos (botellas, lápices, etc.)"
                else -> "$n long objects (bottles, pencils, etc.)"
            }
            "冊" -> when {
                es -> if (n == 1L) "1 libro / volumen" else "$n libros / volúmenes"
                else -> if (n == 1L) "1 book / volume" else "$n books / volumes"
            }
            "匹" -> if (es) countEs(n, "animal pequeño", "animales pequeños") else countEn(n, "small animal", "small animals")
            "円" -> if (es) (if (n == 1L) "1 yen" else "$n yenes") else "$n yen"
            "台" -> when {
                es -> if (n == 1L) "1 máquina / vehículo" else "$n máquinas / vehículos"
                else -> if (n == 1L) "1 machine / vehicle" else "$n machines / vehicles"
            }
            "件" -> when {
                es -> if (n == 1L) "1 caso / asunto" else "$n casos / asuntos"
                else -> if (n == 1L) "1 case / matter" else "$n cases / matters"
            }
            "番" -> if (es) "número $n / ${ordinalEs(n)}" else "number $n / ${ordinalEn(n)}"
            "つ" -> if (es) countEs(n, "cosa", "cosas") + " (conteo nativo japonés)" else countEn(n, "thing", "things") + " (native Japanese count)"
            "週" -> if (es) countEs(n, "semana", "semanas") + " / semana $n" else countEn(n, "week", "weeks") + " / week $n"
            "週間" -> if (es) countEs(n, "semana", "semanas") else countEn(n, "week", "weeks")
            "点" -> if (es) countEs(n, "punto", "puntos") else countEn(n, "point", "points")
            "度" -> if (es) countEs(n, "vez", "veces") + " / " + countEs(n, "grado", "grados") else countEn(n, "time", "times") + " / " + countEn(n, "degree", "degrees")
            "杯" -> when {
                es -> if (n == 1L) "1 taza / vaso" else "$n tazas / vasos"
                else -> if (n == 1L) "1 cup / glass" else "$n cups / glasses"
            }
            "名" -> if (es) countEs(n, "persona", "personas") + " (contador cortés)" else countEn(n, "person", "people") + " (polite counter)"
            "か月" -> if (es) countEs(n, "mes", "meses") + " (duración)" else countEn(n, "month", "months") + " (duration)"
            else -> if (es) "$n" else "$n"
        }
    }

    private val MONTHS_EN = arrayOf(
        "January", "February", "March", "April", "May", "June",
        "July", "August", "September", "October", "November", "December",
    )
    private val MONTHS_ES = arrayOf(
        "enero", "febrero", "marzo", "abril", "mayo", "junio",
        "julio", "agosto", "septiembre", "octubre", "noviembre", "diciembre",
    )

    private val ONES_EN = arrayOf(
        "zero", "one", "two", "three", "four", "five", "six", "seven", "eight", "nine",
        "ten", "eleven", "twelve", "thirteen", "fourteen", "fifteen", "sixteen",
        "seventeen", "eighteen", "nineteen",
    )
    private val TENS_EN = arrayOf("", "", "twenty", "thirty", "forty", "fifty", "sixty", "seventy", "eighty", "ninety")
    private val ONES_ORDINAL_EN = arrayOf(
        "zeroth", "first", "second", "third", "fourth", "fifth", "sixth", "seventh", "eighth", "ninth",
        "tenth", "eleventh", "twelfth", "thirteenth", "fourteenth", "fifteenth", "sixteenth",
        "seventeenth", "eighteenth", "nineteenth",
    )
    private val TENS_ORDINAL_EN = arrayOf(
        "", "", "twentieth", "thirtieth", "fortieth", "fiftieth", "sixtieth", "seventieth", "eightieth", "ninetieth",
    )

    private fun numberWordEn(n: Long): String? {
        if (n < 0L) return null
        if (n < 20L) return ONES_EN[n.toInt()]
        if (n < 100L) {
            val t = (n / 10L).toInt()
            val o = (n % 10L).toInt()
            return if (o == 0) TENS_EN[t] else "${TENS_EN[t]}-${ONES_EN[o]}"
        }
        return when (n) {
            100L -> "one hundred"
            1000L -> "one thousand"
            10_000L -> "ten thousand"
            1_000_000L -> "one million"
            100_000_000L -> "one hundred million"
            else -> null
        }
    }

    /** Numeric English ordinal: `1st`, `2nd`, `3rd`, `47th`. */
    private fun ordinalNumEn(n: Long): String {
        val mod100 = ((n % 100L) + 100L).toInt() % 100
        val suffix = when {
            mod100 in 11..13 -> "th"
            mod100 % 10 == 1 -> "st"
            mod100 % 10 == 2 -> "nd"
            mod100 % 10 == 3 -> "rd"
            else -> "th"
        }
        return "$n$suffix"
    }

    private fun ordinalEn(n: Long): String {
        if (n < 0L) return n.toString()
        if (n < 20L) return ONES_ORDINAL_EN[n.toInt()]
        if (n < 100L) {
            val t = (n / 10L).toInt()
            val o = (n % 10L).toInt()
            return if (o == 0) TENS_ORDINAL_EN[t] else "${TENS_EN[t]}-${ONES_ORDINAL_EN[o]}"
        }
        return when (n) {
            100L -> "hundredth"
            1000L -> "thousandth"
            10_000L -> "ten-thousandth"
            else -> "${n}th"
        }
    }

    private val ONES_ES = arrayOf(
        "cero", "uno", "dos", "tres", "cuatro", "cinco", "seis", "siete", "ocho", "nueve",
        "diez", "once", "doce", "trece", "catorce", "quince", "dieciséis", "diecisiete",
        "dieciocho", "diecinueve", "veinte", "veintiuno", "veintidós", "veintitrés",
        "veinticuatro", "veinticinco", "veintiséis", "veintisiete", "veintiocho", "veintinueve",
    )
    private val TENS_ES = arrayOf("", "", "veinte", "treinta", "cuarenta", "cincuenta", "sesenta", "setenta", "ochenta", "noventa")

    private fun numberWordEs(n: Long): String? {
        if (n < 0L) return null
        if (n < 30L) return ONES_ES[n.toInt()]
        if (n < 100L) {
            val t = (n / 10L).toInt()
            val o = (n % 10L).toInt()
            return if (o == 0) TENS_ES[t] else "${TENS_ES[t]} y ${ONES_ES[o]}"
        }
        return when (n) {
            100L -> "cien"
            1000L -> "mil"
            10_000L -> "diez mil"
            1_000_000L -> "un millón"
            100_000_000L -> "cien millones"
            else -> null
        }
    }

    private val ORDINAL_ONES_ES = arrayOf(
        "", "primero", "segundo", "tercero", "cuarto", "quinto", "sexto", "séptimo", "octavo", "noveno",
        "décimo", "undécimo", "duodécimo", "decimotercero", "decimocuarto", "decimoquinto",
        "decimosexto", "decimoséptimo", "decimoctavo", "decimonoveno",
    )
    private val ORDINAL_TENS_ES = arrayOf(
        "", "", "vigésimo", "trigésimo", "cuadragésimo", "quincuagésimo",
        "sexagésimo", "septuagésimo", "octogésimo", "nonagésimo",
    )

    private fun ordinalEs(n: Long): String {
        if (n <= 0L) return n.toString()
        if (n < 20L) return ORDINAL_ONES_ES[n.toInt()]
        if (n < 100L) {
            val t = (n / 10L).toInt()
            val o = (n % 10L).toInt()
            return if (o == 0) ORDINAL_TENS_ES[t] else "${ORDINAL_TENS_ES[t]} ${ORDINAL_ONES_ES[o]}"
        }
        return when (n) {
            100L -> "centésimo"
            else -> "${n}.º"
        }
    }

    private fun ordinalEsApocopated(n: Long): String {
        val ordinal = ordinalEs(n)
        return when {
            ordinal.endsWith("primero") -> ordinal.removeSuffix("primero") + "primer"
            ordinal.endsWith("tercero") -> ordinal.removeSuffix("tercero") + "tercer"
            else -> ordinal
        }
    }
}
