package com.huabi.lens.thai

import com.huabi.lens.language.HintTextAnnotation
import com.huabi.lens.language.SourceLangId
import com.huabi.lens.language.TokenSpan
import com.huabi.lens.news.NewsArticle
import com.huabi.lens.news.NewsCodec
import com.huabi.lens.news.NewsFetchException
import com.huabi.lens.news.NewsFetchResponse
import com.huabi.lens.news.NewsFetcher
import com.huabi.lens.news.NewsJson
import com.huabi.lens.news.NewsLanguages
import com.huabi.lens.news.NewsRepository
import com.huabi.lens.news.NewsSources
import com.huabi.lens.news.NewsTextAnalyzer
import com.huabi.lens.news.NewsTextEngine
import com.huabi.lens.news.OfflineNewsTranslator
import com.huabi.lens.news.newsTranslationCode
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
 * Pure-JVM coverage for Thai news support: built-in Thai feed selection,
 * custom Thai feeds, Thai sentence splitting, tokenizer gap reinsertion,
 * CEFR level estimation (never JLPT bands), vocabulary and translation
 * routing. No Android runtime or network.
 */
class ThaiNewsSupportTest {

    @get:Rule
    val tempFolder = TemporaryFolder()

    private val now: Long = 1_800_000_000_000L

    private val cefrBands = listOf("A1", "A2", "B1", "B2", "C1", "C2")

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

    // ------------------------------------------------------------------ sources

    @Test
    fun thaiBuiltInSourceAndDefaultsAreThaiOnly() {
        val bbc = NewsSources.TH_BBC
        assertEquals(NewsSources.TH_BBC_ID, bbc.id)
        assertEquals("th_bbc", bbc.id)
        assertEquals("BBC News ไทย", bbc.name)
        assertEquals(NewsSources.TH_BBC_RSS_URL, bbc.url)
        assertEquals("https://feeds.bbci.co.uk/thai/rss.xml", bbc.url)
        assertEquals(NewsSources.TH_BBC_HOME_URL, bbc.homepageUrl)
        assertEquals("BBC News ไทย", bbc.attribution)
        assertEquals("th", bbc.language)
        assertEquals("B1", bbc.level)
        assertEquals("B1-B2 intermediate", bbc.levelNote)
        assertEquals(com.huabi.lens.news.NewsSourceKind.RSS, bbc.kind)
        assertTrue(bbc.builtIn)
        assertTrue(NewsSources.thaiDefaults.contains(bbc))

        assertEquals(NewsSources.thaiDefaults, NewsSources.defaultsFor(SourceLangId.TH))
        assertEquals(NewsSources.thaiDefaults, NewsSources.defaultsFor("th"))
        assertEquals(NewsSources.thaiDefaults, NewsSources.defaultsFor("th-TH"))
        assertEquals(NewsSources.thaiDefaults, NewsSources.defaultsFor("th_TH"))
        assertTrue(NewsSources.defaultsFor(SourceLangId.TH).all { it.language == "th" })
        assertTrue(NewsSources.defaultsFor(SourceLangId.TH).none { it.id in setOf(NewsSources.NHK_EASY_ID, NewsSources.NHK_NEWS_ID) })

        // Existing language routing stays untouched.
        assertEquals(listOf(NewsSources.NHK_EASY, NewsSources.NHK_NEWS), NewsSources.defaultsFor(SourceLangId.JA))
        assertEquals(NewsSources.koreanDefaults, NewsSources.defaultsFor(SourceLangId.KO))
        assertEquals(NewsSources.chineseSimplifiedDefaults, NewsSources.defaultsFor(SourceLangId.ZH))
        assertEquals(NewsSources.chineseTraditionalDefaults, NewsSources.defaultsFor(SourceLangId.ZH_HANT))
        assertEquals(NewsSources.defaults, NewsSources.defaultsFor(SourceLangId.EN))
    }

