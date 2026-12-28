package com.huabi.lens.language

import android.content.Context
import android.database.sqlite.SQLiteDatabase
import androidx.test.core.app.ApplicationProvider
import com.hankcs.hanlp.dictionary.CustomDictionary
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/**
 * Regression audit for Traditional Chinese readings in [ChineseEngine]:
 * HanLP's portable pinyin dictionary is Simplified-keyed, so the engine must
 * analyze OpenCC t2s Simplified text while keeping spans and lookups on the
 * reader's original characters and offsets.
 *
 * Covers the reported words (銀行, 教書, 因為, 行當, 百發百中, 覺得, 們, 子),
 * Simplified parity, mixed-script and Latin-mixed sentences, token tiling,
 * the conservative length-changing conversion fallback, and
 * CustomDictionary injection of converted Simplified headwords against a
 * fixture pack.
 */
@RunWith(RobolectricTestRunner::class)
class ChineseTraditionalReadingAuditTest {

    private val traditionalSentence =
        "我昨天去銀行教書，他因為行當百發百中而覺得很高興，我們和孩子們都來了。"
    private val simplifiedSentence =
        "我昨天去银行教书，他因为行当百发百中而觉得很高兴，我们和孩子们都来了。"

    @Test fun `analysis converts traditional to simplified with the same length`() {
        val analysis = ChineseAnalysisText.of(traditionalSentence)
        assertTrue(analysis.converted)
        assertEquals(simplifiedSentence, analysis.analyzed)
        assertEquals(traditionalSentence.length, analysis.analyzed.length)
        assertEquals(traditionalSentence, analysis.source)

        val simplified = ChineseAnalysisText.of(simplifiedSentence)
        assertFalse(simplified.converted)
        assertEquals(simplifiedSentence, simplified.analyzed)

        val mixed = "我昨天去銀行教書，学了很多新东西。"
        val mixedAnalysis = ChineseAnalysisText.of(mixed)
        assertTrue(mixedAnalysis.converted)
        assertEquals("我昨天去银行教书，学了很多新东西。", mixedAnalysis.analyzed)
        assertEquals(mixed.length, mixedAnalysis.analyzed.length)

        val blank = ChineseAnalysisText.of("   ")
        assertFalse(blank.converted)
        assertEquals("   ", blank.analyzed)
    }

    @Test fun `length changing conversion is refused so offsets stay on source`() {
        // OpenCC4J t2s is one char to one char today; if a future table
        // changes length, the source itself is analyzed rather than letting
        // analyzed offsets and pinyin drift against the original text.
        val fallback = ChineseAnalysisText.fromConversion("銀行", "银")
        assertFalse(fallback.converted)
        assertEquals("銀行", fallback.source)
        assertEquals("銀行", fallback.analyzed)

        val missing = ChineseAnalysisText.fromConversion("銀行", null)
        assertFalse(missing.converted)
        assertEquals("銀行", missing.analyzed)

        val accepted = ChineseAnalysisText.fromConversion("銀行", "银行")
        assertTrue(accepted.converted)
        assertEquals("银行", accepted.analyzed)
    }

    @Test fun `traditional words read with simplified pinyin and original surfaces`() = runBlocking {
        val ctx = ApplicationProvider.getApplicationContext<Context>()
        val engine = freshEngine(ctx)

        val trad = engine.annotate(traditionalSentence, AnnotationDepth.TOKENS)
        val simp = engine.annotate(simplifiedSentence, AnnotationDepth.TOKENS)

        assertTiles(traditionalSentence, trad)
        assertTiles(simplifiedSentence, simp)
        assertEquals(traditionalSentence, trad.text)

        // The reported words, with the readings the Simplified source gets:
        // before this fix raw HanLP read 銀行 yín xíng, 教書 jiào shū,
        // 因為 yīn wéi, 行當 xíng dāng, 百發百中 ... zhōng and 覺得 jué dé.
        assertEquals(listOf("yín", "háng"), readingsOf(trad, "銀行"))
        assertEquals(listOf("jiāo", "shū"), readingsOf(trad, "教書"))
        assertEquals(listOf("yīn", "wèi"), readingsOf(trad, "因為"))
        assertEquals(listOf("háng", "dàng"), readingsOf(trad, "行當"))
        assertEquals(listOf("bǎi", "fā", "bǎi", "zhòng"), readingsOf(trad, "百發百中"))
        assertEquals(listOf("jué", "de"), readingsOf(trad, "覺得"))
        assertEquals(listOf("wǒ", "men"), readingsOf(trad, "我們"))

        // 們 after a phrase and 子 inside a phrase get their phrase-table
        // neutral-tone readings (raw Traditional 人們 -> rén mén,
        // 兒子 -> ér zǐ).
        assertEquals(listOf("rén", "men"), allReadings(engine.annotate("人們", AnnotationDepth.TOKENS)))
        assertEquals(listOf("ér", "zi"), allReadings(engine.annotate("兒子", AnnotationDepth.TOKENS)))

        // Simplified parity: same spans, offsets, lookup-worthiness and
        // pinyin as the Simplified twin of the sentence.
        assertEquals(simp.spans.size, trad.spans.size)
        for (i in trad.spans.indices) {
            val t = trad.spans[i]
            val s = simp.spans[i]
            assertEquals("start of span $i (${t.surface})", s.start, t.start)
            assertEquals("end of span $i (${t.surface})", s.end, t.end)
            assertEquals("surface length of span $i", s.surface.length, t.surface.length)
            assertEquals("lookupForm presence of span $i", s.lookupForm != null, t.lookupForm != null)
            assertEquals("readings of span $i (${t.surface})", s.furigana.map { it.reading }, t.furigana.map { it.reading })
        }
        assertEquals(simp.hintAnnotations(), trad.hintAnnotations())
    }

