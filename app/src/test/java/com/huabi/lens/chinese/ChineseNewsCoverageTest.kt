package com.huabi.lens.chinese

import com.huabi.lens.grammar.GrammarPoint
import com.huabi.lens.language.HintTextAnnotation
import com.huabi.lens.language.SourceLangId
import com.huabi.lens.language.TokenSpan
import com.huabi.lens.news.NewsArticle
import com.huabi.lens.news.NewsCharset
import com.huabi.lens.news.NewsFetchException
import com.huabi.lens.news.NewsFetchResponse
import com.huabi.lens.news.NewsFetcher
import com.huabi.lens.news.NewsLanguages
import com.huabi.lens.news.NewsRepository
import com.huabi.lens.news.NewsSearch
import com.huabi.lens.news.NewsSources
import com.huabi.lens.news.NewsTextAnalyzer
import com.huabi.lens.news.NewsTextEngine
import com.huabi.lens.news.OfflineNewsTranslator
import com.huabi.lens.news.SavedWord
import com.huabi.lens.news.localizeNewsTranslation
import com.huabi.lens.news.newsTranslationCode
import com.huabi.lens.ui.news.NewsUiState
import com.huabi.lens.ui.news.todayList
import com.huabi.lens.ui.news.wordList
import com.huabi.lens.language.ChineseScriptVariant
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import java.nio.charset.Charset
import java.time.ZoneId

/**
 * Chinese coverage for the news pipeline: language-tag resolution, custom
 * Chinese feeds, grading, pinyin hints, Simplified/Traditional search,
 * translation routing/target script conversion and legacy Chinese charsets.
 * Pure JVM (no Android runtime).
 */
class ChineseNewsCoverageTest {

    @get:Rule
    val tempFolder = TemporaryFolder()

    private var now = 1_800_000_000_000L

    private class FakeFetcher : NewsFetcher {
        val routes = HashMap<String, NewsFetchResponse>()
        val calls = ArrayList<String>()
        override suspend fun fetch(url: String): NewsFetchResponse {
            calls.add(url)
            return routes[url] ?: throw NewsFetchException("offline")
        }
        fun respond(url: String, body: String, contentType: String = "application/rss+xml; charset=utf-8") {
            routes[url] = NewsFetchResponse(body.toByteArray(Charsets.UTF_8), contentType, url, url)
        }
    }

    private fun zhArticle(
        title: String,
        paragraphs: List<String> = listOf("今天天气很好。"),
        language: String = "zh",
    ) = NewsArticle(
        id = "zh_article",
        title = title,
        sourceId = "custom_zh",
        sourceName = "中文新闻",
        url = "https://example.test/zh/1",
        paragraphs = paragraphs,
        level = "N3",
        language = language,
    )

    private class FakeEngine(
        private val tokens: suspend (String) -> List<TokenSpan> = { emptyList() },
        private val hints: suspend (String) -> List<HintTextAnnotation> = { emptyList() },
    ) : NewsTextEngine {
        override suspend fun tokenizeForBoxes(text: String): List<TokenSpan> = tokens(text)
        override suspend fun annotateForHintText(text: String): List<HintTextAnnotation> = hints(text)
    }

    private fun point(id: String, level: String = "N5"): GrammarPoint = GrammarPoint(
        id = id, pattern = "〜$id", reading = id, romaji = id, level = level,
        meaning = "meaning", formation = "", notes = "", examples = emptyList(), tags = emptyList(),
    )

    // ── language tags and custom Chinese feeds ──────────────────────────

    @Test
    fun `chinese language tags including regions and underscores resolve to variants`() {
        for (tag in listOf("zh", "zh-Hans", "zh-CN", "zh-SG", "ZH_hans", "zh_Hans_CN")) {
            assertEquals("tag $tag", SourceLangId.ZH, NewsLanguages.sourceLangId(tag))
            assertTrue(NewsLanguages.isChinese(tag))
            assertFalse(NewsLanguages.isTraditionalChinese(tag))
        }
        for (tag in listOf("zh-Hant", "zh-TW", "zh-HK", "zh-MO", "ZH_hant", "zh_TW", "zh-Hant-HK", "zh_HK")) {
            assertEquals("tag $tag", SourceLangId.ZH_HANT, NewsLanguages.sourceLangId(tag))
            assertTrue(NewsLanguages.isChinese(tag))
            assertTrue(NewsLanguages.isTraditionalChinese(tag))
        }
        assertEquals(SourceLangId.JA, NewsLanguages.sourceLangId("ja-JP"))
        assertEquals(SourceLangId.EN, NewsLanguages.sourceLangId("en"))
        assertEquals(null, NewsLanguages.sourceLangId("  "))
        assertFalse(NewsLanguages.isChinese("ja"))
        assertEquals("zh-Hant", NewsLanguages.canonical("zh-TW"))
        assertEquals("zh", NewsLanguages.canonical("zh_CN"))
        assertTrue(NewsLanguages.customFeedChoices.containsAll(listOf("zh", "zh-Hant")))
    }

