package com.huabi.lens.language

import android.content.Context
import java.util.Locale
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/**
 * Shared first pass for short standalone lines in every sentence-translation
 * surface (emulator readout, Reader cards, capture editors):
 *  - checked dictionary glosses beat a tiny NMT model for single words like
 *    "おとこのこ！", "おんなのこ！", "セーブ" or "はじめまして！";
 *  - common name-entry/menu prompts have verified English renderings;
 *  - degenerate NMT outputs ("nyako!", "shhhhh") are rejected upstream by
 *    [OfflineFallbackTranslators.isDegenerateTranslation].
 */
object ShortLineTranslation {

    private const val MAX_DICTIONARY_WORD_CHARS = 8

    /** Thai has no inter-word spaces and packs vowels/tone marks into the same
     *  code point run as their consonant. Measure a Thai headword by code
     *  points and Thai Character Clusters (TCC) instead of UTF-16 chars, so a
     *  normal dictionary word (ประเทศไทย, มหาวิทยาลัย) is not rejected for its
     *  combining marks while whole unspaced clauses still fall through to NMT. */
    private const val MAX_THAI_DICTIONARY_WORD_CODEPOINTS = 12
    private const val MAX_THAI_DICTIONARY_WORD_CLUSTERS = 8

    /** Punctuation/quotes that may wrap a standalone line but are not part of
     *  the dictionary headword. */
    private const val EDGE_PUNCTUATION =
        "！!？?…‥。、.,「」『』“”‘’\"'（）()【】《》〈〉:：;；"

    /** Closing wrappers ignored when deciding whether a source line ended in
     *  "!" or "?" (e.g. 「おんなのこ！」 ends with 」). */
    private const val CLOSING_WRAPPERS = "」』】）》〉”’\"')）]｝}"

    private val COMMON_EN_OVERRIDES = mapOf(
        "おなまえをどうぞ" to "Please enter your name",
        "きみのなまえ" to "Your name",
        "なまえをいれてください" to "Please enter a name",
    )

    /** Verified Thai name-entry prompts worth pinning to natural English
     *  instead of leaving them to a tiny NMT model. Keys are normalized with
     *  [normalizeWord], so surrounding punctuation/quotes are stripped. */
    private val COMMON_TH_EN_OVERRIDES = mapOf(
        "ชื่อของคุณ" to "Your name",
        "กรุณาใส่ชื่อ" to "Please enter your name",
        "กรุณาใส่ชื่อของคุณ" to "Please enter your name",
        "ใส่ชื่อ" to "Enter your name",
    )

    private val SPACED_ELLIPSIS =
        Regex("[ \\t\\u00A0\\u3000]*\\.(?:[ \\t\\u00A0\\u3000]*\\.){2,}")

    /** Returns a checked translation for a short line, or null to use NMT. */
    suspend fun tryTranslate(
        ctx: Context,
        text: String,
        source: SourceLangId,
        targetLang: String,
    ): String? {
        val clean = text.trim()
        if (clean.isEmpty()) return null
        val target = normalizeLanguageTag(targetLang)
        if (target.isEmpty()) return null
        if (source != SourceLangId.JA && source != SourceLangId.ZH &&
            source != SourceLangId.ZH_HANT && source != SourceLangId.KO &&
            source != SourceLangId.TH
        ) {
            return null
        }
        // Same-language lines and script conversion are not translation work:
        // never run the dictionary/NMT path for ja->ja, zh->zh-Hant, th->th-TH, etc.
        if (isSameLanguage(source, target)) return null
        val key = normalizeWord(clean)
        if (key.isEmpty()) return null
        if (primarySubtag(target) == "en") {
            val overrides = when (source) {
                SourceLangId.JA -> COMMON_EN_OVERRIDES
                SourceLangId.TH -> COMMON_TH_EN_OVERRIDES
                else -> null
            }
            overrides?.get(key)?.let { gloss ->
                formatGloss(gloss, clean).takeIf { it.isNotEmpty() }?.let { return it }
            }
        }
        if (!isDictionaryCandidate(key, source)) return null
        val gloss = dictionaryGloss(ctx, key, source, target) ?: return null
        if (OfflineFallbackTranslators.isDegenerateTranslation(gloss)) return null
        return formatGloss(gloss, clean).takeIf { it.isNotEmpty() }
    }

    /**
     * True when [targetLang] names the same language as [source]'s translation
     * code (variants and regions collapse: ja-JP == ja, zh-Hant == zh).
     */
    fun isSameLanguage(source: SourceLangId, targetLang: String): Boolean {
        val target = normalizeLanguageTag(targetLang)
        if (target.isEmpty()) return false
        val sourceCode = SourceLanguageProfiles[source].translationCode
            .lowercase(Locale.ROOT)
        return primarySubtag(target) == sourceCode.substringBefore('-')
    }