    @Test
    fun thaiCustomFeedsUseCefrLevelNotJlpt() {
        assertEquals("B1", NewsTextAnalyzer.defaultLevelFor("th"))
        assertEquals("B1", NewsTextAnalyzer.defaultLevelFor("th-TH"))
        assertEquals("N3", NewsTextAnalyzer.defaultLevelFor("ja"))
        assertEquals("B1", NewsTextAnalyzer.defaultLevelFor("ko"))

        val thai = NewsSources.customSource("c_th", "ข่าวไทย", "https://example.test/th.xml", language = "th")
        assertEquals("th", thai.language)
        assertEquals("B1", thai.level)
        assertEquals("Custom feed", thai.levelNote)
        assertFalse(thai.builtIn)
        // The legacy default "N3" must not leak a JLPT label onto a Thai card.
        assertEquals(
            "B1",
            NewsSources.customSource("c_th2", "ข่าวไทย", "https://example.test/th2.xml", language = "th", level = "N3").level,
        )
        // Any legacy JLPT band on a Thai/Korean feed (not just the old default
        // "N3") becomes the CEFR default instead of leaking an N-label.
        assertEquals(
            "B1",
            NewsSources.customSource("c_th3", "ข่าวไทย", "https://example.test/th3.xml", language = "th", level = "N2").level,
        )
        assertEquals(
            "B1",
            NewsSources.customSource("c_ko2", "News", "https://example.test/ko2.xml", language = "ko", level = "N4").level,
        )
        assertTrue(NewsLanguages.isCefrLevel("B1"))
        assertTrue(NewsLanguages.isCefrLevel(" c1 "))
        assertFalse(NewsLanguages.isCefrLevel("N3"))
        assertFalse(NewsLanguages.isCefrLevel("HSK 4"))
        assertFalse(NewsLanguages.isCefrLevel(null))

        // Existing Chinese/Korean/Japanese custom-feed level rules are unchanged.
        assertEquals("HSK 4", NewsSources.customSource("c_zh", "News", "https://example.test/zh.xml", language = "zh").level)
        assertEquals("B1", NewsSources.customSource("c_ko", "News", "https://example.test/ko.xml", language = "ko").level)
        assertEquals("N3", NewsSources.customSource("c_ja", "News", "https://example.test/ja.xml").level)
    }

    @Test
    fun thaiSourceLevelNoteDropsEnglishDescriptorForDisplay() {
        // Thai UI shows "feed TH, level B1-B2" without mixing the English word
        // "intermediate" into a localized Thai label.
        assertEquals("B1-B2", NewsSources.displayLevelNote(NewsSources.TH_BBC))
        val customThai = NewsSources.customSource("c_disp", "ข่าวไทย", "https://example.test/disp.xml", language = "th")
        assertEquals("B1", NewsSources.displayLevelNote(customThai))
        // Japanese/Chinese notes keep their existing wording.
        assertEquals("N5-N4 easy", NewsSources.displayLevelNote(NewsSources.NHK_EASY))
        assertEquals("N3+ normal", NewsSources.displayLevelNote(NewsSources.NHK_NEWS))
        assertEquals("HSK 4-6", NewsSources.displayLevelNote(NewsSources.ZH_NYT))
        assertEquals("B1-B2", NewsSources.displayLevelNote(NewsSources.KO_BBC))
    }

    // --------------------------------------------------------------- repository

