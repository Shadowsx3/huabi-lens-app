package com.huabi.lens.yomitan

import android.database.sqlite.SQLiteDatabase
import android.net.Uri
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import java.io.File
import java.nio.charset.Charset
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

/**
 * End-to-end tests for the lookup fallbacks added after an exact-term miss:
 *  - Japanese reading-index fallback (kana lookup -> kanji headword; kanji
 *    lookup with a reading -> kana-only headword, never a kanji homophone);
 *  - exact matches still win and fallback never mixes into them;
 *  - Chinese simplified/traditional variant retry for zh only, never for ja;
 *  - legacy format-1 index.json `tagMeta` POS names;
 *  - the additive reading index exists;
 *  - CP932 (Shift_JIS) zip entry names import and resolve media.
 */
@RunWith(RobolectricTestRunner::class)
class YomitanLookupFallbackTest {

    private val ctx = RuntimeEnvironment.getApplication()
    private val root: File get() = YomitanDictionaryStore.rootDir(ctx)

    @Before
    fun setUp() {
        runBlocking { YomitanDataStore.resetForTest() }
        root.deleteRecursively()
    }

    @After
    fun tearDown() {
        runBlocking { YomitanDataStore.resetForTest() }
        root.deleteRecursively()
    }

    private fun indexJson(
        title: String,
        format: Int = 3,
        sourceLanguage: String = "ja",
        targetLanguage: String = "en",
    ): Pair<String, ByteArray> {
        val json = "{\"title\":\"$title\",\"format\":$format,\"revision\":\"1\"," +
            "\"sourceLanguage\":\"$sourceLanguage\",\"targetLanguage\":\"$targetLanguage\"}"
        return "index.json" to json.toByteArray(Charsets.UTF_8)
    }

    private fun zipOf(entries: List<Pair<String, ByteArray>>): File {
        val zip = File.createTempFile("yomitan-fallback", ".zip", ctx.cacheDir)
        ZipOutputStream(zip.outputStream()).use { out ->
            for ((name, bytes) in entries) {
                out.putNextEntry(ZipEntry(name))
                out.write(bytes)
                out.closeEntry()
            }
        }
        return zip
    }

    private suspend fun importZip(entries: List<Pair<String, ByteArray>>): YomitanImportResult {
        val zip = zipOf(entries)
        try {
            val uri = Uri.fromFile(zip)
            shadowOf(ctx.contentResolver).registerInputStream(uri, zip.inputStream())
            return YomitanDictionaryStore.import(ctx, uri)
        } finally {
            zip.delete()
        }
    }

    private suspend fun importRawZip(entries: List<Pair<ByteArray, ByteArray>>): YomitanImportResult {
        val zip = File.createTempFile("yomitan-fallback-raw", ".zip", ctx.cacheDir)
        writeRawStoredZip(zip, entries)
        try {
            val uri = Uri.fromFile(zip)
            shadowOf(ctx.contentResolver).registerInputStream(uri, zip.inputStream())
            return YomitanDictionaryStore.import(ctx, uri)
        } finally {
            zip.delete()
        }
    }

    @Test
    fun `kana lookup reaches a kanji-only imported entry through the reading index`() = runBlocking {
        val result = importZip(
            listOf(
                indexJson("KanaToKanji"),
                "term_bank_1.json" to
                    """[["猫","ねこ","","",1,["cat"]]]""".toByteArray(),
            ),
        )
        assertTrue("result: $result", result is YomitanImportResult.Success)

        val hira = YomitanDataStore.termSensesFor(ctx, "ja", "ねこ", setOf("ねこ"))
        assertEquals(listOf("cat"), hira.groups.flatMap { g -> g.senses.map { it.definition } })

        // Katakana lookup normalizes to the stored hiragana reading.
        val kata = YomitanDataStore.termSensesFor(ctx, "ja", "ネコ", setOf("ネコ"))
        assertEquals(listOf("cat"), kata.groups.flatMap { g -> g.senses.map { it.definition } })

        // Null reading: the kana term itself is the reading candidate.
        val bare = YomitanDataStore.termSensesFor(ctx, "ja", "ねこ", null)
        assertEquals(listOf("cat"), bare.groups.flatMap { g -> g.senses.map { it.definition } })
        assertEquals("ねこ", bare.resolvedReading)
    }

