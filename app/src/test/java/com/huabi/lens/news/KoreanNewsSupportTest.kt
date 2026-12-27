package com.huabi.lens.news

import com.huabi.lens.language.HintTextAnnotation
import com.huabi.lens.language.SourceLangId
import com.huabi.lens.language.TokenSpan
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File

/**
 * Pure-JVM coverage for Korean news support: built-in feed selection by
 * source language, custom-feed language choices, Korean feed parsing,
 * Korean article analysis without/with an engine, CEFR level estimates and
 * translation routing. No Android runtime or network.
 */
class KoreanNewsSupportTest {

    @get:Rule
    val tempFolder = TemporaryFolder()

    private val now: Long = 1_800_000_000_000L

    private class FakeFetcher : NewsFetcher {
        val routes = HashMap<String, () -> NewsFetchResponse>()
        val calls = ArrayList<String>()

        override suspend fun fetch(url: String): NewsFetchResponse {
            calls.add(url)
            val route = routes[url] ?: throw NewsFetchException("offline")
            return route()
        }

        fun respond(url: String, body: String, contentType: String = "application/rss+xml; charset=utf-8") {
            routes[url] = { NewsFetchResponse(body.toByteArray(Charsets.UTF_8), contentType, url, url) }
        }
    }

    private val cefrBands = listOf("A1", "A2", "B1", "B2", "C1", "C2")

    // ------------------------------------------------------------------ sources

    @Test
    fun koreanBuiltInSourcesHaveExpectedFields() {
        val nocut = NewsSources.KO_NOCUT
        assertEquals("ko_nocut", nocut.id)
        assertEquals("노컷뉴스", nocut.name)
        assertEquals("https://rss.nocutnews.co.kr/nocutnews.xml", nocut.url)
        assertEquals("https://www.nocutnews.co.kr", nocut.homepageUrl)
        assertEquals("노컷뉴스", nocut.attribution)
        assertEquals("ko", nocut.language)
        assertEquals("B1", nocut.level)
        assertEquals("B1-B2 intermediate", nocut.levelNote)
        assertEquals(NewsSourceKind.RSS, nocut.kind)
        assertTrue(nocut.builtIn)

        val bbc = NewsSources.KO_BBC
        assertEquals("ko_bbc", bbc.id)
        assertEquals("BBC News 코리아", bbc.name)
        assertEquals("https://feeds.bbci.co.uk/korean/rss.xml", bbc.url)
        assertEquals("https://www.bbc.com/korean", bbc.homepageUrl)
        assertEquals("BBC News 코리아", bbc.attribution)
        assertEquals("ko", bbc.language)
        assertEquals("B1", bbc.level)
        assertEquals("B1-B2 intermediate", bbc.levelNote)
        assertEquals(NewsSourceKind.RSS, bbc.kind)
        assertTrue(bbc.builtIn)

        assertEquals(listOf("ko_nocut", "ko_bbc"), NewsSources.koreanDefaults.map { it.id })
        // The existing Japanese defaults stay untouched for every other caller.
        assertEquals(listOf("nhk_easy", "nhk_news"), NewsSources.defaults.map { it.id })
        assertEquals(NewsSources.NHK_EASY, NewsSources.defaults[0])
        assertEquals(NewsSources.NHK_NEWS, NewsSources.defaults[1])
    }

    @Test
    fun defaultsForPicksKoreanFeedsOnlyForKoreanSourceLanguages() {
        assertEquals(NewsSources.koreanDefaults, NewsSources.defaultsFor(SourceLangId.KO))
        assertEquals(NewsSources.koreanDefaults, NewsSources.defaultsFor("ko"))
        assertEquals(NewsSources.koreanDefaults, NewsSources.defaultsFor("ko-KR"))
        assertEquals(NewsSources.koreanDefaults, NewsSources.defaultsFor("ko_KR"))

        assertEquals(NewsSources.defaults, NewsSources.defaultsFor(SourceLangId.JA))
        assertEquals(NewsSources.defaults, NewsSources.defaultsFor(SourceLangId.EN))
        assertEquals(NewsSources.defaults, NewsSources.defaultsFor("ja"))
        assertEquals(NewsSources.defaults, NewsSources.defaultsFor(null as SourceLangId?))

        assertTrue(NewsLanguages.isKorean("ko"))
        assertTrue(NewsLanguages.isKorean("ko-KR"))
        assertFalse(NewsLanguages.isKorean("ja"))
        assertFalse(NewsLanguages.isKorean(null))
        assertEquals(SourceLangId.KO, NewsLanguages.sourceLangId("ko-KR"))
    }

