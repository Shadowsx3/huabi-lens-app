package com.huabi.lens.news

import android.content.Context
import com.huabi.lens.grammar.ChineseGrammarDatabase
import com.huabi.lens.grammar.GrammarDatabase
import com.huabi.lens.grammar.GrammarPoint
import com.huabi.lens.language.HintTextAnnotation
import com.huabi.lens.language.InflectionTag
import com.huabi.lens.language.SourceLanguageEngine
import com.huabi.lens.language.THAI_RANGE
import com.huabi.lens.language.TokenSpan
import kotlinx.coroutines.CancellationException
import kotlin.math.ceil
import kotlin.math.min

/**
 * Narrow view of the installed [SourceLanguageEngine] that the news reader
 * needs: word segmentation with lookup forms/readings and hint annotations
 * (Japanese furigana, Chinese pinyin). The production adapter is
 * [asNewsTextEngine]; tests implement this small interface directly.
 */
interface NewsTextEngine {
    suspend fun tokenizeForBoxes(text: String): List<TokenSpan>

    suspend fun annotateForHintText(text: String): List<HintTextAnnotation>
}

/** Wrap a live [SourceLanguageEngine] as the reader's [NewsTextEngine]. */
fun SourceLanguageEngine.asNewsTextEngine(): NewsTextEngine = object : NewsTextEngine {
    override suspend fun tokenizeForBoxes(text: String): List<TokenSpan> =
        this@asNewsTextEngine.tokenizeForBoxes(text)

    override suspend fun annotateForHintText(text: String): List<HintTextAnnotation> =
        this@asNewsTextEngine.annotateForHintText(text)
}

/** Estimated JLPT band. Always an estimate: JLPT publishes no official lists. */
data class LevelEstimate(
    val level: String,
    val label: String,
    val isEstimate: Boolean,
    val confidence: Float,
    val reasons: List<String>,
)

/** A vocabulary candidate with its dictionary form and occurrence count. */
data class VocabCandidate(
    val surface: String,
    val lemma: String,
    val reading: String = "",
    val count: Int = 1,
    val hasKanji: Boolean = false,
)

data class AnalyzedSentence(
    val index: Int,
    val paragraphIndex: Int,
    val sentenceIndexInParagraph: Int,
    val text: String,
    val grammarPoints: List<GrammarPoint> = emptyList(),
)

data class AnalyzedParagraph(
    val index: Int,
    val text: String,
    val sentences: List<AnalyzedSentence>,
    val grammarPoints: List<GrammarPoint> = emptyList(),
)

/** Everything the reader derives from one article body. */
data class NewsAnalysis(
    val paragraphs: List<AnalyzedParagraph>,
    val sentences: List<AnalyzedSentence>,
    val vocabulary: List<VocabCandidate>,
    val grammarPoints: List<GrammarPoint>,
    val hints: Map<Int, List<HintTextAnnotation>>,
    val level: LevelEstimate,
    val wordCount: Int,
    val charCount: Int,
    val readingMinutes: Int,
)

/** One tappable word-box token of a reader sentence. */
data class ReaderToken(
    val surface: String,
    val lookupForm: String,
    val reading: String = "",
    val inflections: List<InflectionTag> = emptyList(),
    /**
     * True when no tokenizer was available (or it returned nothing) and this
     * token is the whole sentence as plain reading text rather than a single
     * dictionary-lookup box. Such tokens render wrapped, unbounded and are
     * never tappable for lookup.
     */
    val isFallback: Boolean = false,
) {
    val isWord: Boolean get() = !isFallback && surface.any { it.isLetterOrDigit() }
}

data class ReaderSentence(
    val index: Int,
    val text: String,
    val tokens: List<ReaderToken>,
)

data class ReaderParagraph(
    val index: Int,
    val text: String,
    val sentences: List<ReaderSentence>,
    val grammarPoints: List<GrammarPoint>,
)

/** Display-ready article: paragraphs of word-box sentences plus the analysis. */
data class ReaderDocument(
    val paragraphs: List<ReaderParagraph>,
    val sentences: List<ReaderSentence>,
    val analysis: NewsAnalysis,
) {
    val totalSentences: Int get() = sentences.size
}

/**
 * Pure/suspending text tools for the news reader:
 *  - sentence splitting for Japanese and Chinese punctuation,
 *  - a transparent JLPT-style difficulty estimate (heuristic, never official),
 *  - vocabulary extraction (token-based when a language engine is installed,
 *    regex-based fallback for plain JVM use),
 *  - grammar-point matching through [GrammarDatabase.matchSentence] (injected
 *    as a lambda so plain tests can supply a fake and Robolectric tests /
 *    the app use the real database),
 *  - reader tokens with furigana/pinyin readings from the existing
 *    [SourceLanguageEngine] API (`tokenizeForBoxes`, `annotateForHintText`).
 */
object NewsTextAnalyzer {

    // ------------------------------------------------------------- sentences

    private val SENTENCE_TERMINATORS = "。！？!?"
    private val CLOSERS = "」』）)】》〉”\"’'"
    private val SPACE_RUN = Regex("[\\s\\u3000]+")

    /**
     * Split [text] into sentences. Breaks after 。！？!? (plus any repeated
     * terminators and closing quotes), and at line breaks. ASCII periods are
     * not break points so decimals and abbreviations survive.
     */
    fun splitSentences(text: String, language: String? = null): List<String> {
        if (text.isBlank()) return emptyList()
        val lang = language?.trim()?.lowercase().orEmpty()
        if (lang.startsWith("ko")) {
            // Korean uses whitespace: ASCII periods are real sentence ends.
            return com.huabi.lens.ui.reader.ReaderSentences.splitMultilingual(text)
                .map { SPACE_RUN.replace(it.text, " ").trim() }
                .filter { sentence -> sentence.isNotEmpty() && sentence.any { it.isLetterOrDigit() } }
        }
        if (lang.startsWith("th")) return splitThaiSentences(text)
        if (lang.startsWith("en")) {
            // English uses ASCII full stops: split with the shared multilingual
            // splitter (which protects decimals and common abbreviations) so a
            // paragraph is not shown as one giant sentence.
            return com.huabi.lens.ui.reader.ReaderSentences.splitMultilingual(text)
                .map { SPACE_RUN.replace(it.text, " ").trim() }
                .filter { sentence -> sentence.isNotEmpty() && sentence.any { it.isLetterOrDigit() } }
        }
        // Shared, quote/bracket-balanced splitter: never drops half-width
        // closers or splits inside 「」/『』/（） pairs.
        return com.huabi.lens.language.JapaneseSentenceSplitter.split(text)
            .map { SPACE_RUN.replace(it.text, " ").trim() }
            .filter { sentence -> sentence.isNotEmpty() && sentence.any { it.isLetterOrDigit() } }
    }

    /**
     * Thai is written without inter-word spaces and usually marks a sentence
     * or clause boundary with a space rather than a full stop. Split on
     * whitespace at bracket/quote depth zero (keeping a parenthetical or an
     * opening quote attached to its lead-in), then run the shared CJK
     * terminator splitter over each chunk so 。！？ punctuation or a line
     * break still ends a sentence when a feed uses it.
     */
    private fun splitThaiSentences(text: String): List<String> {
        val chunks = ArrayList<String>()
        val n = text.length
        var start = 0
        var depth = 0
        var straightQuote = false
        var curlyQuote = false
        var angleQuote = false
        fun emit(end: Int) {
            val piece = text.substring(start, end).trim()
            if (piece.isNotEmpty()) chunks.add(piece)
        }
        var i = 0
        while (i < n) {
            val c = text[i]
            when {
                c == '\n' || c == '\r' -> {
                    emit(i)
                    if (c == '\r' && i + 1 < n && text[i + 1] == '\n') i++
                    start = i + 1
                    depth = 0
                    straightQuote = false
                    curlyQuote = false
                    angleQuote = false
                }
                c.isWhitespace() -> {
                    var j = i + 1
                    while (j < n && text[j].isWhitespace() && text[j] != '\n' && text[j] != '\r') j++
                    val next = if (j < n) text[j] else null
                    val inside = depth > 0 || straightQuote || curlyQuote || angleQuote
                    // A repetition/abbreviation mark or combining vowel/tone mark
                    // continues the previous Thai word; the space before ๆ in
                    // "ต่าง ๆ" is typography, not a sentence break.
                    val thaiContinuesPrevious = next != null && (
                        next == 'ๆ' || next == 'ໆ' || next == '\u0E2F' ||
                            next == '\u0E31' || next in '\u0E34'..'\u0E3A' ||
                            next in '\u0E47'..'\u0E4E'
                        )
                    val attachesToNext = thaiContinuesPrevious ||
                        next == '(' || next == '（' || next == '[' || next == '【' ||
                        next == '“' || next == '«' || next == '"' ||
                        next == ')' || next == '）' || next == ']' || next == '】' ||
                        next == '”' || next == '»'
                    if (!inside && !attachesToNext && next != null && next != '\n' && next != '\r') {
                        emit(i)
                        start = j
                    }
                    i = j
                    continue
                }
                else -> when (c) {
                    '(', '（', '[', '【' -> depth++
                    ')', '）', ']', '】' -> if (depth > 0) depth--
                    '"' -> straightQuote = !straightQuote
                    '“' -> curlyQuote = true
                    '”' -> curlyQuote = false
                    '«' -> angleQuote = true
                    '»' -> angleQuote = false
                }
            }
            i++
        }
        emit(n)
        val out = ArrayList<String>()
        for (chunk in chunks) {
            for (slice in com.huabi.lens.language.JapaneseSentenceSplitter.split(chunk)) {
                val sentence = SPACE_RUN.replace(slice.text, " ").trim()
                if (sentence.isNotEmpty() && sentence.any { ch -> ch.isLetterOrDigit() }) out.add(sentence)
            }
        }
        return out
    }

