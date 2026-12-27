package com.huabi.lens.language

import java.util.Locale

/**
 * Pinyin formatting helpers. CC-CEDICT stores pinyin in numbered form
 * ("Bei3 jing1") but the app displays tone-marked form ("Běi jīng"). This
 * object owns the conversion so the dictionary manager and any new caller
 * (per-hanzi detail, overlays, Anki cards…) stay in lock-step — there was a
 * character-row drift bug because each path did its own thing.
 */
object PinyinFormatter {

    private val BRACKET_REGEX = Regex("""\[([^\[\]]+)\]""")

    /**
     * Converts numbered pinyin ("fu4 wu4") to tone-marked pinyin ("fù wù").
     * Tone 5 (neutral) drops the digit without adding a mark. Leading-letter
     * capitalization is preserved so proper nouns like "Bei3 jing1" render as
     * "Běi jīng" instead of lowercased.
     *
     * Idempotent on already-formatted strings: the regex only fires when a
     * syllable ends in an ASCII digit.
     */
    /** CC-CEDICT writes ü as "u:" (e.g. "nu:3" for 女 nǚ); some data uses the
     *  legacy "v". Fold both to ü. Single source of ü-spelling normalization,
     *  shared by [numberedToToneMarks] and [canonicalReading]. */
    private fun foldUmlaut(s: String): String =
        s.replace("u:", "ü").replace('v', 'ü')

    fun numberedToToneMarks(numbered: String): String {
        if (numbered.isEmpty()) return numbered
        val out = StringBuilder(numbered.length)
        var last = 0
        for (match in PINYIN_TOKEN.findAll(numbered)) {
            if (match.range.first > last) out.append(numbered, last, match.range.first)
            out.append(convertNumberedToken(match.value))
            last = match.range.last + 1
        }
        if (last < numbered.length) out.append(numbered, last, numbered.length)
        return out.toString()
    }

    /**
     * One numbered-pinyin token: Latin letters (plus "ü"/"u:"), optionally
     * followed by a tone digit 0-5. Matching per token rather than splitting
     * on spaces alone lets unspaced numbered readings ("dong1xi1", "Xi1an1")
     * convert too, while apostrophes, hyphens and spaces pass through
     * untouched.
     */
    private val PINYIN_TOKEN = Regex("[A-Za-züÜêÊ:]+[0-5]?")

    private fun convertNumberedToken(token: String): String {
        val tone = token.lastOrNull()?.digitToIntOrNull() ?: return token
        val rawBase = token.dropLast(1)
        if (rawBase.isEmpty()) return token
        // Shouted labels ("CO2", "NO2") are not numbered readings: CC-CEDICT
        // capitalises proper nouns with one leading capital only.
        if (rawBase.length > 1 && rawBase.all { it.isUpperCase() }) return token
        // Now that it's a numbered pinyin syllable, fold ü ("u:"/legacy "v").
        // "Lv5" / "Lv.2" are level labels: a capital V there never means ü.
        if (rawBase.contains('v') && rawBase.any { it.isUpperCase() }) return token
        // A single capital letter plus a digit ("A1", "E3", "O2") is a label,
        // not a proper-noun syllable.
        if (rawBase.length == 1 && rawBase[0].isUpperCase()) return token
        val base = foldUmlaut(rawBase)
        val lower = base.lowercase(Locale.ROOT)
        // A token with no vowel (or the erhua "r") is not a pinyin syllable:
        // leave chemistry and labels such as "H2O", "N5" or "CO2" exact.
        if (lower.none { it in PINYIN_VOWELS } && lower != "r") return token
        // Require a real Hanyu Pinyin syllable so version strings, labels and
        // English + digit ("version2", "player1", "O2O", "co2", "A1B2") pass
        // through untouched.
        if (!PinyinRuby.isPinyinSyllable(lower)) return token
        // Tone 0 and tone 5 are both neutral: drop the digit, add no mark.
        if (tone == 0 || tone == 5) return base
        val wasCapital = base.firstOrNull()?.isUpperCase() == true
        // Pinyin syllables are ASCII — ROOT avoids Turkish-locale
        // devices mangling "Yin" into "yın".
        val marked = applyToneMark(lower, tone)
        return if (wasCapital) marked.replaceFirstChar { it.uppercase(Locale.ROOT) } else marked
    }

    private const val PINYIN_VOWELS = "aeiouüê"

    /**
     * A reading's syllables as tone-marked pinyin, one token per syllable,
     * whatever format a dictionary wrote it in: numbered ("dong1 xi5",
     * "dong1xi1"), tone-marked ("dōng xī", "dōng-xī", "dōng'xī"), decomposed
     * accents or Zhuyin ([Zhuyin]). Apostrophes, hyphens and whitespace
     * separate syllables. Unspaced tone-marked readings ("dōngxī") cannot be
     * split reliably and stay one token; callers that need per-character
     * alignment fall back when the token count does not match.
     */
    fun syllablesOf(reading: String?): List<String> {
        if (reading.isNullOrBlank()) return emptyList()
        val pinyin = (Zhuyin.toNumberedPinyin(reading.trim()) ?: reading).trim()
        // Numbered input: one PINYIN_TOKEN per syllable, so an unspaced
        // numbered reading still yields separate syllables. Tone-marked input
        // has no digits and splits on its separators instead. A reading mixing
        // both ("dōng xi5": imported rows sometimes do) goes through
        // numberedToToneMarks first, which keeps the tone-marked syllable
        // intact, rather than losing its tone-marked letters as token gaps.
        val numbered = PINYIN_TOKEN.findAll(pinyin).any { m -> m.value.last().isDigit() }
        val raw = when {
            numbered && pinyin.any { it in TONE_MARKED_LETTERS } -> splitToneMarked(numberedToToneMarks(pinyin))
            numbered -> PINYIN_TOKEN.findAll(pinyin).map { convertNumberedToken(it.value) }.filter { it.isNotEmpty() }.toList()
            else -> splitToneMarked(pinyin)
        }
        return raw.map { java.text.Normalizer.normalize(it, java.text.Normalizer.Form.NFC) }
    }