    @Test
    fun `kanji lookup falls back only to a kana-only headword not kanji homophones`() = runBlocking {
        val result = importZip(
            listOf(
                indexJson("KanjiToKana"),
                "term_bank_1.json" to (
                    """[["ねこ","ねこ","","",1,["kana cat"]],""" +
                        """["寝子","ねこ","","",2,["kanji homophone"]]]"""
                    ).toByteArray(),
            ),
        )
        assertTrue("result: $result", result is YomitanImportResult.Success)

        val lookup = YomitanDataStore.termSensesFor(ctx, "ja", "猫", setOf("ねこ"))
        assertEquals(
            listOf("kana cat"),
            lookup.groups.flatMap { g -> g.senses.map { it.definition } },
        )

        // Without a reading there is nothing safe to match on: no fallback.
        val noReading = YomitanDataStore.termSensesFor(ctx, "ja", "猫", null)
        assertTrue(noReading.groups.isEmpty())
    }

    @Test
    fun `exact term matches win over both fallbacks`() = runBlocking {
        val result = importZip(
            listOf(
                indexJson("ExactWins"),
                "term_bank_1.json" to (
                    """[["猫","ねこ","","",1,["kanji exact"]],""" +
                        """["ねこ","ねこ","","",2,["kana-only"]]]"""
                    ).toByteArray(),
            ),
        )
        assertTrue("result: $result", result is YomitanImportResult.Success)

        // 猫 exists: its exact row is returned, the kana-only row is not mixed in.
        val kanjiExact = YomitanDataStore.termSensesFor(ctx, "ja", "猫", setOf("ねこ"))
        assertEquals(
            listOf("kanji exact"),
            kanjiExact.groups.flatMap { g -> g.senses.map { it.definition } },
        )

        // ねこ exists: its exact row is returned, 猫's reading row is not mixed in.
        val kanaExact = YomitanDataStore.termSensesFor(ctx, "ja", "ねこ", setOf("ねこ"))
        assertEquals(
            listOf("kana-only"),
            kanaExact.groups.flatMap { g -> g.senses.map { it.definition } },
        )
    }

    @Test
    fun `zh script variant retry finds traditional or simplified entries only in zh lookups`() = runBlocking {
        val zh = importZip(
            listOf(
                indexJson("ZhVariant", sourceLanguage = "zh", targetLanguage = "en"),
                "term_bank_1.json" to (
                    """[["東","dong1","","",1,["east-trad"]],""" +
                        """["汉","han4","","",1,["han-simplified"]],""" +
                        """["国","guo2","","",1,["country-exact"]],""" +
                        """["國","guo2","","",2,["country-trad-variant"]]]"""
                    ).toByteArray(),
            ),
        )
        assertTrue("zh result: $zh", zh is YomitanImportResult.Success)
        val ja = importZip(
            listOf(
                indexJson("JaKanji", sourceLanguage = "ja", targetLanguage = "en"),
                "term_bank_1.json" to
                    """[["國","くに","","",1,["country-ja"]]]""".toByteArray(),
            ),
        )
        assertTrue("ja result: $ja", ja is YomitanImportResult.Success)

        // Simplified lookup -> Traditional entry (exact term misses).
        val simplifiedLookup = YomitanDataStore.termSensesFor(ctx, "zh", "东", setOf("dōng"))
        assertEquals(
            listOf("east-trad"),
            simplifiedLookup.groups.flatMap { g -> g.senses.map { it.definition } },
        )

        // Traditional lookup -> Simplified entry.
        val traditionalLookup = YomitanDataStore.termSensesFor(ctx, "zh", "漢", setOf("hàn"))
        assertEquals(
            listOf("han-simplified"),
            traditionalLookup.groups.flatMap { g -> g.senses.map { it.definition } },
        )

        // Exact spelling wins: 国 exists, so the Traditional 國 row is not mixed in.
        val exactLookup = YomitanDataStore.termSensesFor(ctx, "zh", "国", setOf("guó"))
        assertEquals(
            listOf("country-exact"),
            exactLookup.groups.flatMap { g -> g.senses.map { it.definition } },
        )

        // ja lookup of 国 must NOT use OpenCC variants or claim 國's reading row.
        val jaLookup = YomitanDataStore.termSensesFor(ctx, "ja", "国", setOf("くに"))
        assertTrue(jaLookup.groups.isEmpty())
    }