    // --------------------------------------------------------- level estimate

    private val ADVANCED_KANJI: Set<Char> = (
        "療庁募沿築歓福祉遭遇崩廃礁陛劾癒曖昧脅威摂是如扶巡脚抵胴愉憩"
        ).toSet()

    private val ADVANCED_WORDS = listOf(
        "伴う", "至る", "占める", "踏まえ", "見据え", "めぐる", "巡る", "図る", "掲げる", "盛り込む",
        "求められる", "懸念", "影響", "実施", "検討", "協議", "調整", "導入", "推進", "強化", "拡大",
        "把握", "確保", "促進", "支援", "連携", "取り組み", "方針", "見通し", "背景", "課題", "状況",
        "分野", "対象", "関係者", "自治体", "企業", "政府", "発表", "報道", "取材", "声明", "公表",
    )

    private val EASY_WORDS = listOf(
        "です", "ます", "ました", "ません", "でした", "ある", "いる", "する", "なる", "こと", "もの",
        "ため", "から", "まで", "そして", "しかし", "毎日", "今日", "明日", "昨日", "人", "学生", "先生",
        "学校", "会社", "電車", "天気", "ニュース", "日本", "日本語", "話す", "読む", "書く", "聞く", "行く",
        "来る", "見る", "食べる", "飲む", "買う", "大きい", "小さい", "新しい", "古い", "高い", "安い",
        "多い", "少ない", "良い", "悪い", "好き", "嫌い", "便利", "簡単", "大切", "必要", "時間", "朝", "昼",
        "夜", "今", "週", "月", "年", "ください", "でしょう", "ましょう",
    )

    private val LEVELS = listOf("N5", "N4", "N3", "N2", "N1")

    // Chinese uses HSK 1-6, never JLPT N-bands: there is no JLPT for Chinese.
    // Chinese has no kana and nearly every character is a Han character, so
    // the Japanese kanji-density and kanji-list signals say nothing about
    // difficulty there. HSK grading uses sentence/article length plus a small
    // formal-vs-easy vocabulary signal instead.
    private val CHINESE_LEVELS = listOf("HSK 1", "HSK 2", "HSK 3", "HSK 4", "HSK 5", "HSK 6")
    private const val CHINESE_DEFAULT_LEVEL = "HSK 4"
    private val CHINESE_FORMAL_WORDS = listOf(
        "政府", "经济", "政策", "实施", "推进", "企业", "社会", "影响", "问题", "进行", "表示", "认为",
        "目前", "未来", "计划", "项目", "合作", "国际", "市场", "技术", "发展", "研究", "调查", "报告",
        "发布", "会议", "制度", "管理", "服务", "安全", "环境", "建设", "支持", "组织", "机构", "专家",
    )
    private val CHINESE_EASY_WORDS = listOf(
        "今天", "明天", "昨天", "天气", "很好", "我们", "你们", "他们", "什么", "这个", "那个", "喜欢",
        "朋友", "学校", "老师", "学生", "吃饭", "喝水", "公园", "一起", "开心", "快乐", "漂亮", "早上",
    )

    // Korean uses the CEFR bands (A1-C2) instead of JLPT: there is no Korean
    // JLPT, Hangul carries none of the kanji-density signal, and grammar
    // matching is skipped. Grading leans on sentence/article length plus a
    // small formal-vs-easy vocabulary signal, like Chinese.
    private val KOREAN_LEVELS = listOf("A1", "A2", "B1", "B2", "C1", "C2")
    private const val KOREAN_DEFAULT_LEVEL = "B1"
    private val KOREAN_FORMAL_WORDS = listOf(
        "정부", "대통령", "국회", "정당", "정책", "경제", "사회", "기업", "시장", "산업",
        "발표", "밝혔다", "전했다", "설명했다", "관계자", "기자", "조사", "연구", "검토",
        "계획", "문제", "상황", "영향", "지원", "강화", "확대", "협력", "발생", "우려",
        "전망", "대책", "논의", "요구", "결정", "확인", "주장", "지적", "시행", "마련",
    )
    private val KOREAN_EASY_WORDS = listOf(
        "오늘", "내일", "어제", "날씨", "우리", "친구", "학교", "선생님", "학생", "가족",
        "좋아요", "재미있어요", "감사합니다", "안녕하세요", "먹어요", "가요", "와요",
        "봐요", "해요", "있어요", "없어요", "많아요", "커요", "작아요",
    )

    // Thai uses the CEFR bands too: there is no Thai JLPT, Thai script carries
    // no kanji-density signal and Japanese grammar matching is skipped. Thai
    // text has no inter-word spaces, so grading leans on the space-delimited
    // sentence/clause length plus a small formal-vs-easy vocabulary signal.
    private val THAI_LEVELS = listOf("A1", "A2", "B1", "B2", "C1", "C2")
    private const val THAI_DEFAULT_LEVEL = "B1"
    private val THAI_FORMAL_WORDS = listOf(
        "รัฐบาล", "ประธานาธิบดี", "นายกรัฐมนตรี", "เศรษฐกิจ", "สังคม", "บริษัท", "ตลาด",
        "อุตสาหกรรม", "ประกาศ", "เปิดเผย", "กล่าวว่า", "รายงาน", "เจ้าหน้าที่", "ผู้สื่อข่าว",
        "สอบสวน", "วิจัย", "ตรวจสอบ", "แผน", "ปัญหา", "สถานการณ์", "ผลกระทบ", "สนับสนุน",
        "เสริมสร้าง", "ขยาย", "ความร่วมมือ", "เกิดขึ้น", "กังวล", "แนวโน้ม", "มาตรการ",
        "หารือ", "เรียกร้อง", "ตัดสินใจ", "ยืนยัน", "บังคับใช้", "จัดทำ",
    )
    private val THAI_EASY_WORDS = listOf(
        "วันนี้", "พรุ่งนี้", "เมื่อวาน", "อากาศ", "เรา", "เพื่อน", "โรงเรียน", "ครู",
        "นักเรียน", "ครอบครัว", "ชอบ", "สนุก", "ขอบคุณ", "สวัสดี", "กิน", "ไป", "มา",
        "ดู", "ทำ", "มี", "ไม่มี", "มาก", "ใหญ่", "เล็ก",
    )

    // English custom feeds use the CEFR bands too: there is no JLPT for
    // English, and Japanese kanji-density / grammar signals say nothing about
    // English text. Word count, sentence length and a small formal-vs-easy
    // vocabulary signal set the band (like Korean/Thai).
    private val ENGLISH_LEVELS = listOf("A1", "A2", "B1", "B2", "C1", "C2")
    private const val ENGLISH_DEFAULT_LEVEL = "B1"
    private val ENGLISH_FORMAL_WORDS = setOf(
        "government", "president", "minister", "economy", "economic", "society", "company",
        "companies", "market", "industry", "announced", "reported", "officials", "investigation",
        "research", "review", "policy", "policies", "statement", "according", "measures",
        "decision", "confirmed", "support", "cooperation", "concern", "trend", "impact",
        "situation", "problem", "international", "development", "security", "parliament",
    )
    private val ENGLISH_EASY_WORDS = setOf(
        "today", "tomorrow", "yesterday", "weather", "we", "our", "friend", "friends", "school",
        "teacher", "student", "students", "family", "like", "fun", "thanks", "hello", "eat",
        "go", "come", "see", "make", "have", "good", "big", "small", "very", "happy",
    )
    private val ENGLISH_WORD_RUN = Regex("[A-Za-z]+(?:['’][A-Za-z]+)?")