    private val SYLLABLE_SEPARATOR = Regex("[\\s'’\\-·]+")
    private const val TONE_MARKED_LETTERS = "āáǎàēéěèīíǐìōóǒòūúǔùǖǘǚǜ"

    /**
     * A tone-marked reading as syllables. Punctuation tokens CC-CEDICT keeps
     * for punctuation inside a headword (一不做，二不休 reads "yī bù zuò , èr
     * bù xiū") are dropped: only tokens carrying a letter are syllables, so a
     * comma is never counted against the word's hanzi.
     */
    private fun splitToneMarked(reading: String): List<String> =
        reading.split(SYLLABLE_SEPARATOR).filter { it.isNotEmpty() && it.any(Char::isLetter) }

    /**
     * True when [a] and [b] denote the same reading regardless of whether
     * pinyin is numbered ("dong1 xi1") or tone-marked ("dōng xī").
     * [numberedToToneMarks] is idempotent and a no-op on strings without a
     * trailing tone digit (kana, already-tone-marked pinyin), so this stays an
     * exact comparison for Japanese/Korean readings and only bridges the
     * numbered↔tone-marked gap between the ZH source dict (tone-marked when the
     * app reads it) and the CFDICT/HanDeDict target packs (stored numbered).
     */
    fun readingsEqual(a: String, b: String): Boolean =
        a == b || canonicalPinyin(a) == canonicalPinyin(b)

    /**
     * Case- and ü-normalized form of a reading syllable for equality
     * comparison: lowercased (Locale.ROOT, so a Turkish-locale 'I' doesn't
     * become 'ı') with CC-CEDICT "u:" / legacy "v" folded to ü. Shared by the
     * heteronym disambiguator so source readings and HanLP context pinyin are
     * matched through one canonical form rather than a divergent copy.
     */
    fun canonicalReading(syllable: String): String =
        foldUmlaut(syllable.lowercase(Locale.ROOT))

    private val TONE_DIGIT_RUN = Regex("([1-5])(?=[A-Za-z])")
    private val SYLLABLE_JOINERS = Regex("[\\s'’\\-]")

    /**
     * One key for comparing a pinyin reading across the formats dictionaries
     * write it in: numbered ("dong1 xi1", "dong1xi1") or tone-marked ("dōng
     * xī", "dōngxī"), with or without spaces, apostrophes or hyphens between
     * syllables, "u:" / "v" or ü, composed or decomposed tone marks. Case is
     * KEPT: CC-CEDICT's capital initial marks a proper noun, and Lǐ is not
     * lǐ. A reading written in Zhuyin is read as its pinyin first ([Zhuyin]),
     * so "ㄉㄨㄥ˙ㄒㄧ" is dōngxi; Zhuyin has no capital, so its key is
     * never a proper noun's. The imported-term filter compares pack and
     * imported readings through it for Chinese
     * ([com.huabi.lens.yomitan.YomitanDataStore.readingKeyFor]), and the
     * Hanzi row groups an imported character dictionary's rows by it
     * ([ChineseEntryGroups.hanziDetail]); nothing displays it.
     */
    fun canonicalPinyin(reading: String): String {
        val pinyin = Zhuyin.toNumberedPinyin(reading) ?: reading
        val spaced = TONE_DIGIT_RUN.replace(pinyin.trim(), "$1 ")
        val marked = foldUmlaut(numberedToToneMarks(spaced))
        return java.text.Normalizer.normalize(SYLLABLE_JOINERS.replace(marked, ""), java.text.Normalizer.Form.NFC)
    }

    /**
     * CC-CEDICT definitions embed pinyin cross-references in brackets, e.g.
     * `"capital of Hebei Province 河北省[He2 bei3 sheng3] in China"`. Convert
     * only the content inside `[...]` so numeric tones become accents while
     * surrounding English text (which may legitimately contain digits like
     * "H2O") is left untouched.
     */
    fun convertPinyinInBrackets(text: String): String =
        BRACKET_REGEX.replace(text) { m ->
            "[${numberedToToneMarks(m.groupValues[1])}]"
        }

    private fun applyToneMark(syllable: String, tone: Int): String {
        // Standard rule: mark goes on 'a' or 'e' if present, 'o' in 'ou',
        // else the last vowel.
        val vowels = "aeiouüê"
        val toneMap = mapOf(
            'a' to arrayOf("ā", "á", "ǎ", "à"),
            'e' to arrayOf("ē", "é", "ě", "è"),
            'ê' to arrayOf("ê", "ế", "ê\u030C", "ề"),
            'i' to arrayOf("ī", "í", "ǐ", "ì"),
            'o' to arrayOf("ō", "ó", "ǒ", "ò"),
            'u' to arrayOf("ū", "ú", "ǔ", "ù"),
            'ü' to arrayOf("ǖ", "ǘ", "ǚ", "ǜ"),
        )
        // ü is already folded from "u:"/"v" upstream (foldUmlaut).
        val s = syllable

        val idx = when {
            'a' in s -> s.indexOf('a')
            'e' in s -> s.indexOf('e')
            'ê' in s -> s.indexOf('ê')
            "ou" in s -> s.indexOf('o')
            else -> s.indexOfLast { it in vowels }
        }
        if (idx < 0) return s
        val vowel = s[idx]
        val marked = toneMap[vowel]?.getOrNull(tone - 1) ?: return s
        return s.substring(0, idx) + marked + s.substring(idx + 1)
    }
}