    @Test
    fun customFeedChoicesIncludeKoreanAndKoreanCustomFeedsUseCefrLevel() {
        val choices = NewsLanguages.customFeedChoices
        assertTrue(choices.contains("ko"))
        assertTrue(choices.containsAll(listOf("ja", "zh", "zh-Hant", "en", "ko")))
        assertEquals(choices.size, choices.distinct().size)
        assertEquals("ko", NewsLanguages.canonical("ko-KR"))

        val korean = NewsSources.customSource("c_ko", "나의 뉴스", "https://example.test/ko.xml", language = "ko")
        assertEquals("ko", korean.language)
        assertEquals("B1", korean.level)
        assertFalse(korean.builtIn)
        // Chinese feeds use HSK, including a legacy N default.
        assertEquals("HSK 4", NewsSources.customSource("c_zh", "News", "https://example.test/zh.xml", language = "zh").level)
        assertEquals("HSK 4", NewsSources.customSource("c_zh2", "News", "https://example.test/zh2.xml", language = "zh-Hant", level = "N3").level)
        // Other languages keep the existing JLPT default for custom feeds.
        assertEquals("N3", NewsSources.customSource("c_ja", "News", "https://example.test/ja.xml").level)
        assertEquals("N2", NewsSources.customSource("c_ja2", "News", "https://example.test/ja2.xml", level = "N2").level)
    }

    // --------------------------------------------------------------- repository

    @Test
    fun repositoryServesBuiltInsForItsLanguageAndAppendsCustomFeeds() = runBlocking {
        val fetcher = FakeFetcher()
        val koRepo = NewsRepository(
            fetcher = fetcher,
            cacheDir = File(tempFolder.root, "ko_cache"),
            builtInSources = NewsSources.defaultsFor(SourceLangId.KO),
            clock = { now },
        )
        assertEquals(listOf("ko_nocut", "ko_bbc"), koRepo.sources().map { it.id })

        val custom = koRepo.addCustomSource("나의 피드", "https://example.test/ko-feed.xml", "ko")
        assertEquals("ko", custom.language)
        assertEquals("B1", custom.level)
        assertEquals("Custom feed", custom.levelNote)
        assertEquals(listOf("ko_nocut", "ko_bbc", custom.id), koRepo.sources().map { it.id })

        val zhRepo = NewsRepository(
            fetcher = fetcher,
            cacheDir = File(tempFolder.root, "zh_cache"),
            builtInSources = NewsSources.defaultsFor(SourceLangId.ZH),
            clock = { now },
        )
        val zhCustom = zhRepo.addCustomSource("中文订阅", "https://example.test/zh-feed.xml", "zh-Hans")
        assertEquals("zh", zhCustom.language)
        assertEquals("HSK 4", zhCustom.level)

        // Default repository construction keeps the Japanese pair.
        val jaRepo = NewsRepository(
            fetcher = fetcher,
            cacheDir = File(tempFolder.root, "ja_cache"),
            clock = { now },
        )
        assertEquals(listOf("nhk_easy", "nhk_news"), jaRepo.sources().map { it.id })
    }