    @Test
    fun legacyJlptLabelsOnThaiCacheBookmarksAndSourcesNormalizeToCefr() = runBlocking {
        val dir = File(tempFolder.root, "th_legacy_cache")
        File(dir, "lists").mkdirs()
        val legacyArticle = NewsArticle(
            id = "f_th_legacy",
            title = "ข่าวเก่า",
            sourceId = NewsSources.TH_BBC_ID,
            sourceName = NewsSources.TH_BBC.name,
            url = "https://www.bbc.com/thai/articles/th-legacy",
            paragraphs = listOf("วันนี้ฝนตกหนัก"),
            level = "N3",
            levelIsEstimate = false,
            language = "th",
        )
        // Feed list cache written by an older build with the JLPT default.
        File(dir, "lists/th_bbc.json").writeText(
            NewsJson.stringify(
                linkedMapOf(
                    "version" to 1,
                    "sourceId" to NewsSources.TH_BBC_ID,
                    "fetchedAt" to now,
                    "articles" to listOf(NewsCodec.articleToMap(legacyArticle)),
                ),
            ),
            Charsets.UTF_8,
        )
        // A legacy custom Thai source (stored on disk with "N3") and a saved
        // Thai article with "N3". Bypass customSource's own normalization to
        // reproduce the old on-disk state exactly.
        val legacyCustom = NewsSources.customSource(
            "c_th_old",
            "ข่าวเก่า",
            "https://example.test/old.xml",
            language = "th",
        ).copy(level = "N3")
        File(dir, "state.json").writeText(
            NewsJson.stringify(
                linkedMapOf(
                    "version" to 1,
                    "bookmarks" to listOf(NewsCodec.articleToMap(legacyArticle.copy(saved = true, savedAt = now))),
                    "history" to emptyList<Any>(),
                    "words" to emptyList<Any>(),
                    "progress" to emptyMap<String, Any>(),
                    "customSources" to listOf(NewsCodec.sourceToMap(legacyCustom)),
                    "noticeAcknowledged" to true,
                ),
            ),
            Charsets.UTF_8,
        )
        val repo = NewsRepository(
            fetcher = FakeFetcher(),
            cacheDir = dir,
            builtInSources = NewsSources.defaultsFor(SourceLangId.TH),
            clock = { now },
        )
        val cached = repo.loadCachedFeed(NewsSources.TH_BBC)
        assertEquals("B1", cached.articles.single().level)
        assertFalse(cached.articles.single().levelIsEstimate)

        val snapshot = repo.snapshot()
        assertEquals("B1", snapshot.saved.single().level)
        assertFalse(snapshot.saved.single().levelIsEstimate)
        val custom = repo.sources().single { !it.builtIn }
        assertEquals("B1", custom.level)
        assertEquals("th", custom.language)
        assertTrue(NewsLanguages.isCefrLevel(custom.level))

        // Korean legacy levels normalize the same way; Japanese N-bands stay.
        val koCacheDir = File(tempFolder.root, "ko_legacy_cache")
        File(koCacheDir, "lists").mkdirs()
        val koArticle = legacyArticle.copy(
            id = "f_ko_legacy",
            sourceId = NewsSources.KO_BBC_ID,
            sourceName = NewsSources.KO_BBC.name,
            level = "N3",
            language = "ko",
        )
        File(koCacheDir, "lists/${NewsSources.KO_BBC_ID}.json").writeText(
            NewsJson.stringify(
                linkedMapOf(
                    "version" to 1,
                    "sourceId" to NewsSources.KO_BBC_ID,
                    "fetchedAt" to now,
                    "articles" to listOf(NewsCodec.articleToMap(koArticle)),
                ),
            ),
            Charsets.UTF_8,
        )
        val koRepo = NewsRepository(
            fetcher = FakeFetcher(),
            cacheDir = koCacheDir,
            builtInSources = NewsSources.koreanDefaults,
            clock = { now },
        )
        assertEquals("B1", koRepo.loadCachedFeed(NewsSources.KO_BBC).articles.single().level)
    }

    @Test
    fun thaiBuiltInFeedParsesAndCustomThaiFeedKeepsLanguageThroughRepository() = runBlocking {
        val rss = """
            <rss version="2.0"><channel>
              <title><![CDATA[BBC News ไทย]]></title>
              <link>https://www.bbc.com/thai</link>
              <language>th</language>
              <item>
                <title>วันนี้ฝนตกหนักในกรุงเทพฯ</title>
                <link>https://www.bbc.com/thai/articles/th-1</link>
                <guid>th-1</guid>
                <pubDate>Mon, 28 Dec 2026 09:00:00 +0700</pubDate>
                <description><![CDATA[<p>วันนี้ฝนตกหนัก เราไม่ได้ออกไปไหน</p><p>ประชาชนเตรียมร่ม</p>]]></description>
              </item>
            </channel></rss>
        """.trimIndent()
        val fetcher = FakeFetcher().apply { respond(NewsSources.TH_BBC_RSS_URL, rss) }
        val dir = File(tempFolder.root, "th_cache")
        val repo = NewsRepository(
            fetcher = fetcher,
            cacheDir = dir,
            builtInSources = NewsSources.defaultsFor(SourceLangId.TH),
            clock = { now },
        )
        assertEquals(listOf(NewsSources.TH_BBC_ID), repo.sources().map { it.id })

        val result = repo.refreshFeed(NewsSources.TH_BBC, force = true)
        assertNull(result.error)
        val article = result.articles.single()
        assertEquals("th", article.language)
        assertEquals(NewsSources.TH_BBC_ID, article.sourceId)
        assertEquals("BBC News ไทย", article.sourceName)
        assertEquals("B1", article.level)
        assertFalse(article.levelIsEstimate)
        assertEquals(listOf("วันนี้ฝนตกหนัก เราไม่ได้ออกไปไหน", "ประชาชนเตรียมร่ม"), article.paragraphs)

        // RSS descriptions already carry the body: opening needs no page fetch.
        val loaded = repo.loadArticle(article, forceRefresh = false)
        assertEquals(article.paragraphs, loaded.article.paragraphs)
        assertEquals(listOf(NewsSources.TH_BBC_RSS_URL), fetcher.calls)

        // A custom Thai feed tagged th-TH canonicalizes to "th" and gets CEFR B1.
        val custom = repo.addCustomSource("ข่าวไทย", "https://example.test/th-feed.xml", "th-TH")
        assertEquals("th", custom.language)
        assertEquals("B1", custom.level)
        assertTrue(repo.sources().any { it.id == custom.id && !it.builtIn && it.language == "th" })
        // Adding the same URL again returns the existing source unchanged.
        assertEquals(custom, repo.addCustomSource("again", "https://example.test/th-feed.xml", "th"))
    }