    /**
     * Heuristic difficulty estimate. Not an official JLPT rating and never
     * presented as one: the UI labels it "estimate". Longer sentences, denser
     * kanji use, N2/N1-leaning vocabulary, hard grammar matches and a longer,
     * more detailed article push the band up; short sentences, lighter kanji
     * use, common beginner words, N5/N4 grammar matches and short briefs push
     * it down. Length matters on its own: a long article with the same
     * sentence style as a short brief needs more stamina and carries more
     * vocabulary, so identical style at three times the length scores higher.
     */
    fun estimateLevel(
        text: String,
        grammarLevels: List<String> = emptyList(),
        sourceLevel: String? = null,
        clampToSource: Boolean = false,
        language: String? = null,
    ): LevelEstimate {
        val clean = text.trim()
        if (NewsLanguages.isKorean(language)) {
            return estimateKoreanLevel(clean, sourceLevel, clampToSource)
        }
        if (NewsLanguages.isThai(language)) {
            return estimateThaiLevel(clean, sourceLevel, clampToSource)
        }
        if (NewsLanguages.isChinese(language)) {
            return estimateChineseLevel(clean, sourceLevel, clampToSource)
        }
        if (NewsLanguages.isEnglish(language)) {
            return estimateEnglishLevel(clean, sourceLevel, clampToSource)
        }
        val normalizedSource = sourceLevel?.trim()?.uppercase()?.takeIf { it in LEVELS }
        if (clean.isEmpty()) {
            return if (normalizedSource != null) {
                LevelEstimate(normalizedSource, normalizedSource, isEstimate = false, confidence = 0.9f, reasons = listOf("source_level"))
            } else {
                LevelEstimate("N3", "N3", isEstimate = false, confidence = 0f, reasons = listOf("empty"))
            }
        }
        val content = clean.filter { !it.isWhitespace() }
        val total = content.length
        val sentences = splitSentences(clean).size.coerceAtLeast(1)
        val avgLen = total.toFloat() / sentences
        val kanjiCount = content.count { isKanji(it) }
        val kanjiRatio = if (total == 0) 0f else kanjiCount.toFloat() / total

        var score = 0.0f
        var lengthScore = 0.0f
        if (total >= 12) {
            when {
                avgLen > 55f -> score += 2f
                avgLen > 38f -> score += 1f
                avgLen < 20f -> score -= 1f
            }
            when {
                kanjiRatio > 0.42f -> score += 2f
                kanjiRatio > 0.31f -> score += 1f
                kanjiRatio < 0.18f -> score -= 1f
            }
            // Article length (characters): a long, detailed story is harder
            // than a short brief in the same style. Thresholds are on total
            // non-whitespace characters; short briefs get a small nudge down.
            lengthScore = when {
                total >= 1200 -> 2.5f
                total >= 700 -> 2.0f
                total >= 400 -> 1.5f
                total >= 200 -> 1.0f
                total <= 80 -> -0.5f
                else -> 0f
            }
            score += lengthScore
        }
        val advancedKanji = content.count { it in ADVANCED_KANJI }
        if (advancedKanji >= 4) score += 2f else if (advancedKanji >= 1) score += 1f
        val advancedWords = ADVANCED_WORDS.count { clean.contains(it) }
        if (advancedWords >= 2) score += 2f else if (advancedWords >= 1) score += 1f
        val easyWords = EASY_WORDS.count { clean.contains(it) }
        if (easyWords >= 3) score -= 1f
        val hardGrammar = grammarLevels.count { it == "N1" || it == "N2" }
        val easyGrammar = grammarLevels.count { it == "N5" || it == "N4" }
        if (hardGrammar > 0) score += 2f else if (easyGrammar > 0) score -= 1f

        var level = when {
            total < 8 -> normalizedSource ?: "N3"
            score >= 5f -> "N1"
            score >= 3f -> "N2"
            score >= 1f -> "N3"
            score <= -4f -> "N5"
            score <= -1f -> "N4"
            else -> "N3"
        }
        // A graded source (NHK News Web Easy is editorially N4) sets the
        // ceiling: length or kanji density must not relabel a long Easy story
        // as N3/N2 while the feed card still says N4. The heuristic score and
        // reasons stay in the report for transparency; only the displayed band
        // is clamped to the source ceiling. Other feeds (NHK News N3, custom
        // RSS) stay unclamped so advanced stories can still estimate N2/N1.
        val heuristicLevel = level
        if (clampToSource && normalizedSource != null) {
            val sourceRank = LEVELS.indexOf(normalizedSource)
            val estimatedRank = LEVELS.indexOf(level)
            if (sourceRank >= 0 && estimatedRank > sourceRank) level = normalizedSource
        }
        val confidence = (0.5f + min(0.4f, kotlin.math.abs(score) * 0.07f)).coerceIn(0.5f, 0.9f)
        val baseReasons = listOf(
            "chars=$total",
            "sentences=$sentences",
            "avg_sentence=%.1f".format(avgLen),
            "kanji_ratio=%.2f".format(kanjiRatio),
            "length=%.1f".format(lengthScore),
            "advanced_kanji=$advancedKanji",
            "advanced_words=$advancedWords",
            "easy_words=$easyWords",
            "grammar=hard:$hardGrammar,easy:$easyGrammar",
            "score=%.1f".format(score),
        )
        val clampReasons = if (clampToSource && normalizedSource != null && level != heuristicLevel) {
            listOf("heuristic_level=$heuristicLevel", "source_ceiling=$normalizedSource")
        } else {
            emptyList()
        }
        val reasons = baseReasons + clampReasons
        return LevelEstimate(level = level, label = level, isEstimate = true, confidence = confidence, reasons = reasons)
    }

    /**
     * Chinese difficulty estimate on the HSK 1-6 scale. Chinese news never
     * shows JLPT N-bands. Sentence length, article length and a small
     * formal-vs-easy vocabulary signal set the band; a legacy N-band source
     * value is ignored rather than carried over.
     */
    private fun estimateChineseLevel(
        clean: String,
        sourceLevel: String?,
        clampToSource: Boolean,
    ): LevelEstimate {
        val normalizedSource = normalizeHskLevel(sourceLevel)
        if (clean.isEmpty()) {
            return if (normalizedSource != null) {
                LevelEstimate(normalizedSource, normalizedSource, isEstimate = false, confidence = 0.9f, reasons = listOf("source_level"))
            } else {
                LevelEstimate(CHINESE_DEFAULT_LEVEL, CHINESE_DEFAULT_LEVEL, isEstimate = false, confidence = 0f, reasons = listOf("empty"))
            }
        }
        val content = clean.filter { !it.isWhitespace() }
        val total = content.length
        val sentences = splitSentences(clean, "zh").size.coerceAtLeast(1)
        val avgLen = total.toFloat() / sentences
        var score = 0.0f
        var lengthScore = 0.0f
        if (total >= 12) {
            // Chinese sentences pack more meaning per character than
            // Japanese kana-heavy sentences; only very short fragments are
            // penalised as beginner style.
            when {
                avgLen > 55f -> score += 2f
                avgLen > 38f -> score += 1f
                avgLen < 12f -> score -= 1f
            }
            lengthScore = when {
                total >= 1200 -> 2.5f
                total >= 700 -> 2.0f
                total >= 400 -> 1.5f
                total >= 200 -> 1.0f
                total >= 150 -> 0.5f
                total <= 80 -> -0.5f
                else -> 0f
            }
            score += lengthScore
        }
        val formalWords = CHINESE_FORMAL_WORDS.count { clean.contains(it) }
        if (formalWords >= 3) score += 2f else if (formalWords >= 1) score += 1f
        val easyWords = CHINESE_EASY_WORDS.count { clean.contains(it) }
        if (easyWords >= 3) score -= 1f

        var level = when {
            total < 8 -> normalizedSource ?: CHINESE_DEFAULT_LEVEL
            score >= 4.0f -> "HSK 6"
            score >= 2.2f -> "HSK 5"
            score >= 0.4f -> "HSK 4"
            score >= -1.8f -> "HSK 3"
            score >= -3.2f -> "HSK 2"
            else -> "HSK 1"
        }
        val heuristicLevel = level
        if (clampToSource && normalizedSource != null) {
            val sourceRank = CHINESE_LEVELS.indexOf(normalizedSource)
            val estimatedRank = CHINESE_LEVELS.indexOf(level)
            if (sourceRank >= 0 && estimatedRank > sourceRank) level = normalizedSource
        }
        val confidence = (0.5f + min(0.4f, kotlin.math.abs(score) * 0.07f)).coerceIn(0.5f, 0.9f)
        val reasons = listOf(
            "chars=$total",
            "sentences=$sentences",
            "avg_sentence=%.1f".format(avgLen),
            "length=%.1f".format(lengthScore),
            "chinese=true",
            "chinese_formal=$formalWords",
            "chinese_easy=$easyWords",
            "score=%.1f".format(score),
        ) + if (clampToSource && normalizedSource != null && level != heuristicLevel) {
            listOf("heuristic_level=$heuristicLevel", "source_ceiling=$normalizedSource")
        } else {
            emptyList()
        }
        return LevelEstimate(level = level, label = level, isEstimate = true, confidence = confidence, reasons = reasons)
    }