    @Test fun `mixed script and Latin sentences tile the source in original characters`() = runBlocking {
        val ctx = ApplicationProvider.getApplicationContext<Context>()
        val engine = freshEngine(ctx)

        val samples = listOf(
            traditionalSentence,
            "我昨天去銀行教書，学了很多新东西。",
            "他学中文，覺得銀行的行當很有意思。",
            "我用iPhone查銀行的資料，覺得很方便。",
            "銀行、教書、因為、行當、百發百中、覺得、兒子、人們。",
            "Simplified only: 我昨天去银行教书，觉得很高兴。",
        )
        for (source in samples) {
            val analysis = ChineseAnalysisText.of(source)
            val trad = engine.annotate(source, AnnotationDepth.WORDS)
            assertEquals(source, trad.text)
            assertTiles(source, trad)
            val analyzedTwin = engine.annotate(analysis.analyzed, AnnotationDepth.WORDS)
            assertEquals(source.length, analysis.analyzed.length)
            assertEquals(analyzedTwin.spans.size, trad.spans.size)
            for (i in trad.spans.indices) {
                val t = trad.spans[i]
                val s = analyzedTwin.spans[i]
                assertEquals(s.start, t.start)
                assertEquals(s.end, t.end)
                assertEquals(s.furigana.map { it.reading }, t.furigana.map { it.reading })
            }

            val tokens = engine.tokenize(source)
            assertTrue("expected tokens for $source", tokens.isNotEmpty())
            for (token in tokens) {
                assertEquals("lookup keeps source script in $source", token.surface, token.lookupForm)
                assertTrue("surface ${token.surface} is from source $source", token.surface in source)
            }
        }

        // The Traditional half keeps Traditional surfaces and simplified-only
        // glyphs never leak into tokens.
        val mixed = engine.annotate("我昨天去銀行教書，学了很多新东西。", AnnotationDepth.WORDS)
        assertEquals(listOf("yín", "háng"), readingsOf(mixed, "銀行"))
        assertEquals(listOf("jiāo", "shū"), readingsOf(mixed, "教書"))
        val mixedTokens = engine.tokenize("我昨天去銀行教書，学了很多新东西。")
        val forbidden = listOf('银', '书', '为', '当', '发', '觉', '们', '儿')
        for (token in mixedTokens) {
            assertFalse(
                "simplified glyph leaked into source-script token ${token.surface}",
                token.surface.any { it in forbidden },
            )
        }
    }

    @Test fun `custom dictionary injection uses simplified keys and lookups keep the source form`() = runBlocking {
        val ctx = ApplicationProvider.getApplicationContext<Context>()
        clearSingletons()
        writeFixture(ctx)
        val engine = ChineseEngine(ctx)
        ChineseDictionaryManager.get(ctx).injectCustomDictEntriesOnce()

        // Both the converted Simplified headword and the original Traditional
        // one are in HanLP's runtime dictionary.
        assertTrue("simplified 赋能 injected", CustomDictionary.contains("赋能"))
        assertTrue("traditional 賦能 injected", CustomDictionary.contains("賦能"))

        val source = "我昨天去銀行教書，覺得因為行當百發百中而很高興。"
        val ann = engine.annotate(source, AnnotationDepth.WORDS)
        assertTiles(source, ann)
        assertEquals(listOf("yín", "háng"), readingsOf(ann, "銀行"))
        assertEquals(listOf("jiāo", "shū"), readingsOf(ann, "教書"))
        assertEquals(listOf("jué", "de"), readingsOf(ann, "覺得"))
        assertEquals(listOf("yīn", "wèi"), readingsOf(ann, "因為"))
        assertEquals(listOf("háng", "dàng"), readingsOf(ann, "行當"))
        assertEquals(listOf("bǎi", "fā", "bǎi", "zhòng"), readingsOf(ann, "百發百中"))

        // A pack-only compound is segmented with the injected Simplified key
        // and still reported on its Traditional surface, with its original
        // form feeding lookup.
        val empowered = engine.tokenize("使用賦能")
        assertTrue(
            "expected 賦能 among ${empowered.map { it.surface }}",
            empowered.any { it.surface == "賦能" && it.lookupForm == "賦能" },
        )

        val entry = engine.lookup("銀行", null)
        assertNotNull("pack lookup by original Traditional surface", entry)
        assertEquals("yín háng", entry!!.entries.single().headwords.first().reading)

        val hant = ChineseEngine(ctx, SourceLangId.ZH_HANT)
        val hantEntry = hant.lookup("銀行", null)
        assertNotNull(hantEntry)
        assertEquals("銀行", hantEntry!!.entries.single().headwords.first().written)
        assertEquals("yín háng", hantEntry.entries.single().headwords.first().reading)
    }

