package com.huabi.lens.chinese

import android.content.Context
import android.database.sqlite.SQLiteDatabase
import androidx.test.core.app.ApplicationProvider
import com.huabi.lens.language.ChineseDictionaryManager
import com.huabi.lens.language.LanguagePackStore
import com.huabi.lens.language.SourceLangId
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/**
 * [ChineseDictionaryManager] over a small CC-CEDICT-shaped pack for
 * Simplified and Traditional lookup and prefix search: the default entry by
 * lead-reading table and frequency, numbered and tone-marked reading hints,
 * Traditional headword display, and ranked prefix completion in either
 * script. Single test method because the manager singleton binds to the
 * first Context that builds it (same constraint as the existing
 * ChineseDictionaryManagerTest).
 */
@RunWith(RobolectricTestRunner::class)
class ChineseEngineDictionaryTest {

    @Test fun `lookup hints alternatives and prefix search work in both scripts`() = runBlocking {
        val ctx = ApplicationProvider.getApplicationContext<Context>()
        clearSingleton()
        writeFixture(ctx)
        val dict = ChineseDictionaryManager.get(ctx)

        // Simplified 东西: the lead table picks "thing" (dōng xi).
        val thing = dict.lookup("东西")!!.entries.single()
        assertEquals("dōng xi", thing.headwords.first().reading)
        assertEquals("thing", thing.senses.single().targetDefinitions.first())
        assertEquals("东西", thing.slug)
        assertEquals(listOf("东西", "東西"), thing.headwords.map { it.written })

        // A numbered hint for the other reading picks it and is reported as
        // a non-default pick; the default reading's hint is not a pick.
        val eastWest = dict.lookupGroup("东西", preferTraditional = false, reading = "dong1 xi1")!!
        assertTrue(eastWest.hinted)
        assertEquals("east and west", eastWest.response.entries.single().senses.single().targetDefinitions.single())
        assertEquals("dōng xī", eastWest.response.entries.single().headwords.first().reading)
        assertEquals(setOf("dōng xi"), eastWest.otherReadings)
        assertEquals(setOf("dōng xī"), dict.lookupGroup("东西", false, null)!!.otherReadings)
        val thingById = dict.lookupGroup("东西", preferTraditional = false, reading = "dong1xi5")!!
        assertFalse(thingById.hinted)
        assertEquals("thing", thingById.response.entries.single().senses.single().targetDefinitions.first())
        // A hint no group matches falls back to the default, never null.
        assertFalse(dict.lookupGroup("东西", false, "zzz")!!.hinted)
        // A tone-marked hint matches too.
        assertTrue(dict.lookupGroup("东西", false, "dōng xī")!!.hinted)

        // Traditional reader: the Traditional form is shown, Simplified stays
        // a lookup form, and the same lead reading wins.
        val hant = dict.lookup("東西", preferTraditional = true, reading = null)!!.entries.single()
        assertEquals("dōng xi", hant.headwords.first().reading)
        assertEquals("東西", hant.slug)
        assertEquals(listOf("東西", "东西"), hant.headwords.map { it.written })
        assertEquals("thing", hant.senses.single().targetDefinitions.first())
        // Looking up the Simplified surface in Traditional mode still shows
        // the Traditional headword; the reverse shows Simplified.
        assertEquals("東西", dict.lookup("东西", preferTraditional = true, reading = null)!!.entries.single().slug)
        assertEquals("东西", dict.lookup("東西", preferTraditional = false, reading = null)!!.entries.single().slug)

        // 银行 / 銀行: Traditional and Simplified forms are one entry.
        val bankHans = dict.lookup("银行")!!.entries.single()
        assertEquals("yín háng", bankHans.headwords.first().reading)
        assertEquals(listOf("银行", "銀行"), bankHans.headwords.map { it.written })
        assertEquals("銀行", dict.lookup("銀行", preferTraditional = true, reading = null)!!.entries.single().slug)
        assertEquals(listOf("銀行", "银行"), dict.lookup("銀行", preferTraditional = true, reading = null)!!.entries.single().headwords.map { it.written })

        // 里: Simplified merges 裡 under one lǐ entry; Traditional keeps
        // 裡 apart and offers the surname as an alternative.
        val liHans = dict.lookup("里")!!.entries.single()
        assertEquals("lǐ", liHans.headwords.first().reading)
        assertEquals("lining", liHans.senses.single().targetDefinitions.first())
        assertEquals(listOf("lǐ", "Lǐ"), dict.alternativeGroups("里", preferTraditional = false).map { it.reading })
        val liHant = dict.alternativeGroups("里", preferTraditional = true)
        assertEquals(listOf("裡", "里"), liHant.map { it.displayedForm })
        assertEquals(listOf("lǐ", "Lǐ"), liHant.map { it.reading })
        val inside = dict.lookup("裡", preferTraditional = true, reading = "li3")!!.entries.single()
        assertEquals("裡", inside.slug)
        assertEquals(listOf("裡", "里"), inside.headwords.map { it.written })
        assertEquals("lining", inside.senses.single().targetDefinitions.first())
        val surname = dict.lookupGroup("里", preferTraditional = true, reading = "Li3")!!
        assertTrue(surname.hinted)
        assertEquals("Li (surname)", surname.response.entries.single().senses.single().targetDefinitions.single())

        // Headword probe matches either script and nothing else.
        assertEquals(setOf("东西", "東西", "银行", "銀行", "裡"), dict.existingHeadwords(listOf("东西", "東西", "银行", "銀行", "裡", "放在")))
        assertEquals(emptySet<String>(), dict.existingHeadwords(emptyList()))

        // Prefix search: exact match leads, then frequency, displayed in the
        // preferred script, deduplicated to one suggestion per written word.
        assertEquals(listOf("学", "学生", "学习"), dict.searchPrefix("学", limit = 10, preferTraditional = false))
        assertEquals(listOf("學", "學生", "學習"), dict.searchPrefix("学", limit = 10, preferTraditional = true))
        assertEquals(listOf("学", "学生", "学习"), dict.searchPrefix("學", limit = 10, preferTraditional = false))
        assertEquals(listOf("學", "學生", "學習"), dict.searchPrefix("學", limit = 10, preferTraditional = true))
        assertEquals(listOf("學"), dict.searchPrefix("学", limit = 1, preferTraditional = true))
        assertEquals(listOf("东西"), dict.searchPrefix("东", limit = 10, preferTraditional = false))
        assertEquals(listOf("東西"), dict.searchPrefix("东", limit = 10, preferTraditional = true))
        assertEquals(listOf("東西"), dict.searchPrefix("東西", limit = 10, preferTraditional = true))
        assertEquals(listOf("东西"), dict.searchPrefix("東西", limit = 10, preferTraditional = false))
        assertEquals(listOf("裡", "里"), dict.searchPrefix("里", limit = 10, preferTraditional = true))
        assertEquals(emptyList<String>(), dict.searchPrefix("  ", limit = 10))
        assertEquals(emptyList<String>(), dict.searchPrefix("猫", limit = 10))
        assertEquals(emptyList<String>(), dict.searchPrefix("", limit = 10))
        assertNull(dict.lookup("猫"))
        assertNull(dict.lookup("放在"))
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
            fun line(id: Long, freq: Int, simplified: String, traditional: String?, reading: String, glosses: List<String>) {
                db.execSQL("INSERT INTO entry VALUES ($id, 1, $freq)")
                db.execSQL("INSERT INTO headword VALUES ($id, 0, '$simplified')")
                if (traditional != null) db.execSQL("INSERT INTO headword VALUES ($id, 1, '$traditional')")
                db.execSQL("INSERT INTO reading VALUES ($id, 0, '$reading', 0)")
                db.execSQL("INSERT INTO sense VALUES ($id, 0, '', '${glosses.joinToString("\t")}', '')")
            }
            line(1, 80, "学", "學", "xue2", listOf("to learn", "to study"))
            line(2, 75, "学生", "學生", "xue2 sheng1", listOf("student", "schoolchild"))
            line(3, 70, "学习", "學習", "xue2 xi2", listOf("to learn", "to study"))
            line(4, 71, "里", "裡", "li3", listOf("lining", "interior", "inside"))
            line(5, 71, "里", null, "Li3", listOf("Li (surname)"))
            line(6, 64, "东西", "東西", "dong1 xi1", listOf("east and west"))
            line(7, 64, "东西", "東西", "dong1 xi5", listOf("thing", "stuff"))
            line(8, 70, "银行", "銀行", "yin2 hang2", listOf("bank"))
        }
    }

    private fun clearSingleton() {
        val field = ChineseDictionaryManager::class.java.getDeclaredField("instance")
        field.isAccessible = true
        field.set(null, null)
    }
}