    /** Accepts "HSK 4", "hsk4" and similar spellings and returns the canonical band. */
    private fun normalizeHskLevel(raw: String?): String? {
        val compact = raw?.trim()?.uppercase()?.replace('_', ' ')?.replace(Regex("\\s+"), " ") ?: return null
        val spaced = when {
            compact.startsWith("HSK ") -> compact
            compact.startsWith("HSK") -> "HSK " + compact.removePrefix("HSK").trim()
            else -> return null
        }
        return spaced.takeIf { it in CHINESE_LEVELS }
    }

    /** Default level label for a custom or built-in feed in [language]. */
    fun defaultLevelFor(language: String?): String = when {
        NewsLanguages.isKorean(language) -> KOREAN_DEFAULT_LEVEL
        NewsLanguages.isThai(language) -> THAI_DEFAULT_LEVEL
        NewsLanguages.isEnglish(language) -> ENGLISH_DEFAULT_LEVEL
        NewsLanguages.isChinese(language) -> CHINESE_DEFAULT_LEVEL
        else -> "N3"
    }

    /**
     * English difficulty estimate on the CEFR scale. Never returns a JLPT
     * band: English has no kanji/kana signal and no Japanese grammar matches
     * here. Sentence length, article length (words) and a small formal/easy
     * vocabulary signal set the band. A legacy N-band source level is ignored.
     */
    private fun estimateEnglishLevel(
        clean: String,
        sourceLevel: String?,
        clampToSource: Boolean,
    ): LevelEstimate {
        val normalizedSource = sourceLevel?.trim()?.uppercase()?.takeIf { it in ENGLISH_LEVELS }
        if (clean.isEmpty()) {
            return if (normalizedSource != null) {
                LevelEstimate(normalizedSource, normalizedSource, isEstimate = false, confidence = 0.9f, reasons = listOf("source_level"))
            } else {
                LevelEstimate(ENGLISH_DEFAULT_LEVEL, ENGLISH_DEFAULT_LEVEL, isEstimate = false, confidence = 0f, reasons = listOf("empty"))
            }
        }
        val words = ENGLISH_WORD_RUN.findAll(clean).map { it.value.lowercase() }.toList()
        val wordCount = words.size
        if (wordCount < 4) {
            val fallback = normalizedSource ?: ENGLISH_DEFAULT_LEVEL
            return LevelEstimate(fallback, fallback, isEstimate = true, confidence = 0.5f, reasons = listOf("english=true", "words=$wordCount"))
        }
        val sentences = splitSentences(clean, "en").size.coerceAtLeast(1)
        val avgWords = wordCount.toFloat() / sentences
        var score = 0.0f
        var lengthScore = 0.0f
        if (wordCount >= 8) {
            when {
                avgWords > 28f -> score += 2f
                avgWords > 22f -> score += 1f
                avgWords < 9f -> score -= 1f
            }
            lengthScore = when {
                wordCount >= 400 -> 2.5f
                wordCount >= 220 -> 2.0f
                wordCount >= 120 -> 1.5f
                wordCount >= 60 -> 1.0f
                wordCount <= 15 -> -0.5f
                else -> 0f
            }
            score += lengthScore
        }
        val wordSet = words.toSet()
        val formalWords = wordSet.count { it in ENGLISH_FORMAL_WORDS }
        if (formalWords >= 3) score += 2f else if (formalWords >= 1) score += 1f
        val easyWords = wordSet.count { it in ENGLISH_EASY_WORDS }
        if (easyWords >= 3) score -= 1f
        var level = when {
            score >= 4.5f -> "C1"
            score >= 2.5f -> "B2"
            score >= 0f -> "B1"
            score >= -2f -> "A2"
            else -> "A1"
        }
        val heuristicLevel = level
        if (clampToSource && normalizedSource != null) {
            val sourceRank = ENGLISH_LEVELS.indexOf(normalizedSource)
            val estimatedRank = ENGLISH_LEVELS.indexOf(level)
            if (sourceRank >= 0 && estimatedRank > sourceRank) level = normalizedSource
        }
        val confidence = (0.5f + min(0.4f, kotlin.math.abs(score) * 0.07f)).coerceIn(0.5f, 0.9f)
        val reasons = listOf(
            "words=$wordCount",
            "sentences=$sentences",
            "avg_words=%.1f".format(avgWords),
            "length=%.1f".format(lengthScore),
            "english=true",
            "english_formal=$formalWords",
            "english_easy=$easyWords",
            "score=%.1f".format(score),
        ) + if (clampToSource && normalizedSource != null && level != heuristicLevel) {
            listOf("heuristic_level=$heuristicLevel", "source_ceiling=$normalizedSource")
        } else {
            emptyList()
        }
        return LevelEstimate(level = level, label = level, isEstimate = true, confidence = confidence, reasons = reasons)
    }

    /**
     * Korean difficulty estimate on the CEFR scale. Never returns a JLPT
     * band: Korean has no JLPT, no kana/kanji density signal and no grammar
     * matches here. Sentence length and article length set the base, and a
     * small formal/easy news vocabulary signal nudges it up or down. An
     * editorial source level outside A1-C2 (for example a legacy "N3" saved
     * on a Korean custom feed) is ignored rather than shown on a Korean
     * article.
     */
    private fun estimateKoreanLevel(
        clean: String,
        sourceLevel: String?,
        clampToSource: Boolean,
    ): LevelEstimate {
        val normalizedSource = sourceLevel?.trim()?.uppercase()?.takeIf { it in KOREAN_LEVELS }
        if (clean.isEmpty()) {
            return if (normalizedSource != null) {
                LevelEstimate(normalizedSource, normalizedSource, isEstimate = false, confidence = 0.9f, reasons = listOf("source_level"))
            } else {
                LevelEstimate(KOREAN_DEFAULT_LEVEL, KOREAN_DEFAULT_LEVEL, isEstimate = false, confidence = 0f, reasons = listOf("empty"))
            }
        }
        val content = clean.filter { !it.isWhitespace() }
        val total = content.length
        val sentences = splitSentences(clean, "ko").size.coerceAtLeast(1)
        val avgLen = total.toFloat() / sentences
        var score = 0.0f
        var lengthScore = 0.0f
        if (total >= 12) {
            when {
                avgLen > 55f -> score += 2f
                avgLen > 38f -> score += 1f
                avgLen < 20f -> score -= 1f
            }
            lengthScore = when {
                total >= 1200 -> 2.5f
                total >= 700 -> 2.0f
                total >= 400 -> 1.5f
                total >= 200 -> 1.0f
                total <= 80 -> -0.5f
                else -> 0f
            }
            score += lengthScore
        }
        val formalWords = KOREAN_FORMAL_WORDS.count { clean.contains(it) }
        if (formalWords >= 3) score += 2f else if (formalWords >= 1) score += 1f
        val easyWords = KOREAN_EASY_WORDS.count { clean.contains(it) }
        if (easyWords >= 3) score -= 1f

        var level = when {
            total < 8 -> normalizedSource ?: KOREAN_DEFAULT_LEVEL
            score >= 4.5f -> "C1"
            score >= 2.5f -> "B2"
            score >= 0f -> "B1"
            score >= -2f -> "A2"
            else -> "A1"
        }
        val heuristicLevel = level
        if (clampToSource && normalizedSource != null) {
            val sourceRank = KOREAN_LEVELS.indexOf(normalizedSource)
            val estimatedRank = KOREAN_LEVELS.indexOf(level)
            if (sourceRank >= 0 && estimatedRank > sourceRank) level = normalizedSource
        }
        val confidence = (0.5f + min(0.4f, kotlin.math.abs(score) * 0.07f)).coerceIn(0.5f, 0.9f)
        val reasons = listOf(
            "chars=$total",
            "sentences=$sentences",
            "avg_sentence=%.1f".format(avgLen),
            "length=%.1f".format(lengthScore),
            "korean=true",
            "korean_formal=$formalWords",
            "korean_easy=$easyWords",
            "score=%.1f".format(score),
        ) + if (clampToSource && normalizedSource != null && level != heuristicLevel) {
            listOf("heuristic_level=$heuristicLevel", "source_ceiling=$normalizedSource")
        } else {
            emptyList()
        }
        return LevelEstimate(level = level, label = level, isEstimate = true, confidence = confidence, reasons = reasons)
    }

