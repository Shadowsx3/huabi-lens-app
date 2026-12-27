package com.huabi.lens.dictionary

import android.content.Context
import android.database.sqlite.SQLiteDatabase
import androidx.test.core.app.ApplicationProvider
import com.huabi.lens.dictionary.jiten.JitenDeconjugator
import com.huabi.lens.language.ChineseDictionaryManager
import com.huabi.lens.language.LanguagePackStore
import com.huabi.lens.language.SourceLangId
import com.huabi.lens.language.WiktionaryDictionaryManager
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import java.io.File

/**
 * SQL-level hardening tests: Chinese prefix search de-duplicates displayed
 * headwords before applying the limit, both managers normalize search input,
 * and the Japanese prefix scan widens half-width katakana queries.
 */
@RunWith(RobolectricTestRunner::class)
class DictionaryManagersHardeningTest {

    private val ctx: Context get() = ApplicationProvider.getApplicationContext()

    // ── Chinese manager ────────────────────────────────────────────────

    private fun clearChineseInstance() {
        val field = ChineseDictionaryManager::class.java.getDeclaredField("instance")
        field.isAccessible = true
        field.set(null, null)
    }

    private fun writeChineseFixture() {
        val dbFile = LanguagePackStore.dictDbFor(ctx, SourceLangId.ZH)
        dbFile.parentFile!!.mkdirs()
        if (dbFile.exists()) dbFile.delete()
        SQLiteDatabase.openOrCreateDatabase(dbFile, null).use { db ->
            db.execSQL("CREATE TABLE entry (id INTEGER PRIMARY KEY, is_common INTEGER NOT NULL DEFAULT 0, freq_score INTEGER NOT NULL DEFAULT 0)")
            db.execSQL("CREATE TABLE headword (entry_id INTEGER NOT NULL, position INTEGER NOT NULL, text TEXT NOT NULL)")
            db.execSQL("CREATE TABLE reading (entry_id INTEGER NOT NULL, position INTEGER NOT NULL, text TEXT NOT NULL, no_kanji INTEGER NOT NULL DEFAULT 0)")
            db.execSQL("CREATE TABLE sense (entry_id INTEGER NOT NULL, position INTEGER NOT NULL, pos TEXT NOT NULL, glosses TEXT NOT NULL, misc TEXT NOT NULL DEFAULT '')")
            db.execSQL("CREATE INDEX idx_headword_text ON headword(text)")
            db.execSQL("CREATE INDEX idx_headword_entry ON headword(entry_id, position)")
            fun line(id: Long, freq: Int, simplified: String, traditional: String?, reading: String, gloss: String) {
                db.execSQL("INSERT INTO entry VALUES ($id, 1, $freq)")
                db.execSQL("INSERT INTO headword VALUES ($id, 0, '$simplified')")
                if (traditional != null) db.execSQL("INSERT INTO headword VALUES ($id, 1, '$traditional')")
                db.execSQL("INSERT INTO reading VALUES ($id, 0, '$reading', 0)")
                db.execSQL("INSERT INTO sense VALUES ($id, 0, '', '$gloss', '')")
            }
            // Two homograph entries share the displayed word 东西; a naive
            // limit-before-dedupe returns only one word for limit=2.
            line(1, 100, "东西", "東西", "dong1 xi1", "east and west")
            line(2, 100, "东西", "東西", "dong1 xi5", "thing")
            line(3, 90, "东方", "東方", "dong1 fang1", "east")
            // Exact match vs prefix: 中 is rarer than 中国 but exact wins.
            line(4, 10, "中", null, "zhong1", "middle")
            line(5, 200, "中国", "中國", "zhong1 guo2", "China")
        }
    }

    @Test fun `chinese prefix search dedupes display forms and normalizes lookup`() = runBlocking {
        clearChineseInstance()
        writeChineseFixture()
        val dict = ChineseDictionaryManager.get(ctx)

        assertEquals(listOf("东西", "东方"), dict.searchPrefix("东", limit = 2))
        assertEquals(listOf("东西", "东方"), dict.searchPrefix("东", limit = 10))
        assertEquals(listOf("東西", "東方"), dict.searchPrefix("東", limit = 2, preferTraditional = true))
        assertEquals(listOf("中", "中国"), dict.searchPrefix("中", limit = 2))
        assertEquals(emptyList<String>(), dict.searchPrefix("东", limit = 0))
        assertTrue(dict.searchPrefix("东", limit = -1).isEmpty())

        // Lookup trims surrounding whitespace before matching either script.
        assertNotNull(dict.lookup(" 中 "))
        assertNotNull(dict.lookup("中國"))
        assertNull(dict.lookup("  "))
    }

    // ── Wiktionary manager ──────────────────────────────────────────────

    private fun clearWiktionaryInstances() {
        val field = WiktionaryDictionaryManager::class.java.getDeclaredField("instances")
        field.isAccessible = true
        (field.get(null) as MutableMap<*, *>).clear()
    }