    @Test
    fun koreanBuiltInFeedParsesArticleLanguageLevelAndBody() = runBlocking {
        val fetcher = FakeFetcher()
        val rss = """
            <rss version="2.0"><channel>
              <title>노컷뉴스</title>
              <link>https://www.nocutnews.co.kr</link>
              <language>ko-kr</language>
              <item>
                <title>서울에 첫눈이 내렸습니다</title>
                <link>https://www.nocutnews.co.kr/news/1234567</link>
                <guid>ko-1</guid>
                <pubDate>Sun, 27 Dec 2026 09:00:00 +0900</pubDate>
                <description><![CDATA[<p>서울에 첫눈이 내렸습니다.</p><p>시민들은 거리에서 눈을 맞았습니다.</p>]]></description>
              </item>
            </channel></rss>
        """.trimIndent()
        fetcher.respond(NewsSources.KO_NOCUT_RSS_URL, rss)
        val repo = NewsRepository(
            fetcher = fetcher,
            cacheDir = File(tempFolder.root, "ko_rss"),
            builtInSources = NewsSources.koreanDefaults,
            clock = { now },
        )
        val result = repo.refreshFeed(NewsSources.KO_NOCUT, force = true)
        assertNull(result.error)
        val article = result.articles.single()
        assertEquals("ko", article.language)
        assertEquals(NewsSources.KO_NOCUT_ID, article.sourceId)
        assertEquals("노컷뉴스", article.sourceName)
        assertEquals("B1", article.level)
        assertFalse(article.levelIsEstimate)
        assertEquals(
            listOf("서울에 첫눈이 내렸습니다.", "시민들은 거리에서 눈을 맞았습니다."),
            article.paragraphs,
        )

        // RSS items already carry their body: opening needs no page fetch.
        val loaded = repo.loadArticle(article, forceRefresh = false)
        assertEquals(article.paragraphs, loaded.article.paragraphs)
        assertEquals(listOf(NewsSources.KO_NOCUT_RSS_URL), fetcher.calls)
    }

    // ----------------------------------------------------------------- analysis

    @Test
    fun koreanArticleWithoutEngineSplitsSentencesExtractsWordsAndUsesCefrLevel() = runBlocking {
        val paragraphs = listOf(
            "정부는 오늘 새로운 경제 정책을 발표했습니다. 시민들은 다양한 반응을 보였습니다.",
            "내일부터 새로운 제도가 시행됩니다.",
        )
        val article = NewsArticle(
            id = "f_ko_1",
            title = "새 정책 발표",
            sourceId = NewsSources.KO_NOCUT_ID,
            sourceName = NewsSources.KO_NOCUT.name,
            url = "https://www.nocutnews.co.kr/news/1234567",
            paragraphs = paragraphs,
            level = NewsSources.KO_NOCUT.level,
            language = "ko",
        )
        var grammarCalls = 0
        val analysis = NewsTextAnalyzer.analyze(
            article = article,
            engine = null,
            grammarMatcher = { _, _ ->
                grammarCalls++
                emptyList()
            },
            sourceLevel = NewsSources.KO_NOCUT.level,
        )

        // Korean never runs the Japanese JLPT grammar matcher.
        assertEquals(0, grammarCalls)
        assertTrue(analysis.grammarPoints.isEmpty())

        assertEquals(3, analysis.sentences.size)
        assertEquals(
            listOf(
                "정부는 오늘 새로운 경제 정책을 발표했습니다.",
                "시민들은 다양한 반응을 보였습니다.",
                "내일부터 새로운 제도가 시행됩니다.",
            ),
            analysis.sentences.map { it.text },
        )

        // Whitespace fallback finds Hangul words, repeats counted, no kanji.
        val byLemma = analysis.vocabulary.associateBy { it.lemma }
        assertEquals(2, byLemma["새로운"]?.count)
        assertTrue(byLemma.containsKey("경제"))
        assertTrue(analysis.vocabulary.none { it.hasKanji })
        assertTrue(analysis.vocabulary.all { candidate -> candidate.lemma.any { NewsTextAnalyzer.isHangul(it) } })
        assertTrue(analysis.wordCount > 0)

        // No JLPT labels on Korean: the estimate and the source level are CEFR.
        assertTrue(analysis.level.level in cefrBands)
        assertEquals("B1", analysis.level.level)
        assertEquals("B1", analysis.level.label)
        assertTrue(analysis.level.isEstimate)
        assertTrue(analysis.level.reasons.contains("korean=true"))
        assertFalse(analysis.level.level.startsWith("N"))
    }