    /** True when [word] is a plausible single dictionary headword for [source]:
     *  no internal whitespace, short, and written in the source script. */
    internal fun isDictionaryCandidate(word: String, source: SourceLangId): Boolean {
        if (word.isEmpty()) return false
        if (word.any { it.isWhitespace() }) return false
        if (source == SourceLangId.TH) return isThaiDictionaryCandidate(word)
        if (word.length > MAX_DICTIONARY_WORD_CHARS) return false
        return when (source) {
            SourceLangId.JA -> word.any { it.isKana() || it.isHan() }
            SourceLangId.ZH, SourceLangId.ZH_HANT -> word.any { it.isHan() }
            SourceLangId.KO -> word.any { it.isHangul() }
            else -> false
        }
    }

    /**
     * Thai headword check: Thai script only (no Latin/CJK/digits/punctuation
     * mixed in), at least one Thai consonant, no orphan/leading combining mark,
     * and a short length measured in code points and TCC clusters. Thai vowels
     * and tone marks are combining code points; counting raw chars would reject
     * valid words such as ปั่น or ชื่อ and accept unspaced sentence fragments
     * twice as long.
     */
    private fun isThaiDictionaryCandidate(word: String): Boolean {
        val codePoints = word.codePointCount(0, word.length)
        if (codePoints > MAX_THAI_DICTIONARY_WORD_CODEPOINTS) return false
        var hasConsonant = false
        for (c in word) {
            when {
                c.isThaiConsonant() -> hasConsonant = true
                // A combining mark must follow a base consonant; a word may
                // not begin with one or consist only of marks.
                c.isThaiCombiningMark() -> if (!hasConsonant) return false
                c.isThaiVowelLetter() -> Unit
                // ๆ (maiyamok) is a legitimate word-internal repetition mark.
                c == '\u0E46' -> if (!hasConsonant) return false
                else -> return false
            }
        }
        if (!hasConsonant) return false
        return ThaiCharacterCluster.clusters(word).size <= MAX_THAI_DICTIONARY_WORD_CLUSTERS
    }

    /**
     * True when a dictionary gloss is actually written in script the target
     * language uses and is not an untranslated leftover from the source:
     * English needs a Latin letter, Chinese needs Han, Korean needs Hangul,
     * Japanese may use kana or Han, Thai needs Thai letters (and rejects any
     * CJK/Hangul text). Kana/Hangul are rejected for targets that do not use
     * them, so a stray source-script definition never leaks through as a
     * "translation".
     */
    internal fun glossFitsTarget(gloss: String, targetLang: String): Boolean {
        val target = normalizeLanguageTag(targetLang)
        val targetId = SourceLangId.fromCode(target)
        if (targetId == SourceLangId.TH) {
            // Thai target: require real Thai letters (not just Thai digits or
            // punctuation), and never let Japanese/Chinese/Korean source text
            // leak through as a "Thai" gloss.
            if (gloss.any { it.isKana() || it.isHangul() || it.isHan() }) return false
            return gloss.any { it.isThaiLetter() }
        }
        if (targetId != SourceLangId.JA && gloss.any { it.isKana() }) return false
        if (targetId != SourceLangId.KO && gloss.any { it.isHangul() }) return false
        if (targetId != null) {
            val profile = SourceLanguageProfiles[targetId]
            if (gloss.none { profile.isScriptChar(it) }) return false
        } else if (gloss.none { it.isLetter() }) {
            return false
        }
        return true
    }

    /**
     * Conservative presentation cleanup shared by NMT sentence output and
     * dictionary glosses: trims, collapses spaced ellipses (". . ." -> "..."),
     * drops dangling comma/semicolon endings, and capitalizes the first cased
     * letter unless it looks like a deliberate camelCase brand ("iPhone").
     * It never changes script or CJK spacing.
     */
    fun cleanNmtOutput(text: String, capitalize: Boolean = true): String {
        var out = text.trim()
        if (out.isEmpty()) return out
        out = SPACED_ELLIPSIS.replace(out, "...").trim()
        if (out.isEmpty()) return out
        out = out.trimEnd { it in ",，、;；" }.trimEnd()
        if (out.isEmpty()) return out
        return if (capitalize) capitalizeFirstLetter(out) else out
    }

    /** Sentence-style presentation for a dictionary gloss: capital first
     *  letter and keep !/? from the source line. */
    fun formatGloss(gloss: String, sourceLine: String): String {
        var out = cleanNmtOutput(gloss)
        if (out.isEmpty()) return out
        out = stripTrailingGlossPunctuation(out)
        if (out.isEmpty()) return out
        val suffix = terminalPunctuation(sourceLine)
        if (suffix.isNotEmpty() && !out.endsWith(suffix)) out += suffix
        return out
    }