    private fun writeFrenchFixture() {
        val dbFile = LanguagePackStore.dictDbFor(ctx, SourceLangId.FR)
        dbFile.parentFile!!.mkdirs()
        if (dbFile.exists()) dbFile.delete()
        SQLiteDatabase.openOrCreateDatabase(dbFile, null).use { db ->
            db.execSQL("CREATE TABLE entry (id INTEGER PRIMARY KEY, is_common INTEGER NOT NULL DEFAULT 0, freq_score INTEGER NOT NULL DEFAULT 0)")
            db.execSQL("CREATE TABLE headword (entry_id INTEGER NOT NULL, position INTEGER NOT NULL, text TEXT NOT NULL)")
            db.execSQL("CREATE TABLE sense (entry_id INTEGER NOT NULL, position INTEGER NOT NULL, pos TEXT NOT NULL, glosses TEXT NOT NULL, misc TEXT NOT NULL DEFAULT '')")
            db.execSQL("CREATE INDEX idx_headword_text ON headword(text)")
            db.execSQL("INSERT INTO entry VALUES (1, 1, 100)")
            db.execSQL("INSERT INTO headword VALUES (1, 0, 'café')")
            db.execSQL("INSERT INTO sense VALUES (1, 0, 'noun', 'coffee shop', '')")
            db.execSQL("INSERT INTO entry VALUES (2, 0, 90)")
            db.execSQL("INSERT INTO headword VALUES (2, 0, 'café crème')")
            db.execSQL("INSERT INTO sense VALUES (2, 0, 'noun', 'coffee with cream', '')")
        }
    }

    @Test fun `wiktionary lookup and prefix search normalize NFC, case and whitespace`() = runBlocking {
        clearWiktionaryInstances()
        writeFrenchFixture()
        val dict = WiktionaryDictionaryManager.get(ctx, SourceLangId.FR)

        // Decomposed uppercase input (E + combining acute) reaches café.
        val decomposed = dict.lookup("CAFE\u0301", stemmed = null)
        assertNotNull(decomposed)
        assertEquals("café", decomposed!!.entries.single().slug)
        assertEquals("café", dict.lookup("  Café  ", stemmed = null)!!.entries.single().slug)

        assertEquals(listOf("café", "café crème"), dict.searchPrefix("CA", limit = 5))
        assertEquals(listOf("café"), dict.searchPrefix("CAFÉ", limit = 1))
        assertEquals(emptyList<String>(), dict.searchPrefix("ca", limit = 0))
        assertEquals(emptyList<String>(), dict.lookup("   ", stemmed = null)?.entries?.map { it.slug } ?: emptyList<String>())
    }

    // ── Japanese prefix scan ───────────────────────────────────────────

    @Test fun `japanese prefix scan widens half-width katakana queries`() = runBlocking {
        val file = File(ctx.cacheDir, "prefix-hardening.sqlite")
        if (file.exists()) file.delete()
        val db = SQLiteDatabase.openOrCreateDatabase(file, null)
        try {
            db.execSQL("CREATE TABLE entry (id INTEGER PRIMARY KEY, freq_score INTEGER NOT NULL DEFAULT 0)")
            db.execSQL("CREATE TABLE headword (entry_id INTEGER NOT NULL, position INTEGER NOT NULL, text TEXT NOT NULL, rank_score INTEGER NOT NULL DEFAULT 0)")
            db.execSQL("CREATE TABLE reading (entry_id INTEGER NOT NULL, position INTEGER NOT NULL, text TEXT NOT NULL, rank_score INTEGER NOT NULL DEFAULT 0, uk_applicable INTEGER NOT NULL DEFAULT 0)")
            db.execSQL("CREATE INDEX idx_headword_text ON headword(text)")
            db.execSQL("CREATE INDEX idx_reading_text ON reading(text)")
            db.execSQL("INSERT INTO entry VALUES (1, 100)")
            db.execSQL("INSERT INTO headword VALUES (1, 0, 'コンピュータ', 100)")
            db.execSQL("INSERT INTO reading VALUES (1, 0, 'コンピュータ', 100, 0)")

            assertEquals(listOf(1L), DictionaryManager.prefixEntryIds(db, "ｺﾝ", limit = 20, ranked = true))
            assertEquals(listOf(1L), DictionaryManager.prefixEntryIds(db, "こん", limit = 20, ranked = true))
            assertTrue(DictionaryManager.prefixEntryIds(db, "ｺﾝ", limit = 0, ranked = true).isEmpty())
        } finally {
            db.close()
            file.delete()
        }
    }
    // ── Jiten rule loading ─────────────────────────────────────────────

    @Test fun `jiten kind request resolves nasai to the dictionary verb`() {
        val deconjugator = JitenDeconjugator.instance(ctx)
        val taberu = deconjugator.deconjugate("食べなさい").filter { it.text == "食べる" }
        assertTrue(taberu.any { form -> form.process.contains("kind request") })
        val nomu = deconjugator.deconjugate("飲みなさい").filter { it.text == "飲む" }
        assertTrue(nomu.isNotEmpty())
    }

}