    @Test
    fun koreanEstimateLevelUsesCefrBandsAndIgnoresLegacyJlptSourceLevels() {
        val easyText = "오늘은 날씨가 좋아요. 친구와 학교에 가요."
        val easy = NewsTextAnalyzer.estimateLevel(easyText, language = "ko", sourceLevel = "B1")
        assertEquals("A1", easy.level)
        assertTrue(easy.isEstimate)
        assertTrue(easy.reasons.contains("korean=true"))
        assertTrue(easy.reasons.any { it.startsWith("score=") })

        // A long, formal news piece ranks above an easy everyday one.
        val formalSentence = "정부는 오늘 국회에서 새로운 경제 정책과 기업 지원 대책을 발표했다. "
        val hardText = formalSentence.repeat(12)
        val hard = NewsTextAnalyzer.estimateLevel(hardText, language = "ko-KR", sourceLevel = "N3")
        assertTrue("expected CEFR band, got ${hard.level}", hard.level in cefrBands)
        assertTrue(
            "long formal article should reach B2 or higher, got ${hard.level}",
            cefrBands.indexOf(hard.level) >= cefrBands.indexOf("B2"),
        )
        assertFalse(hard.level.startsWith("N"))

        // Clamping uses the CEFR source level, not the JLPT table.
        val clamped = NewsTextAnalyzer.estimateLevel(
            hardText,
            language = "ko",
            sourceLevel = "B1",
            clampToSource = true,
        )
        assertEquals("B1", clamped.level)
        assertTrue(clamped.reasons.contains("source_ceiling=B1"))
        assertTrue(clamped.reasons.any { it.startsWith("heuristic_level=") })

        val fromSource = NewsTextAnalyzer.estimateLevel("   ", language = "ko", sourceLevel = "B1")
        assertFalse(fromSource.isEstimate)
        assertEquals("B1", fromSource.level)
        assertEquals(listOf("source_level"), fromSource.reasons)

        // A legacy Korean custom feed saved with level "N3" must not leak JLPT.
        val emptyLegacy = NewsTextAnalyzer.estimateLevel("", language = "ko", sourceLevel = "N3")
        assertEquals("B1", emptyLegacy.level)
        assertEquals(listOf("empty"), emptyLegacy.reasons)
    }

    @Test
    fun koreanArticleWithFakeEngineKeepsSpacingAndUsesLemmaVocabulary() = runBlocking {
        val sentence = "정부는 새로운 정책을 발표했습니다."
        // Engine tokens omit spaces and the closing period, like the real
        // Korean engine's lookup-worthy eojeol tokens.
        val tokens = listOf(
            TokenSpan("정부는", "정부", "jeongbuneun"),
            TokenSpan("새로운", "새롭다", "saeloun"),
            TokenSpan("정책을", "정책", "jeongchaegeul"),
            TokenSpan("발표했습니다", "발표하다", "balpyohaessseumnida"),
        )
        var tokenizeCalls = 0
        val engine = object : NewsTextEngine {
            override suspend fun tokenizeForBoxes(text: String): List<TokenSpan> {
                tokenizeCalls++
                return if (text.contains("정부는")) tokens else emptyList()
            }

            override suspend fun annotateForHintText(text: String): List<HintTextAnnotation> = emptyList()
        }
        val article = NewsArticle(
            id = "f_ko_2",
            title = "정책 발표",
            sourceId = NewsSources.KO_BBC_ID,
            sourceName = NewsSources.KO_BBC.name,
            url = "https://www.bbc.com/korean/articles/abc",
            paragraphs = listOf(sentence),
            level = NewsSources.KO_BBC.level,
            language = "ko",
        )
        val doc = NewsTextAnalyzer.buildReaderDocument(
            article = article,
            engine = engine,
            grammarMatcher = null,
            sourceLevel = NewsSources.KO_BBC.level,
        )
        assertTrue(tokenizeCalls > 0)
        assertEquals(1, doc.totalSentences)

        val readerTokens = doc.sentences.single().tokens
        // The rendered sentence is exactly the source text: spaces and
        // punctuation are re-inserted around the engine's word tokens.
        assertEquals(sentence, readerTokens.joinToString("") { it.surface })
        val words = readerTokens.filter { it.isWord }
        assertEquals(listOf("정부는", "새로운", "정책을", "발표했습니다"), words.map { it.surface })
        assertEquals(listOf("정부", "새롭다", "정책", "발표하다"), words.map { it.lookupForm })
        assertEquals("jeongbuneun", words[0].reading)
        assertEquals("saeloun", words[1].reading)
        assertTrue(readerTokens.any { it.surface == " " && !it.isWord && !it.isFallback })
        assertTrue(readerTokens.any { it.surface == "." && !it.isWord && !it.isFallback })

        // Vocabulary comes from the engine tokens (lemma based, particles dropped).
        val analysis = doc.analysis
        val vocab = analysis.vocabulary.associateBy { it.lemma }
        assertEquals(setOf("정부", "새롭다", "정책", "발표하다"), vocab.keys)
        assertEquals("정부는", vocab["정부"]!!.surface)
        assertTrue(vocab.values.none { it.hasKanji })
        assertTrue(analysis.grammarPoints.isEmpty())
        assertTrue(analysis.level.level in cefrBands)
        assertTrue(analysis.level.reasons.contains("korean=true"))
    }