    // ----------------------------------------------------------------- analysis

    @Test
    fun thaiSplitSentencesUsesSpacesAndKeepsParentheticalsAndQuotesTogether() {
        assertEquals(
            listOf("วันนี้ฝนตกหนัก", "เราไม่ได้ออกไปไหน"),
            NewsTextAnalyzer.splitSentences("วันนี้ฝนตกหนัก เราไม่ได้ออกไปไหน", "th"),
        )
        assertEquals(
            listOf("วันนี้ (28 ธ.ค.)", "ศาลฎีกามีคำสั่ง"),
            NewsTextAnalyzer.splitSentences("วันนี้ (28 ธ.ค.) ศาลฎีกามีคำสั่ง", "th"),
        )
        assertEquals(
            listOf("เขากล่าวว่า \"เราจะไป\"", "และยิ้ม"),
            NewsTextAnalyzer.splitSentences("เขากล่าวว่า \"เราจะไป\" และยิ้ม", "th"),
        )
        assertEquals(
            listOf("บรรทัดหนึ่ง", "บรรทัดสอง"),
            NewsTextAnalyzer.splitSentences("บรรทัดหนึ่ง\nบรรทัดสอง", "th"),
        )
        // Thai uses the Thai path only when its language is known; Japanese
        // punctuation/paragraph behavior still applies inside a chunk.
        assertEquals(
            listOf("ประโยคหนึ่ง!", "ประโยคสอง"),
            NewsTextAnalyzer.splitSentences("ประโยคหนึ่ง! ประโยคสอง", "th"),
        )
        // The space before the repetition mark ๆ belongs to the previous word
        // ("ต่าง ๆ"), never a one-character sentence of its own.
        assertEquals(
            listOf("นโยบายต่าง ๆ", "ที่หลายประเทศนำมาปรับใช้"),
            NewsTextAnalyzer.splitSentences("นโยบายต่าง ๆ ที่หลายประเทศนำมาปรับใช้", "th"),
        )
    }

    @Test
    fun thaiArticleWithoutEngineSkipsJapaneseGrammarAndUsesCefrLevel() = runBlocking {
        val paragraphs = listOf(
            "รัฐบาลประกาศมาตรการใหม่ เพื่อแก้ปัญหาเศรษฐกิจ",
            "วันนี้ อากาศ ดีมาก",
        )
        val article = NewsArticle(
            id = "f_th_1",
            title = "ประกาศมาตรการใหม่",
            sourceId = "custom_th",
            sourceName = "ข่าวไทย",
            url = "https://example.test/th/1",
            paragraphs = paragraphs,
            level = "B1",
            language = "th",
        )
        var grammarCalls = 0
        val analysis = NewsTextAnalyzer.analyze(
            article = article,
            engine = null,
            grammarMatcher = { _, _ ->
                grammarCalls++
                emptyList()
            },
            sourceLevel = "B1",
        )

        // Thai never runs the Japanese JLPT grammar matcher.
        assertEquals(0, grammarCalls)
        assertTrue(analysis.grammarPoints.isEmpty())

        assertEquals(
            listOf("รัฐบาลประกาศมาตรการใหม่", "เพื่อแก้ปัญหาเศรษฐกิจ", "วันนี้", "อากาศ", "ดีมาก"),
            analysis.sentences.map { it.text },
        )
        // No-engine fallback still finds Thai-only candidates (never kanji).
        assertTrue(analysis.vocabulary.isNotEmpty())
        assertTrue(analysis.vocabulary.none { it.hasKanji })
        assertTrue(analysis.vocabulary.all { candidate -> candidate.lemma.any { NewsTextAnalyzer.isThai(it) } })
        assertTrue(analysis.wordCount > 0)

        // No JLPT labels on Thai: the estimate is always CEFR.
        assertTrue(analysis.level.level in cefrBands)
        assertEquals(analysis.level.level, analysis.level.label)
        assertTrue(analysis.level.isEstimate)
        assertTrue(analysis.level.reasons.contains("thai=true"))
        assertFalse(analysis.level.level.startsWith("N"))
    }