    @Test
    fun `custom chinese feed keeps its language through refresh cache and saved words`() = runBlocking {
        val feedUrl = "https://feeds.example.test/zh.xml"
        val rss = """
            <rss version="2.0"><channel>
              <title>中文新闻</title>
              <link>https://news.example.test/</link>
              <item>
                <title>今天天氣很好</title>
                <link>https://news.example.test/a1</link>
                <guid>zh-1</guid>
                <pubDate>Sat, 26 Dec 2026 09:00:00 +0800</pubDate>
                <description><![CDATA[<p>今天天氣很好。</p><p>我們去公園。</p>]]></description>
              </item>
            </channel></rss>
        """.trimIndent()
        val fetcher = FakeFetcher().apply { respond(feedUrl, rss) }
        val dir = File(tempFolder.root, "zh_cache")
        val repo = NewsRepository(fetcher = fetcher, cacheDir = dir, clock = { now })
        val source = repo.addCustomSource("中文新聞", feedUrl, "zh-TW")
        assertEquals("zh-Hant", source.language)
        assertEquals("HSK 4", source.level)
        // Adding the same URL again returns the existing source unchanged.
        assertEquals(source, repo.addCustomSource("again", feedUrl, "zh"))
        assertEquals(listOf(source), repo.snapshot().customSources)

        val result = repo.refreshFeed(source, force = true)
        assertEquals(null, result.error)
        val article = result.articles.single()
        assertEquals("zh-Hant", article.language)
        assertEquals("今天天氣很好", article.title)
        assertEquals(listOf("今天天氣很好。", "我們去公園。"), article.paragraphs)

        val word = SavedWord(
            id = "w_zh_1",
            word = "天氣",
            reading = "tiān qì",
            meaning = "weather",
            sentence = "今天天氣很好。",
            articleId = article.id,
            articleTitle = article.title,
            articleUrl = article.url,
            language = article.language,
            savedAt = now,
        )
        assertTrue(repo.saveWord(word))

        // Persisted custom source and word fields survive a new instance.
        val repo2 = NewsRepository(fetcher = FakeFetcher(), cacheDir = dir, clock = { now + 1 })
        val restoredSource = repo2.sources().single { !it.builtIn }
        assertEquals(source.id, restoredSource.id)
        assertEquals("zh-Hant", restoredSource.language)
        val restoredWord = repo2.snapshot().words.single()
        assertEquals("天氣", restoredWord.word)
        assertEquals("tiān qì", restoredWord.reading)
        assertEquals("weather", restoredWord.meaning)
        assertEquals("今天天氣很好。", restoredWord.sentence)
        assertEquals("zh-Hant", restoredWord.language)
    }

    // ── grading, grammar and vocabulary ─────────────────────────────────

    @Test
    fun `chinese grading ignores japanese kanji-density and ranks formal longer news higher`() {
        val easyText = "今天天气很好。我们去公园玩。"
        val easy = NewsTextAnalyzer.estimateLevel(easyText, language = "zh")
        assertTrue("easy Chinese should be HSK 1-2 but was ${easy.level}", easy.level == "HSK 1" || easy.level == "HSK 2")
        assertTrue(easy.reasons.contains("chinese=true"))
        assertTrue(easy.reasons.any { it.startsWith("chinese_easy=") })

        // One long formal sentence repeated: Chinese has no kana and nearly
        // 100% Han characters; the Japanese kanji-density/kanji-list signals
        // must not stand in for Chinese difficulty.
        val formalSentence = "政府表示新的经济政策将于下月实施专家认为企业需要加强技术研究并对市场发展进行调查"
        val formal = NewsTextAnalyzer.estimateLevel(
            formalSentence.repeat(4) + "。",
            grammarLevels = listOf("N1", "N2"),
            language = "zh-Hant",
        )
        val ranks = listOf("HSK 1", "HSK 2", "HSK 3", "HSK 4", "HSK 5", "HSK 6")
        assertTrue("Chinese estimate must stay on the HSK scale: ${formal.level}", formal.level in ranks)
        assertTrue(
            "formal long Chinese (${formal.level}) should rank above easy Chinese (${easy.level})",
            ranks.indexOf(formal.level) > ranks.indexOf(easy.level),
        )
        assertTrue(formal.reasons.any { it.startsWith("chinese_formal=") })
        // Japanese grammar levels are not applied to Chinese text.
        assertTrue(formal.reasons.none { it.startsWith("grammar=") })

        // Same text without a language still uses the Japanese heuristic (parity).
        val japanese = NewsTextAnalyzer.estimateLevel(easyText)
        assertFalse(japanese.reasons.contains("chinese=true"))
    }