    /**
     * Thai difficulty estimate on the CEFR scale. Never returns a JLPT band:
     * Thai has no JLPT, no kanji-density signal and no grammar matches here.
     * Thai has no inter-word spaces, so the sentence count comes from the
     * space-delimited Thai splitter; sentence/article length plus a small
     * formal-vs-easy news vocabulary signal set the band. A legacy editorial
     * level outside A1-C2 (for example "N3" saved on a Thai custom feed) is
     * ignored rather than shown on a Thai article.
     */
    private fun estimateThaiLevel(
        clean: String,
        sourceLevel: String?,
        clampToSource: Boolean,
    ): LevelEstimate {
        val normalizedSource = sourceLevel?.trim()?.uppercase()?.takeIf { it in THAI_LEVELS }
        if (clean.isEmpty()) {
            return if (normalizedSource != null) {
                LevelEstimate(normalizedSource, normalizedSource, isEstimate = false, confidence = 0.9f, reasons = listOf("source_level"))
            } else {
                LevelEstimate(THAI_DEFAULT_LEVEL, THAI_DEFAULT_LEVEL, isEstimate = false, confidence = 0f, reasons = listOf("empty"))
            }
        }
        val content = clean.filter { !it.isWhitespace() }
        val total = content.length
        val sentences = splitSentences(clean, "th").size.coerceAtLeast(1)
        val avgLen = total.toFloat() / sentences
        var score = 0.0f
        var lengthScore = 0.0f
        if (total >= 12) {
            when {
                avgLen > 55f -> score += 2f
                avgLen > 38f -> score += 1f
                avgLen < 20f -> score -= 1f
            }
            lengthScore = when {
                total >= 1200 -> 2.5f
                total >= 700 -> 2.0f
                total >= 400 -> 1.5f
                total >= 200 -> 1.0f
                total <= 80 -> -0.5f
                else -> 0f
            }
            score += lengthScore
        }
        val formalWords = THAI_FORMAL_WORDS.count { clean.contains(it) }
        if (formalWords >= 3) score += 2f else if (formalWords >= 1) score += 1f
        val easyWords = THAI_EASY_WORDS.count { clean.contains(it) }
        if (easyWords >= 3) score -= 1f

        var level = when {
            total < 8 -> normalizedSource ?: THAI_DEFAULT_LEVEL
            score >= 4.5f -> "C1"
            score >= 2.5f -> "B2"
            score >= 0f -> "B1"
            score >= -2f -> "A2"
            else -> "A1"
        }
        val heuristicLevel = level
        if (clampToSource && normalizedSource != null) {
            val sourceRank = THAI_LEVELS.indexOf(normalizedSource)
            val estimatedRank = THAI_LEVELS.indexOf(level)
            if (sourceRank >= 0 && estimatedRank > sourceRank) level = normalizedSource
        }
        val confidence = (0.5f + min(0.4f, kotlin.math.abs(score) * 0.07f)).coerceIn(0.5f, 0.9f)
        val reasons = listOf(
            "chars=$total",
            "sentences=$sentences",
            "avg_sentence=%.1f".format(avgLen),
            "length=%.1f".format(lengthScore),
            "thai=true",
            "thai_formal=$formalWords",
            "thai_easy=$easyWords",
            "score=%.1f".format(score),
        ) + if (clampToSource && normalizedSource != null && level != heuristicLevel) {
            listOf("heuristic_level=$heuristicLevel", "source_ceiling=$normalizedSource")
        } else {
            emptyList()
        }
        return LevelEstimate(level = level, label = level, isEstimate = true, confidence = confidence, reasons = reasons)
    }

    // ------------------------------------------------------------- vocabulary

    private val KANJI_RUN = Regex("[\\u4e00-\\u9fff々]{2,}")
    private val KATAKANA_RUN = Regex("[\\u30a0-\\u30ffー]{2,}")
    private val KATAKANA_STOP = setOf("です", "ます", "から", "まで", "より", "けど", "ので", "のに", "そう", "こう", "どう", "どこ", "どれ", "どの", "だれ", "なに", "いつ", "ここ", "そこ", "あれ", "これ", "それ", "あの", "この", "その")
    private val HIRAGANA_STOP = setOf(
        "ました", "ません", "でした", "ましょう", "ください", "下さい", "でしょう", "ながら", "けれど", "しかし", "そして",
        "から", "まで", "より", "など", "くらい", "ぐらい", "ほど", "だけ", "しか", "ばかり", "とか", "なんか", "なんて",
        "ちゃん", "さん", "くん", "さま", "これ", "それ", "あれ", "この", "その", "あの", "ここ", "そこ", "あそこ",
        "こちら", "そちら", "あちら", "どれ", "どの", "どこ", "いつ", "だれ", "なに", "でも", "まだ", "もう", "すぐ",
        "とても", "ちょっと", "いつも", "きっと", "たぶん", "やはり", "ただし", "つまり", "たとえば", "および", "または",
        "による", "によって", "について", "として", "にとって", "に対して", "において", "における", "ため", "よう", "わけ",
        "はず", "つもり", "こと", "もの", "ところ", "ほう", "まま", "うち", "あいだ", "ばあい", "それでは", "では", "じゃ",
        "じゃあ", "はい", "いいえ", "ええ", "ああ", "まあ", "うん", "いや", "いえ", "しています", "していました", "しています",
        "されている", "している", "されて", "されており", "であり", "ではなく", "ではない", "じゃない", "なかった", "なくて",
        "れる", "られる", "せる", "させる", "たがる", "そう", "らしい", "ようです", "みたい", "だけど", "だけれど", "けれども",
    )
    private val LATIN_STOP = setOf(
        "the", "and", "for", "with", "from", "that", "this", "are", "was", "were", "has", "have", "been", "will", "not", "but",
        "you", "your", "its", "into", "over", "after", "before", "about", "more", "than", "then", "they", "their", "them",
    )
    /** Chinese function words and light verbs that are never vocabulary
     *  candidates for study. Only applied to Chinese articles. */
    private val CHINESE_STOP = setOf(
        "的", "了", "是", "在", "我", "你", "他", "她", "它", "我们", "你们", "他们", "她们", "它们",
        "这", "那", "这个", "那个", "这些", "那些", "一个", "一些", "和", "与", "及", "或", "或者",
        "但", "但是", "可是", "因为", "所以", "如果", "虽然", "而且", "并且", "以及", "把", "被", "给",
        "对", "从", "到", "向", "于", "为", "着", "过", "得", "地", "之", "其", "以", "而", "且",
        "就", "也", "都", "很", "还", "又", "再", "更", "最", "不", "没", "没有", "别", "吗", "呢",
        "吧", "啊", "呀", "哦", "嘛", "么", "什么", "怎么", "为什么", "哪", "哪里", "谁", "几", "多少",
        "时候", "可以", "能", "会", "要", "想", "应该", "需要", "有", "不是", "上", "下", "中", "里", "外",
        "前", "后", "并", "便", "却", "才", "只", "太", "非常", "已经", "正在", "将", "还", "由", "让",
    )

    /** Korean particles, endings, light verbs and function words that are
     *  never vocabulary candidates. Applied both to engine tokens (morphemes
     *  such as 은/는/을) and to the whitespace fallback (standalone 그리고,
     *  있습니다, ...). */
    val KOREAN_STOP = setOf(
        "은", "는", "이", "가", "을", "를", "의", "에", "에서", "으로", "로", "도", "만", "와", "과",
        "요", "이다", "아니다", "하다", "되다", "있다", "없다", "그", "이", "저", "것", "수", "때",
        "그것", "이것", "저것", "여기", "거기", "저기", "무엇", "누구", "언제", "어디", "어떻게", "왜",
        "그리고", "하지만", "그러나", "그래서", "또는", "및", "등", "때문", "위해", "통해", "대해",
        "관련", "대한", "있는", "없는", "하는", "되는", "했다", "한다", "하고", "하며", "하여", "해서",
        "된", "할", "까지", "부터", "에게", "한테", "보다", "처럼", "같이", "매우", "아주", "정말",
        "너무", "가장", "다시", "이미", "아직", "모든", "우리", "여러분", "입니다", "습니다", "합니다",
        "됩니다", "있습니다", "없습니다", "했습니다", "되었습니다",
    )