    @Test
    fun thaiEstimateLevelUsesCefrAndIgnoresLegacyJlptSourceLevels() {
        val easy = NewsTextAnalyzer.estimateLevel(
            "วันนี้ อากาศ ดีมาก เรา ไป โรงเรียน กับ เพื่อน",
            language = "th",
            sourceLevel = "B1",
        )
        assertEquals("A1", easy.level)
        assertTrue(easy.isEstimate)
        assertTrue(easy.reasons.contains("thai=true"))
        assertTrue(easy.reasons.any { it.startsWith("score=") })
        assertFalse(easy.level.startsWith("N"))

        val formalSentence = "รัฐบาลประกาศมาตรการใหม่ เพื่อแก้ปัญหาเศรษฐกิจ และสนับสนุนบริษัทในตลาด ของประเทศ"
        val hardText = (formalSentence + " ").repeat(12)
        val hard = NewsTextAnalyzer.estimateLevel(hardText, language = "th-TH", sourceLevel = "N3")
        assertTrue("expected CEFR band, got ${hard.level}", hard.level in cefrBands)
        assertEquals("B2", hard.level)
        assertTrue(hard.reasons.any { it.startsWith("thai_formal=") })
        assertFalse(hard.level.startsWith("N"))

        // Clamping uses the CEFR source level, not the JLPT table.
        val clamped = NewsTextAnalyzer.estimateLevel(
            hardText,
            language = "th",
            sourceLevel = "B1",
            clampToSource = true,
        )
        assertEquals("B1", clamped.level)
        assertTrue(clamped.reasons.contains("source_ceiling=B1"))
        assertTrue(clamped.reasons.any { it.startsWith("heuristic_level=") })

        val fromSource = NewsTextAnalyzer.estimateLevel("   ", language = "th", sourceLevel = "B1")
        assertFalse(fromSource.isEstimate)
        assertEquals("B1", fromSource.level)
        assertEquals(listOf("source_level"), fromSource.reasons)

        val emptyLegacy = NewsTextAnalyzer.estimateLevel("", language = "th", sourceLevel = "N3")
        assertEquals("B1", emptyLegacy.level)
        assertEquals(listOf("empty"), emptyLegacy.reasons)
    }