    @Test
    fun `chinese analysis skips japanese grammar matching and drops chinese function-word vocabulary`() = runBlocking {
        var matcherCalls = 0
        val matcher: (String, Int) -> List<GrammarPoint> = { _, _ ->
            matcherCalls++
            listOf(point("bogus"))
        }
        val engine = FakeEngine(
            tokens = {
                listOf(
                    TokenSpan("今天", "今天", "jīn tiān"),
                    TokenSpan("的", "的", "de"),
                    TokenSpan("天气", "天气", "tiān qì"),
                    TokenSpan("是", "是", "shì"),
                    TokenSpan("很好", "很好", "hěn hǎo"),
                    TokenSpan("。", "。"),
                )
            },
        )
        val zh = NewsTextAnalyzer.analyze(
            zhArticle("今天天气很好。", language = "zh-Hant"),
            engine = engine,
            grammarMatcher = matcher,
        )
        assertEquals("Japanese grammar matcher must not run for Chinese", 0, matcherCalls)
        // Chinese grammar parsing runs instead, and its examples display in
        // the article's Traditional script.
        assertTrue(zh.grammarPoints.isNotEmpty())
        assertTrue(zh.grammarPoints.all { it.language == "zh" && it.langTag == "zh-Hant" })
        val lemmas = zh.vocabulary.map { it.lemma }
        assertTrue(lemmas.contains("今天"))
        assertTrue(lemmas.contains("天气"))
        assertTrue(lemmas.contains("很好"))
        assertFalse("particle 的 must not be a vocab candidate", lemmas.contains("的"))
        assertFalse("copula 是 must not be a vocab candidate", lemmas.contains("是"))

        // The same matcher still runs for Japanese articles.
        val ja = zhArticle("今日は晴れです。", language = "ja").copy(sourceId = NewsSources.NHK_NEWS_ID)
        NewsTextAnalyzer.analyze(ja, engine = null, grammarMatcher = matcher)
        assertTrue(matcherCalls > 0)

        // Regex fallback for Chinese filters stop-word runs too.
        val fallback = NewsTextAnalyzer.extractVocabulary("我们。天气。公园。", chinese = true)
        val words = fallback.map { it.lemma }
        assertTrue(words.contains("公园"))
        assertTrue(words.contains("天气"))
        assertFalse(words.contains("我们"))
        assertTrue(NewsTextAnalyzer.extractVocabulary("我们。天气。").any { it.lemma == "我们" })
    }

    @Test
    fun `chinese reading time uses the 240 characters per minute Chinese speed`() {
        assertEquals(1, NewsTextAnalyzer.estimateReadingMinutes("字".repeat(240), "zh"))
        assertEquals(2, NewsTextAnalyzer.estimateReadingMinutes("字".repeat(241), "zh-Hant"))
        assertEquals(1, NewsTextAnalyzer.estimateReadingMinutes("字".repeat(350), "ja"))
        assertEquals(2, NewsTextAnalyzer.estimateReadingMinutes("字".repeat(351), "ja"))
        assertEquals(1, NewsTextAnalyzer.estimateReadingMinutes("字".repeat(350)))
    }

    // ── pinyin display and reader tokens ────────────────────────────────