    // -------------------------------------------------------------- translation

    @Test
    fun koreanNewsTranslationRoutesThroughKoBackendCode() = runBlocking {
        assertEquals("ko", newsTranslationCode(SourceLangId.KO))

        val calls = ArrayList<Triple<String, String, String>>()
        val translator = OfflineNewsTranslator(
            backend = { text, source, target ->
                calls.add(Triple(text, source, target))
                "translated:$source->$target"
            },
        )
        assertEquals("translated:ko->en", translator.translate("정부가 발표했습니다.", SourceLangId.KO, "en"))
        assertEquals(Triple("정부가 발표했습니다.", "ko", "en"), calls.last())
        // Korean -> Japanese asks the offline waterfall for ko->ja, never N-level/JA codes.
        assertEquals("translated:ko->ja", translator.translate("정부가 발표했습니다.", SourceLangId.KO, "ja"))
        assertEquals(Triple("정부가 발표했습니다.", "ko", "ja"), calls.last())

        // Same-language bypass never calls a backend.
        val before = calls.size
        assertEquals("정부가 발표했습니다.", translator.translate("정부가 발표했습니다.", SourceLangId.KO, "ko"))
        assertEquals(before, calls.size)
    }

    @Test
    fun chineseDefaultsUseChineseFeedsAndNeverMixWithJapanese() {
        val simplified = NewsSources.defaultsFor(SourceLangId.ZH)
        val traditional = NewsSources.defaultsFor(SourceLangId.ZH_HANT)
        assertEquals(listOf(NewsSources.ZH_NYT), simplified)
        assertEquals(listOf(NewsSources.ZH_BBC), traditional)
        assertEquals(simplified, NewsSources.defaultsFor("zh"))
        assertEquals(simplified, NewsSources.defaultsFor("zh-CN"))
        assertEquals(traditional, NewsSources.defaultsFor("zh-Hant"))
        assertEquals(traditional, NewsSources.defaultsFor("zh-TW"))
        assertEquals(traditional, NewsSources.defaultsFor("zh_HK"))
        for (source in simplified + traditional) {
            assertTrue(NewsLanguages.isChinese(source.language))
            assertTrue("Chinese feeds use HSK levels: ${source.level}", source.level.startsWith("HSK "))
            assertTrue(source.language != "ja")
            assertTrue(source.id !in setOf(NewsSources.NHK_EASY_ID, NewsSources.NHK_NEWS_ID, NewsSources.KO_NOCUT_ID, NewsSources.KO_BBC_ID))
        }
        assertTrue(simplified.all { it.language == "zh" })
        assertTrue(traditional.all { it.language == "zh-Hant" })
        // Japanese and Korean defaults stay clean too.
        assertTrue(NewsSources.defaultsFor(SourceLangId.JA).all { it.language == "ja" })
        assertTrue(NewsSources.defaultsFor(SourceLangId.KO).all { it.language == "ko" })
        assertTrue((simplified + traditional).none { it.language == "ja" })
    }
}