    private fun stripTrailingGlossPunctuation(text: String): String {
        // Preserve an ellipsis as a unit instead of eating all of its dots.
        if (text.endsWith("...") || text.endsWith("…")) return text
        var out = text
        while (out.isNotEmpty() && out.last() in ".;；。") {
            out = out.dropLast(1).trimEnd()
        }
        return out
    }

    private fun terminalPunctuation(sourceLine: String): String {
        val tail = sourceLine.trimEnd { it.isWhitespace() || it in CLOSING_WRAPPERS }
        return when (tail.lastOrNull()) {
            '！', '!' -> "!"
            '？', '?' -> "?"
            else -> ""
        }
    }

    private fun capitalizeFirstLetter(text: String): String {
        val index = text.indexOfFirst { it.isLetter() }
        if (index < 0) return text
        val ch = text[index]
        // Thai has no case; `isLowerCase()` is already false for Thai letters,
        // and this early return makes the no-casing-script contract explicit.
        if (ch in THAI_RANGE) return text
        if (!ch.isLowerCase()) return text
        // Leave deliberate camelCase spellings such as iPhone/eBay alone.
        if (index + 1 < text.length && text[index + 1].isUpperCase()) return text
        return text.substring(0, index) + ch.uppercaseChar() + text.substring(index + 1)
    }

    private fun normalizeLanguageTag(tag: String): String =
        tag.trim().replace('_', '-').lowercase(Locale.ROOT)

    private fun primarySubtag(tag: String): String = tag.substringBefore('-')

    private fun normalizeWord(raw: String): String =
        raw.trim().trim { it in EDGE_PUNCTUATION }.trim()

    private suspend fun dictionaryGloss(
        ctx: Context,
        word: String,
        source: SourceLangId,
        target: String,
    ): String? {
        if ((source == SourceLangId.ZH || source == SourceLangId.ZH_HANT) &&
            !LanguagePackStore.isInstalled(ctx.applicationContext, SourceLangId.ZH)
        ) return null
        if (source == SourceLangId.TH &&
            !LanguagePackStore.isInstalled(ctx.applicationContext, SourceLangId.TH)
        ) return null
        val engine = try {
            SourceLanguageEngines.get(ctx.applicationContext, source)
        } catch (e: CancellationException) {
            throw e
        } catch (_: Throwable) {
            null
        } ?: return null
        val response = try {
            withContext(Dispatchers.IO) { engine.lookup(word, null) }
        } catch (e: CancellationException) {
            throw e
        } catch (_: Throwable) {
            null
        } ?: return null
        return response.entries.asSequence()
            .flatMap { it.senses.asSequence() }
            .flatMap { it.targetDefinitions.asSequence() }
            .map { it.trim().trimEnd(';', '；', '.', '。') }
            .firstOrNull { it.isNotEmpty() && glossFitsTarget(it, target) }
    }

    private fun Char.isKana(): Boolean =
        this in '\u3040'..'\u30FF' || this in '\uFF65'..'\uFF9F'

    private fun Char.isHan(): Boolean =
        this in '\u4E00'..'\u9FFF' || this in '\u3400'..'\u4DBF' ||
            this in '\uF900'..'\uFAFF'

    private fun Char.isHangul(): Boolean =
        this in '\uAC00'..'\uD7A3' || this in '\u1100'..'\u11FF' ||
            this in '\u3130'..'\u318F' || this in '\uA960'..'\uA97F' ||
            this in '\uD7B0'..'\uD7FF'

    private fun Char.isThaiConsonant(): Boolean = this in 'ก'..'ฮ'

    /** Thai combining marks: mai han-akat, sara i/ii/ue/uee/u/uu + phinthu,
     *  and the tone/diacritic marks above the base consonant. */
    private fun Char.isThaiCombiningMark(): Boolean =
        this == '\u0E31' || this in '\u0E34'..'\u0E3A' || this in '\u0E47'..'\u0E4E'

    /** Thai vowel letters that occupy their own code point (sara a/aa/am and
     *  the leading vowels เ แ โ ใ ไ). Marks are handled separately. */
    private fun Char.isThaiVowelLetter(): Boolean =
        this in '\u0E30'..'\u0E33' || this in '\u0E40'..'\u0E45'

    /** Any Thai block letter usable as script evidence for a Thai target
     *  gloss (digits/punctuation are not letters). */
    private fun Char.isThaiLetter(): Boolean = this in THAI_RANGE && this.isLetter()
}