    private fun readingsOf(ann: SentenceAnnotation, surface: String): List<String> =
        ann.spans.filter { it.surface == surface }
            .flatMap { span -> span.furigana.mapNotNull { it.reading } }

    private fun allReadings(ann: SentenceAnnotation): List<String> =
        ann.spans.flatMap { span -> span.furigana.mapNotNull { it.reading } }

    private fun assertTiles(text: String, ann: SentenceAnnotation) {
        var cursor = 0
        for (span in ann.spans) {
            assertTrue("offsetless span ${span.surface} in tiled annotation of $text", span.start >= 0)
            assertEquals("span start after previous span in $text", cursor, span.start)
            assertEquals("surface matches source at ${span.start} in $text", span.surface, text.substring(span.start, span.end))
            assertEquals("furigana text matches surface ${span.surface}", span.surface, span.furigana.joinToString("") { it.text })
            cursor = span.end
        }
        assertEquals("spans cover the whole source $text", text.length, cursor)
    }

    private fun freshEngine(ctx: Context): ChineseEngine {
        clearSingletons()
        return ChineseEngine(ctx)
    }

    private fun clearSingletons() {
        SourceLanguageEngines.releaseForPack(SourceLangId.ZH.packId)
        ChineseDictionaryManager::class.java.getDeclaredField("instance").apply {
            isAccessible = true
            set(null, null)
        }
    }

    private fun writeFixture(ctx: Context) {
        val dbFile = LanguagePackStore.dictDbFor(ctx, SourceLangId.ZH)
        dbFile.parentFile!!.mkdirs()
        if (dbFile.exists()) dbFile.delete()
        SQLiteDatabase.openOrCreateDatabase(dbFile, null).use { db ->
            db.execSQL("CREATE TABLE entry (id INTEGER PRIMARY KEY, is_common INTEGER NOT NULL DEFAULT 0, freq_score INTEGER NOT NULL DEFAULT 0)")
            db.execSQL("CREATE TABLE headword (entry_id INTEGER NOT NULL, position INTEGER NOT NULL, text TEXT NOT NULL)")
            db.execSQL("CREATE TABLE reading (entry_id INTEGER NOT NULL, position INTEGER NOT NULL, text TEXT NOT NULL, no_kanji INTEGER NOT NULL DEFAULT 0)")
            db.execSQL("CREATE TABLE sense (entry_id INTEGER NOT NULL, position INTEGER NOT NULL, pos TEXT NOT NULL, glosses TEXT NOT NULL, misc TEXT NOT NULL DEFAULT '')")
            db.execSQL("CREATE INDEX idx_headword_text ON headword(text)")
            fun line(id: Long, simplified: String, traditional: String?, reading: String, gloss: String) {
                db.execSQL("INSERT INTO entry VALUES ($id, 1, 70)")
                db.execSQL("INSERT INTO headword VALUES ($id, 0, '$simplified')")
                if (traditional != null) db.execSQL("INSERT INTO headword VALUES ($id, 1, '$traditional')")
                db.execSQL("INSERT INTO reading VALUES ($id, 0, '$reading', 0)")
                db.execSQL("INSERT INTO sense VALUES ($id, 0, '', '$gloss', '')")
            }
            line(1, "银行", "銀行", "yin2 hang2", "bank")
            line(2, "教书", "教書", "jiao1 shu1", "to teach")
            line(3, "因为", "因為", "yin1 wei4", "because")
            line(4, "行当", "行當", "hang2 dang4", "trade; profession")
            line(5, "百发百中", "百發百中", "bai3 fa1 bai3 zhong4", "every shot hits the target")
            line(6, "觉得", "覺得", "jue2 de5", "to feel")
            line(7, "儿子", "兒子", "er2 zi5", "son")
            line(8, "人们", "人們", "ren2 men5", "people")
            line(9, "我们", "我們", "wo3 men5", "we")
            line(10, "赋能", "賦能", "fu4 neng2", "to empower")
        }
    }
}