    /** Hangul syllable run (2+ syllables) for the no-engine Korean fallback. */
    private val KOREAN_WORD_RUN = Regex("[\\uAC00-\\uD7A3]{2,}")

    /** Thai particles, pronouns, prepositions, light verbs and function words
     *  that are never vocabulary candidates. Applied to the Thai segmenter's
     *  tokens and to the no-engine fallback. */
    val THAI_STOP = setOf(
        "ที่", "ใน", "ของ", "และ", "การ", "เป็น", "ได้", "ให้", "ว่า", "ก็", "จะ", "มี", "ไม่",
        "ไป", "มา", "กับ", "จาก", "โดย", "เพื่อ", "แต่", "หรือ", "เมื่อ", "ถ้า", "เพราะ", "ทั้ง",
        "นี้", "นั้น", "ซึ่ง", "อยู่", "แล้ว", "ยัง", "ต้อง", "อาจ", "ทุก", "คน", "หนึ่ง", "กัน",
        "เอง", "มาก", "น้อย", "ขึ้น", "ลง", "ออก", "เข้า", "อย่าง", "ถึง", "ต่อ", "ตาม", "ก่อน",
        "หลัง", "ระหว่าง", "เช่น", "คือ", "เขา", "เธอ", "เรา", "ผม", "ฉัน", "คุณ", "มัน", "พวก",
        "ท่าน", "ผู้", "อะไร", "ใคร", "ทำไม", "อย่างไร", "เท่าไร", "ๆ", "ค่ะ", "ครับ", "นะ", "สิ",
        "เลย", "จริง", "ด้วย", "จึง", "อีก", "เท่านั้น", "เพียง", "แค่", "กว่า", "ราว", "ประมาณ",
        "ส่วน", "หลาย", "บาง", "ใด", "ใดๆ", "ทุกๆ", "ทั้งหลาย",
    )

    /** Thai letter run for the no-engine fallback. The real reader tokenizes
     *  through ThaiEngine's dictionary segmenter; without an engine this only
     *  keeps whitespace/punctuation-delimited Thai runs (a crude fallback,
     *  never a claim of dictionary word segmentation). */
    private val THAI_WORD_RUN = Regex("[\\u0E00-\\u0E7F]+")

    /**
     * Vocabulary candidates from tokenizer spans: content words only
     * (kanji words, katakana words of two or more, hiragana content words of
     * three or more, Latin words of three or more that are not stopwords;
     * Korean keeps Hangul content words and drops [KOREAN_STOP]; Thai keeps
     * Thai words and drops [THAI_STOP]), deduplicated by lemma and ordered by
     * count then first appearance.
     */
    fun vocabularyFromTokens(
        tokens: List<TokenSpan>,
        chinese: Boolean = false,
        korean: Boolean = false,
        thai: Boolean = false,
    ): List<VocabCandidate> {
        class Acc(var surface: String, val lemma: String, var reading: String, var count: Int, val firstIndex: Int, val hasKanji: Boolean)
        val byLemma = LinkedHashMap<String, Acc>()
        tokens.forEachIndexed { index, token ->
            val surface = token.surface.trim()
            if (surface.isEmpty()) return@forEachIndexed
            val lemma = token.lookupForm.trim().ifEmpty { surface }
            if (!isVocabToken(surface, lemma, chinese, korean, thai)) return@forEachIndexed
            // Only a surface that IS the dictionary form carries its own
            // reading; an inflected occurrence (来ました) would show the
            // conjugated reading (きました) beside the lemma 来る.
            val reading = if (surface == lemma) token.reading?.trim().orEmpty() else ""
            val existing = byLemma[lemma]
            if (existing == null) {
                byLemma[lemma] = Acc(surface, lemma, reading, 1, index, surface.any { isKanji(it) } || lemma.any { isKanji(it) } || surface.contains('々'))
            } else {
                existing.count++
                if (existing.reading.isEmpty() && reading.isNotEmpty()) existing.reading = reading
            }
        }
        return byLemma.values
            .sortedWith(compareByDescending<Acc> { it.count }.thenBy { it.firstIndex })
            .map { VocabCandidate(surface = it.surface, lemma = it.lemma, reading = it.reading, count = it.count, hasKanji = it.hasKanji) }
    }

    private fun isVocabToken(
        surface: String,
        lemma: String,
        chinese: Boolean = false,
        korean: Boolean = false,
        thai: Boolean = false,
    ): Boolean {
        if (surface.none { it.isLetter() }) return false
        if (surface.all { it.isDigit() }) return false
        if (korean) {
            if (surface.none { isHangul(it) } && lemma.none { isHangul(it) }) return false
            if (surface in KOREAN_STOP || lemma in KOREAN_STOP) return false
            return true
        }
        if (thai) {
            val thaiLetter = { c: Char -> c in THAI_RANGE && c.isLetter() }
            if (surface.none(thaiLetter) && lemma.none(thaiLetter)) return false
            if (surface in THAI_STOP || lemma in THAI_STOP) return false
            if (surface.length < 2) return false
            return true
        }
        val hasKanji = surface.any { isKanji(it) } || lemma.any { isKanji(it) } || surface.contains('々')
        if (hasKanji) {
            if (chinese && (surface in CHINESE_STOP || lemma in CHINESE_STOP)) return false
            return true
        }
        val hasKatakana = surface.any { isKatakana(it) }
        if (hasKatakana) return surface.count { isKatakana(it) } >= 2 && surface !in KATAKANA_STOP
        if (surface.all { isHiragana(it) }) {
            if (surface.length < 3) return false
            if (surface in HIRAGANA_STOP || lemma in HIRAGANA_STOP) return false
            return true
        }
        if (surface.all { it.isLetter() }) {
            if (surface.length < 3) return false
            return surface.lowercase() !in LATIN_STOP
        }
        return false
    }

    /**
     * Regex fallback vocabulary extraction for plain text without a language
     * engine: kanji runs (2+) and katakana runs (2+) for Japanese/Chinese;
     * for Korean ([korean] true) Hangul syllable runs of two or more that are
     * not [KOREAN_STOP] (a crude whitespace-level word split, since Hangul
     * has no spaces inside eojeol and no engine means no morphological
     * analysis); for Thai ([thai] true) letter runs of two or more that are
     * not [THAI_STOP] (similarly crude: the real dictionary segmentation
     * needs the TH pack's [com.huabi.lens.language.ThaiEngine]). Used in
     * tests and when no dictionary pack is installed.
     */
    fun extractVocabulary(
        text: String,
        chinese: Boolean = false,
        korean: Boolean = false,
        thai: Boolean = false,
        english: Boolean = false,
    ): List<VocabCandidate> {
        class Acc(val word: String, var count: Int, val firstIndex: Int)
        val byWord = LinkedHashMap<String, Acc>()
        if (korean) {
            for (m in KOREAN_WORD_RUN.findAll(text)) {
                val word = m.value
                if (word in KOREAN_STOP) continue
                val existing = byWord[word]
                if (existing == null) byWord[word] = Acc(word, 1, m.range.first) else existing.count++
            }
        } else if (thai) {
            for (m in THAI_WORD_RUN.findAll(text)) {
                val word = m.value
                if (word.length < 2) continue
                if (word.none { c -> c in THAI_RANGE && c.isLetter() }) continue
                if (word in THAI_STOP) continue
                val existing = byWord[word]
                if (existing == null) byWord[word] = Acc(word, 1, m.range.first) else existing.count++
            }
        } else if (english) {
            for (m in ENGLISH_WORD_RUN.findAll(text)) {
                val word = m.value
                val lower = word.lowercase()
                if (word.length < 3 || lower in LATIN_STOP) continue
                if (word.any { it == '\'' || it == '’' }) continue
                // Keep the first-seen spelling as the lemma key (case-folded
                // lookup) so "The" and "the" do not create two candidates.
                val key = lower
                val existing = byWord[key]
                if (existing == null) byWord[key] = Acc(word, 1, m.range.first) else existing.count++
            }
        } else {
            val pattern = Regex("$KANJI_RUN|$KATAKANA_RUN")
            for (m in pattern.findAll(text)) {
                val word = m.value
                if (word in KATAKANA_STOP || word in HIRAGANA_STOP) continue
                if (chinese && word in CHINESE_STOP) continue
                val existing = byWord[word]
                if (existing == null) byWord[word] = Acc(word, 1, m.range.first) else existing.count++
            }
        }
        return byWord.values
            .sortedWith(compareByDescending<Acc> { it.count }.thenBy { it.firstIndex })
            .map {
                VocabCandidate(
                    surface = it.word,
                    lemma = it.word,
                    reading = "",
                    count = it.count,
                    hasKanji = !korean && !thai && !english && (it.word.any { c -> isKanji(c) } || it.word.contains('々')),
                )
            }
    }