    @Test
    fun `format 1 index tagMeta provides POS tag names`() = runBlocking {
        val result = importZip(
            listOf(
                "index.json" to (
                    """{"title":"LegacyTags","format":1,"revision":"1","sourceLanguage":"ja",""" +
                        """"targetLanguage":"en","tagMeta":{""" +
                        """"n":{"category":"partOfSpeech","order":1,"notes":"noun","score":0},""" +
                        """"arch":{"category":"archaic","order":2}}}"""
                    ).toByteArray(),
                "term_bank_1.json" to
                    """[["猫","ねこ","n arch","",1,"cat"]]""".toByteArray(),
            ),
        )
        assertTrue("result: $result", result is YomitanImportResult.Success)

        val lookup = YomitanDataStore.termSensesFor(ctx, "ja", "猫", setOf("ねこ"))
        val sense = lookup.groups.single().senses.single()
        assertEquals("cat", sense.definition)
        // Only the partOfSpeech tag is kept; the non-POS tag is still ignored.
        assertEquals("n", sense.pos)
    }

    @Test
    fun `openDb creates the reading index without dropping the term table`() = runBlocking {
        val result = importZip(
            listOf(
                indexJson("IndexCheck"),
                "term_bank_1.json" to
                    """[["犬","いぬ","","",1,["dog"]]]""".toByteArray(),
            ),
        )
        assertTrue("result: $result", result is YomitanImportResult.Success)
        val lookup = YomitanDataStore.termSensesFor(ctx, "ja", "いぬ", setOf("いぬ"))
        assertEquals("dog", lookup.groups.single().senses.single().definition)

        val dbFile = File(YomitanDictionaryStore.rootDir(ctx), "yomitan.sqlite")
        SQLiteDatabase.openDatabase(dbFile.path, null, SQLiteDatabase.OPEN_READONLY).use { db ->
            db.rawQuery(
                "SELECT name FROM sqlite_master WHERE type = 'index' AND name = 'idx_term_reading'",
                null,
            ).use { c -> assertTrue("idx_term_reading missing", c.moveToFirst()) }
        }
    }

    @Test
    fun `CP932 media entry names import and resolve`() = runBlocking {
        val cp932 = Charset.forName("Shift_JIS")
        val png = byteArrayOf(0x89.toByte(), 0x50, 0x4E, 0x47)
        val index = (
            """{"title":"Cp932Media","format":3,"revision":"1",""" +
                """"sourceLanguage":"ja","targetLanguage":"en"}"""
            ).toByteArray(Charsets.UTF_8)
        val termBank =
            """[["絵","え","","",1,[{"type":"image","path":"画像.png"}],1,""]]""".toByteArray(Charsets.UTF_8)
        val result = importRawZip(
            listOf(
                "index.json".toByteArray(Charsets.UTF_8) to index,
                "term_bank_1.json".toByteArray(Charsets.UTF_8) to termBank,
                "画像.png".toByteArray(cp932) to png,
            ),
        )
        assertTrue("result: $result", result is YomitanImportResult.Success)
        val dict = (result as YomitanImportResult.Success).dictionary
        assertArrayEquals(png, YomitanDataStore.mediaBlob(ctx, "ja", dict.id, "画像.png"))

        val lookup = YomitanDataStore.termSensesFor(ctx, "ja", "絵", setOf("え"))
        val sense = lookup.groups.single().senses.single()
        assertNotNull(sense.scRowid)
    }
}