    @Test
    fun `chinese pinyin visible readings support simplified traditional and tone marks`() = runBlocking {
        assertEquals("jīn tiān", NewsTextAnalyzer.visibleReading("今天", "jīn tiān"))
        assertEquals("tiān qì", NewsTextAnalyzer.visibleReading("天氣", "tiān qì"))
        assertEquals("lǜ", NewsTextAnalyzer.visibleReading("绿", "lǜ"))
        assertEquals("nǐ hǎo", NewsTextAnalyzer.visibleReading("你好", "nǐ hǎo"))
        assertEquals("", NewsTextAnalyzer.visibleReading("今天", "今天"))
        assertEquals("", NewsTextAnalyzer.visibleReading("今天", ""))
        assertEquals("", NewsTextAnalyzer.visibleReading("，", "，"))
        assertEquals("", NewsTextAnalyzer.visibleReading("abc", "abc"))
        assertEquals("", NewsTextAnalyzer.visibleReading("コーヒー", "こーひー"))

        val sentence = "今天天氣很好。"
        val hints = listOf(
            HintTextAnnotation(0, 1, "jīn"), HintTextAnnotation(1, 2, "tiān"),
            HintTextAnnotation(2, 3, "tiān"), HintTextAnnotation(3, 4, "qì"),
            HintTextAnnotation(4, 5, "hěn"), HintTextAnnotation(5, 6, "hǎo"),
        )
        val tokens = NewsTextAnalyzer.tokensFromHints(sentence, hints)
        assertEquals(sentence, tokens.joinToString("") { it.surface })
        assertEquals(listOf("jīn", "tiān", "tiān", "qì", "hěn", "hǎo", ""), tokens.map { it.reading })

        val engine = FakeEngine(
            tokens = {
                listOf(
                    TokenSpan("今天", "今天"), TokenSpan("天氣", "天氣"),
                    TokenSpan("很好", "很好"), TokenSpan("。", "。"),
                )
            },
            hints = { if (it == sentence) hints else emptyList() },
        )
        val doc = NewsTextAnalyzer.buildReaderDocument(
            zhArticle("今天天氣很好。", listOf(sentence), language = "zh-Hant"),
            engine = engine,
            grammarMatcher = null,
        )
        assertEquals(sentence, doc.sentences.single().tokens.joinToString("") { it.surface })
        assertEquals(listOf("jīn", "tiān", "tiān", "qì", "hěn", "hǎo", ""), doc.sentences.single().tokens.map { it.reading })
    }

    // ── search Simplified/Traditional and pinyin ────────────────────────

    @Test
    fun `chinese search matches simplified traditional and tone-less pinyin`() {
        val trad = zhArticle("今天天氣很好", listOf("我們去公園散步。今天天氣很好。"), language = "zh-Hant")
        assertTrue(NewsSearch.matchesArticle(trad, "天气"))
        assertTrue(NewsSearch.matchesArticle(trad, "天氣"))
        assertTrue(NewsSearch.matchesArticle(trad, "公园"))
        assertTrue(NewsSearch.matchesArticle(trad, "公園"))
        assertTrue(NewsSearch.matchesArticle(trad, "我们"))
        assertFalse(NewsSearch.matchesArticle(trad, "东京"))
        assertTrue(NewsSearch.matchesArticle(trad, ""))

        val simp = zhArticle("今天天气很好", listOf("我们去公园散步。"), language = "zh")
        assertTrue(NewsSearch.matchesArticle(simp, "天氣"))
        assertTrue(NewsSearch.matchesArticle(simp, "公園"))

        val word = SavedWord(
            id = "w1",
            word = "银行",
            reading = "yín háng",
            meaning = "bank",
            sentence = "今天天氣很好。",
            articleTitle = "中文新聞",
        )
        assertTrue(NewsSearch.matchesWord(word, "银行"))
        assertTrue(NewsSearch.matchesWord(word, "銀行"))
        assertTrue(NewsSearch.matchesWord(word, "yinhang"))
        assertTrue(NewsSearch.matchesWord(word, "yin hang"))
        assertTrue(NewsSearch.matchesWord(word, "YINHANG"))
        assertTrue(NewsSearch.matchesWord(word, "天气"))
        assertTrue(NewsSearch.matchesWord(word, "bank"))
        assertFalse(NewsSearch.matchesWord(word, "东京"))

        // Integration with the home state's article and word filters.
        val articleState = NewsUiState(
            searchQuery = "天气",
            sources = listOf(NewsSources.NHK_NEWS),
            articlesBySource = mapOf(NewsSources.NHK_NEWS.id to listOf(trad.copy(sourceId = NewsSources.NHK_NEWS.id))),
        )
        assertEquals(1, articleState.todayList(ZoneId.of("UTC")).size)
        val wordState = NewsUiState(searchQuery = "yinhang", savedWords = listOf(word))
        assertEquals(1, wordState.wordList().size)
        assertEquals(0, wordState.copy(searchQuery = "東京").wordList().size)
    }

    @Test
    fun `chinese search folds full-width latin and mixed width`() {
        assertEquals("weather", NewsSearch.fold("ＷＥＡＴＨＥＲ"))
        assertTrue(NewsSearch.matchesFields("weather", "今天天氣 ＷＥＡＴＨＥＲ"))
        assertTrue(NewsSearch.foldPinyin("yín háng").contains(NewsSearch.foldPinyin("yinhang")))
        assertEquals("lu", NewsSearch.foldPinyin("lǜ"))
        assertEquals("nu", NewsSearch.foldPinyin("nǚ"))
    }