    // ------------------------------------------------------------- grammar

    /**
     * The production grammar matcher backed by the bundled grammar database.
     * Kept as a lambda seam so [analyze] stays callable from plain JVM tests
     * with a fake matcher and from the app/Robolectric with the real one.
     */
    fun grammarMatcher(context: Context): (String, Int) -> List<GrammarPoint> = { text, max ->
        GrammarDatabase.matchSentence(context, text, max)
    }

    // -------------------------------------------------------------- analysis

    /**
     * Analyze [article]: split paragraphs into sentences, match grammar
     * points and collect vocabulary. [engine] (the installed language engine
     * for the article's language) supplies tokenizer vocabulary and pinyin /
     * furigana hints; when it is null or fails, pure fallbacks keep the reader
     * usable. Grammar matching only runs when [grammarMatcher] is supplied.
     */
    suspend fun analyze(
        article: NewsArticle,
        engine: NewsTextEngine? = null,
        grammarMatcher: ((String, Int) -> List<GrammarPoint>)? = null,
        sourceLevel: String? = null,
        maxGrammarPerSentence: Int = 4,
    ): NewsAnalysis {
        val paragraphTexts = paragraphTexts(article)
        val fullText = paragraphTexts.joinToString("\n")
        val chinese = NewsLanguages.isChinese(article.language)
        val korean = NewsLanguages.isKorean(article.language)
        val thai = NewsLanguages.isThai(article.language)
        val english = NewsLanguages.isEnglish(article.language)
        val tokens = if (engine != null && fullText.isNotBlank()) {
            safeCall { engine.tokenizeForBoxes(fullText) }.orEmpty()
        } else {
            emptyList()
        }

        val analyzedParagraphs = ArrayList<AnalyzedParagraph>(paragraphTexts.size)
        val allSentences = ArrayList<AnalyzedSentence>()
        val hints = LinkedHashMap<Int, List<HintTextAnnotation>>()
        val allGrammar = LinkedHashMap<String, GrammarPoint>()
        var globalIndex = 0
        for ((pIndex, paragraphText) in paragraphTexts.withIndex()) {
            val sentences = ArrayList<AnalyzedSentence>()
            for ((sIndex, sentenceText) in splitSentences(paragraphText, article.language).withIndex()) {
                // Chinese sentences use the Chinese grammar parser, never the
                // Japanese matcher (kana patterns would misfire). Other
                // languages use the injected matcher as before.
                val points = when {
                    grammarMatcher == null -> emptyList()
                    chinese -> {
                        val zhLang = NewsLanguages.sourceLangId(article.language)
                        val traditional = zhLang == com.huabi.lens.language.SourceLangId.ZH_HANT
                        safeCall {
                            ChineseGrammarDatabase.matchSentence(
                                sentenceText, maxGrammarPerSentence, traditional,
                            )
                        }.orEmpty()
                    }
                    korean || thai || english -> emptyList()
                    else -> safeCall {
                        grammarMatcher.invoke(sentenceText, maxGrammarPerSentence)
                    }.orEmpty()
                }
                val analyzed = AnalyzedSentence(
                    index = globalIndex,
                    paragraphIndex = pIndex,
                    sentenceIndexInParagraph = sIndex,
                    text = sentenceText,
                    grammarPoints = points,
                )
                sentences.add(analyzed)
                allSentences.add(analyzed)
                for (point in points) allGrammar.putIfAbsent(point.id, point)
                if (engine != null) {
                    val sentenceHints = safeCall { engine.annotateForHintText(sentenceText) }.orEmpty()
                    if (sentenceHints.isNotEmpty()) hints[globalIndex] = sentenceHints
                }
                globalIndex++
            }
            val paragraphGrammar = sentences.flatMap { it.grammarPoints }.distinctBy { it.id }.take(8)
            analyzedParagraphs.add(
                AnalyzedParagraph(index = pIndex, text = paragraphText, sentences = sentences, grammarPoints = paragraphGrammar),
            )
        }

        val vocabulary = if (tokens.isNotEmpty()) {
            vocabularyFromTokens(tokens, chinese, korean, thai)
        } else {
            extractVocabulary(fullText, chinese, korean, thai, english)
        }
        val wordCount = tokens.count { it.surface.any { c -> c.isLetterOrDigit() } }
            .takeIf { it > 0 } ?: estimateWordCount(fullText)
        val charCount = fullText.count { !it.isWhitespace() }
        val readingMinutes = estimateReadingMinutes(fullText, article.language)
        val level = estimateLevel(
            text = fullText,
            grammarLevels = allGrammar.values.map { it.level },
            sourceLevel = sourceLevel ?: article.level,
            clampToSource = article.sourceId == NewsSources.NHK_EASY_ID || article.sourceName == NewsSources.NHK_EASY.name,
            language = article.language,
        )
        return NewsAnalysis(
            paragraphs = analyzedParagraphs,
            sentences = allSentences,
            vocabulary = vocabulary,
            grammarPoints = allGrammar.values.toList(),
            hints = hints,
            level = level,
            wordCount = wordCount,
            charCount = charCount,
            readingMinutes = readingMinutes,
        )
    }

    /**
     * Build the reader's word-box document: every analyzed sentence becomes a
     * list of [ReaderToken]s (furigana/pinyin reading attached where the
     * engine provides one). When the tokenizer gives no visible readings but
     * hint annotations exist (for example Chinese pinyin), tokens are rebuilt
     * from the hint ranges. Falls back to one token per sentence without an
     * engine.
     */
    suspend fun buildReaderDocument(
        article: NewsArticle,
        engine: NewsTextEngine? = null,
        grammarMatcher: ((String, Int) -> List<GrammarPoint>)? = null,
        sourceLevel: String? = null,
    ): ReaderDocument {
        val analysis = analyze(article, engine, grammarMatcher, sourceLevel)
        val korean = NewsLanguages.isKorean(article.language)
        val thai = NewsLanguages.isThai(article.language)
        val english = NewsLanguages.isEnglish(article.language)
        val readerParagraphs = ArrayList<ReaderParagraph>(analysis.paragraphs.size)
        val flatSentences = ArrayList<ReaderSentence>()
        for (paragraph in analysis.paragraphs) {
            val readerSentences = ArrayList<ReaderSentence>(paragraph.sentences.size)
            for (sentence in paragraph.sentences) {
                val rawTokens = if (engine != null) {
                    safeCall { engine.tokenizeForBoxes(sentence.text) }.orEmpty()
                } else {
                    emptyList()
                }
                var readerTokens = rawTokens.mapNotNull { token ->
                    val surface = token.surface
                    if (surface.isEmpty()) return@mapNotNull null
                    ReaderToken(
                        surface = surface,
                        lookupForm = token.lookupForm.ifBlank { surface },
                        reading = visibleReading(surface, token.reading),
                        inflections = token.inflections,
                    )
                }
                if (readerTokens.isEmpty()) {
                    // English has no on-device news engine wired, so make
                    // word boxes from Latin words (punctuation/spaces become
                    // plain gap tokens) instead of a single untappable
                    // whole-sentence fallback.
                    val latinTokens = if (english) {
                        ENGLISH_WORD_RUN.findAll(sentence.text).map { match ->
                            ReaderToken(surface = match.value, lookupForm = match.value, reading = "")
                        }.toList()
                    } else {
                        emptyList()
                    }
                    readerTokens = if (latinTokens.isNotEmpty()) {
                        withKoreanGaps(sentence.text, latinTokens)
                    } else {
                        listOf(
                            ReaderToken(surface = sentence.text, lookupForm = sentence.text, reading = "", isFallback = true),
                        )
                    }
                } else {
                    if (readerTokens.none { it.reading.isNotEmpty() }) {
                        val fromHints = tokensFromHints(sentence.text, analysis.hints[sentence.index].orEmpty())
                        if (fromHints.any { it.reading.isNotEmpty() }) readerTokens = fromHints
                    }
                    // The Korean and Thai engines emit only lookup-worthy
                    // words: no spaces and no punctuation. Put the skipped
                    // text back as plain non-tappable tokens so the sentence
                    // reads exactly as written. English is included for any
                    // future/injected word engine that behaves the same way.
                    if (korean || thai || english) readerTokens = withKoreanGaps(sentence.text, readerTokens)
                }
                val readerSentence = ReaderSentence(index = sentence.index, text = sentence.text, tokens = readerTokens)
                readerSentences.add(readerSentence)
                flatSentences.add(readerSentence)
            }
            readerParagraphs.add(
                ReaderParagraph(
                    index = paragraph.index,
                    text = paragraph.text,
                    sentences = readerSentences,
                    grammarPoints = paragraph.grammarPoints,
                ),
            )
        }
        return ReaderDocument(paragraphs = readerParagraphs, sentences = flatSentences, analysis = analysis)
    }