    @Test
    fun thaiArticleWithFakeEngineReinsertsSpacesAndPunctuationAndUsesEngineTokens() = runBlocking {
        val sentence = "รัฐบาล (วันนี้) ประกาศนโยบายใหม่"
        val tokens = listOf(
            TokenSpan("รัฐบาล", "รัฐบาล", null),
            TokenSpan("วันนี้", "วันนี้", null),
            TokenSpan("ประกาศ", "ประกาศ", null),
            TokenSpan("นโยบาย", "นโยบาย", null),
            TokenSpan("ใหม่", "ใหม่", null),
        )
        var tokenizeCalls = 0
        val engine = object : NewsTextEngine {
            override suspend fun tokenizeForBoxes(text: String): List<TokenSpan> {
                tokenizeCalls++
                return tokens.filter { text.contains(it.surface) }
            }

            override suspend fun annotateForHintText(text: String): List<HintTextAnnotation> = emptyList()
        }
        val article = NewsArticle(
            id = "f_th_2",
            title = "นโยบายใหม่",
            sourceId = NewsSources.TH_BBC_ID,
            sourceName = NewsSources.TH_BBC.name,
            url = "https://www.bbc.com/thai/articles/th-2",
            paragraphs = listOf(sentence),
            level = NewsSources.TH_BBC.level,
            language = "th",
        )
        val doc = NewsTextAnalyzer.buildReaderDocument(
            article = article,
            engine = engine,
            grammarMatcher = null,
            sourceLevel = NewsSources.TH_BBC.level,
        )
        assertTrue(tokenizeCalls > 0)
        assertEquals(
            listOf("รัฐบาล (วันนี้)", "ประกาศนโยบายใหม่"),
            doc.sentences.map { it.text },
        )

        // The rendered sentences are exactly the source text: skipped spaces
        // and parentheses come back as plain non-tappable tokens.
        for (readerSentence in doc.sentences) {
            assertEquals(readerSentence.text, readerSentence.tokens.joinToString("") { it.surface })
        }
        val firstTokens = doc.sentences.first().tokens
        assertTrue(firstTokens.any { it.surface == " " && !it.isWord && !it.isFallback })
        assertTrue(firstTokens.any { it.surface == "(" && !it.isWord })
        assertTrue(firstTokens.any { it.surface == ")" && !it.isWord })

        val firstWords = doc.sentences.first().tokens.filter { it.isWord }
        assertEquals(listOf("รัฐบาล", "วันนี้"), firstWords.map { it.surface })
        assertEquals(listOf("รัฐบาล", "วันนี้"), firstWords.map { it.lookupForm })
        assertTrue(firstWords.all { it.reading.isEmpty() })

        // Vocabulary comes from the engine tokens (Thai content words only, no kanji).
        val vocab = doc.analysis.vocabulary.associateBy { it.lemma }
        assertTrue(vocab.containsKey("รัฐบาล"))
        assertTrue(vocab.containsKey("นโยบาย"))
        assertTrue(vocab.containsKey("ใหม่"))
        assertTrue(doc.analysis.vocabulary.none { it.hasKanji })

        // Thai function words (stop list) never become vocabulary candidates.
        val filtered = NewsTextAnalyzer.vocabularyFromTokens(
            listOf(
                TokenSpan("รัฐบาล", "รัฐบาล", null),
                TokenSpan("ที่", "ที่", null),
                TokenSpan("ใน", "ใน", null),
                TokenSpan("นโยบาย", "นโยบาย", null),
            ),
            thai = true,
        )
        assertEquals(listOf("รัฐบาล", "นโยบาย"), filtered.map { it.lemma })
        assertTrue(doc.analysis.grammarPoints.isEmpty())
        assertTrue(doc.analysis.level.level in cefrBands)
        assertTrue(doc.analysis.level.reasons.contains("thai=true"))
        // Token-backed word count counts the engine's words, not raw chunks.
        assertEquals(5, doc.analysis.wordCount)
    }

    // -------------------------------------------------------------- translation

    @Test
    fun thaiNewsTranslationRoutesThroughThBackendCode() = runBlocking {
        assertEquals("th", newsTranslationCode(SourceLangId.TH))

        val calls = ArrayList<Triple<String, String, String>>()
        val translator = OfflineNewsTranslator(
            backend = { text, source, target ->
                calls.add(Triple(text, source, target))
                "translated:$source->$target"
            },
        )
        assertEquals(
            "translated:th->en",
            translator.translate("วันนี้ฝนตกหนัก", SourceLangId.TH, "en"),
        )
        assertEquals(Triple("วันนี้ฝนตกหนัก", "th", "en"), calls.last())
        assertEquals(
            "translated:th->ja",
            translator.translate("วันนี้ฝนตกหนัก", SourceLangId.TH, "ja"),
        )
        assertEquals(Triple("วันนี้ฝนตกหนัก", "th", "ja"), calls.last())

        // Same-language bypass never calls a backend, including target "th".
        val before = calls.size
        assertEquals("วันนี้ฝนตกหนัก", translator.translate("วันนี้ฝนตกหนัก", SourceLangId.TH, "th"))
        assertEquals("ข้อความ", translator.translate("ข้อความ", SourceLangId.TH, "th"))
        assertEquals(before, calls.size)
        // Other language routing is unchanged.
        assertTrue(NewsLanguages.customFeedChoices.contains("th"))
    }
}