    // ── translation routing and target script ───────────────────────────

    @Test
    fun `chinese news translation routes through zh backend code and converts target variants`() = runBlocking {
        val calls = ArrayList<Triple<String, String, String>>()
        val fake = { text: String, source: String, target: String ->
            calls.add(Triple(text, source, target))
            if (target == "zh") "汉语" else "translated:$source->$target:$text"
        }
        val simplified = OfflineNewsTranslator(
            chineseVariant = { ChineseScriptVariant.SIMPLIFIED },
            backend = fake,
        )
        val traditional = OfflineNewsTranslator(
            chineseVariant = { ChineseScriptVariant.TRADITIONAL },
            backend = fake,
        )

        // Both Chinese variants use the shared backend code "zh", never "zh-Hant".
        assertEquals("zh", newsTranslationCode(SourceLangId.ZH))
        assertEquals("zh", newsTranslationCode(SourceLangId.ZH_HANT))

        assertEquals("translated:zh->en:今天天气很好", simplified.translate("今天天气很好", SourceLangId.ZH, "en"))
        assertEquals("translated:zh->en:今天天氣很好", simplified.translate("今天天氣很好", SourceLangId.ZH_HANT, "en"))
        assertEquals(Triple("今天天氣很好", "zh", "en"), calls.last())
        assertEquals("translated:ja->en:テスト", simplified.translate("テスト", SourceLangId.JA, "en"))
        assertEquals(Triple("テスト", "ja", "en"), calls.last())

        // Chinese -> Chinese is the same-language bypass with script conversion.
        val beforeBypass = calls.size
        assertEquals("汉语", simplified.translate("汉语", SourceLangId.ZH, "zh"))
        assertEquals("漢語", traditional.translate("汉语", SourceLangId.ZH, "zh"))
        assertEquals("汉语", simplified.translate("漢語", SourceLangId.ZH_HANT, "zh"))
        assertEquals("漢語", traditional.translate("漢語", SourceLangId.ZH_HANT, "zh"))
        assertEquals("Chinese passthrough must not call a backend", beforeBypass, calls.size)

        // Japanese/other output targeted at Chinese obeys targetChineseVariant.
        assertEquals("汉语", simplified.translate("テスト", SourceLangId.JA, "zh"))
        assertEquals("漢語", traditional.translate("テスト", SourceLangId.JA, "zh"))
        assertEquals(Triple("テスト", "ja", "zh"), calls.last())
        // Direct helper mirrors the same conversion.
        assertEquals("漢語", localizeNewsTranslation("汉语", "zh", ChineseScriptVariant.TRADITIONAL))
        assertEquals("汉语", localizeNewsTranslation("漢語", "zh", ChineseScriptVariant.SIMPLIFIED, inputIsTraditional = true))
        assertEquals("hello", localizeNewsTranslation("hello", "en", ChineseScriptVariant.TRADITIONAL))
    }

    // ── Chinese legacy charsets ─────────────────────────────────────────

    @Test
    fun `chinese legacy encodings decode through gb18030 and big5 aliases`() {
        val simplified = "今天天气很好。我们去公园。"
        val gbkBytes = simplified.toByteArray(Charset.forName("GBK"))
        assertEquals(simplified, NewsCharset.decode(gbkBytes, "text/html; charset=gb2312"))
        assertEquals(simplified, NewsCharset.decode(gbkBytes, "text/html; charset=GBK"))
        assertEquals(simplified, NewsCharset.decode(gbkBytes, "application/rss+xml; charset=gb18030"))
        assertEquals("GB18030", NewsCharset.charsetForName("gb2312")?.name())
        assertEquals("GB18030", NewsCharset.charsetForName("x-gbk")?.name())

        // Meta-only declaration (no header charset).
        val htmlBytes = "<html><head><meta charset=\"gb2312\"></head><body>$simplified</body></html>"
            .toByteArray(Charset.forName("GBK"))
        assertTrue(NewsCharset.decode(htmlBytes, "text/html").contains(simplified))

        val traditional = "今天天氣很好。我們去公園。"
        val big5Bytes = traditional.toByteArray(Charset.forName("Big5"))
        assertEquals(traditional, NewsCharset.decode(big5Bytes, "text/html; charset=big5"))
        assertNotNull(NewsCharset.charsetForName("Big5-HKSCS"))
    }
}