    /**
     * Re-insert the whitespace and punctuation between Korean/Thai engine
     * tokens as plain tokens. The engine's token surfaces are located in
     * [text] in order; anything skipped (spaces, commas, periods) becomes a
     * non-word token so the rendered sentence keeps its spacing. If the tokens
     * do not align with [text] (for example a non-Korean test engine), the
     * tokens are returned unchanged.
     */
    fun withKoreanGaps(text: String, tokens: List<ReaderToken>): List<ReaderToken> {
        if (tokens.isEmpty() || text.isEmpty()) return tokens
        val out = ArrayList<ReaderToken>(tokens.size + 4)
        var cursor = 0
        for (token in tokens) {
            if (token.surface.isEmpty()) {
                out.add(token)
                continue
            }
            val at = text.indexOf(token.surface, cursor)
            if (at < 0) return tokens
            if (at > cursor) out.addAll(gapTokens(text.substring(cursor, at)))
            out.add(token)
            cursor = at + token.surface.length
        }
        if (cursor < text.length) out.addAll(gapTokens(text.substring(cursor)))
        return out
    }

    /** Split a skipped Korean gap into whitespace and punctuation runs. */
    private fun gapTokens(gap: String): List<ReaderToken> {
        if (gap.isEmpty()) return emptyList()
        val out = ArrayList<ReaderToken>(2)
        var start = 0
        while (start < gap.length) {
            val space = gap[start].isWhitespace()
            var end = start + 1
            while (end < gap.length && gap[end].isWhitespace() == space) end++
            val part = gap.substring(start, end)
            out.add(ReaderToken(surface = part, lookupForm = part, reading = ""))
            start = end
        }
        return out
    }

    /** Tokens rebuilt from hint-annotation ranges (unannotated gaps stay plain). */
    fun tokensFromHints(text: String, hints: List<HintTextAnnotation>): List<ReaderToken> {
        if (text.isEmpty()) return emptyList()
        if (hints.isEmpty()) return listOf(ReaderToken(text, text, "", isFallback = true))
        val out = ArrayList<ReaderToken>()
        val sorted = hints.filter { it.baseStart >= 0 && it.baseEnd > it.baseStart && it.baseEnd <= text.length }
            .sortedBy { it.baseStart }
        if (sorted.isEmpty()) return listOf(ReaderToken(text, text, "", isFallback = true))
        var cursor = 0
        for (hint in sorted) {
            if (hint.baseStart < cursor) continue
            if (hint.baseStart > cursor) {
                val gap = text.substring(cursor, hint.baseStart)
                if (gap.isNotEmpty()) out.add(ReaderToken(gap, gap, ""))
            }
            val base = text.substring(hint.baseStart, hint.baseEnd)
            out.add(ReaderToken(base, base, visibleReading(base, hint.hintText)))
            cursor = hint.baseEnd
        }
        if (cursor < text.length) {
            val tail = text.substring(cursor)
            out.add(ReaderToken(tail, tail, ""))
        }
        return if (out.isEmpty()) listOf(ReaderToken(text, text, "", isFallback = true)) else out
    }

    // --------------------------------------------------------------- helpers

    fun paragraphTexts(article: NewsArticle): List<String> {
        val direct = article.paragraphs.map { it.trim() }.filter { it.isNotEmpty() }
        if (direct.isNotEmpty()) return direct
        val fromText = article.bodyText.split('\n').map { it.trim() }.filter { it.isNotEmpty() }
        if (fromText.isNotEmpty()) return fromText
        val summary = article.summary.trim()
        return if (summary.isNotEmpty()) listOf(summary) else emptyList()
    }

    /**
     * Estimated silent reading time for a learner: about 350 chars/min for
     * Japanese/other text, 240 chars/min for Chinese (matches the reader's
     * own Chinese reading-speed estimate).
     */
    fun estimateReadingMinutes(text: String, language: String? = null): Int {
        val chars = text.count { !it.isWhitespace() }
        if (chars == 0) return 0
        val perMinute = when {
            NewsLanguages.isChinese(language) -> 240.0
            // English/Latin news is read at roughly 200 wpm (~5 chars/word
            // plus spaces), much faster per character than CJK text.
            NewsLanguages.isEnglish(language) -> 900.0
            else -> 350.0
        }
        return ceil(chars / perMinute).toInt().coerceAtLeast(1)
    }

    /** Display reading: empty when the text already reads as itself or is kana. */
    fun visibleReading(surface: String, reading: String?): String {
        val r = reading?.trim().orEmpty()
        if (r.isEmpty() || r == surface) return ""
        if (surface.any { isHangul(it) } && surface.all { isHangul(it) || it == ' ' } &&
            r.all { it.isLetter() && it.code < 0x0300 }
        ) {
            return r
        }
        if (surface.any { isKatakana(it) } && surface.any { isKanji(it) }) return ""
        if (surface.all { isKatakana(it) } && r.all { isKatakana(it) }) return ""
        if (surface.all { isHiragana(it) }) return ""
        // Readings only sit above Japanese kanji words. Digits, Latin and
        // mixed number+kanji tokens (2, 26日, 10月) get no ruby: tokenizer
        // readings for numbers are often wrong or partial and look broken
        // over a single digit.
        if (surface.none { isKanji(it) }) return ""
        if (surface.any { !isKanji(it) && !isHiragana(it) && !isKatakana(it) && it != '々' }) return ""
        if (surface.none { isKanji(it) && !isKatakana(it) } && surface.any { isHiragana(it) || isKatakana(it) }) return ""
        // Japanese readings are kana; Chinese pinyin readings are Latin letters.
        if (r.none { isHiragana(it) || isKatakana(it) || (it.isLetter() && it.code < 0x0300) }) return ""
        return r
    }

    private fun estimateWordCount(text: String): Int {
        if (text.isBlank()) return 0
        // Without a tokenizer: CJK characters count roughly as one word each,
        // Latin runs as one word, and unsegmented Thai script (no inter-word
        // spaces) is estimated at about four characters per word.
        var cjk = 0
        var thaiChars = 0
        var latinRuns = 0
        var inLatin = false
        for (c in text) {
            if (isKanji(c) || isHiragana(c) || isKatakana(c)) {
                cjk++
                inLatin = false
            } else if (isThai(c)) {
                thaiChars++
                inLatin = false
            } else if (c.isLetterOrDigit()) {
                if (!inLatin) latinRuns++
                inLatin = true
            } else {
                inLatin = false
            }
        }
        return (cjk / 2 + latinRuns + (thaiChars + 3) / 4)
            .coerceAtLeast(if (cjk > 0 || thaiChars > 0) 1 else 0)
    }

    fun isKanji(c: Char): Boolean = c.code in 0x4E00..0x9FFF || c.code in 0x3400..0x4DBF

    fun isHiragana(c: Char): Boolean = c.code in 0x3040..0x309F

    fun isKatakana(c: Char): Boolean = c.code in 0x30A0..0x30FF || c == 'ー'

    fun isHangul(c: Char): Boolean = c.code in 0xAC00..0xD7A3 || c.code in 0x1100..0x11FF ||
        c.code in 0x3130..0x318F

    fun isThai(c: Char): Boolean = c in THAI_RANGE

    private suspend fun <T> safeCall(block: suspend () -> T): T? = try {
        block()
    } catch (e: CancellationException) {
        throw e
    } catch (e: Exception) {
        null
    }
}
