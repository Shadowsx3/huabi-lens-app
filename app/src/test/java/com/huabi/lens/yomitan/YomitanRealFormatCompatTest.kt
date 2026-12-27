package com.huabi.lens.yomitan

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
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

/**
 * End-to-end import + lookup tests (Robolectric, through the app's own
 * [YomitanDictionaryStore.import] and [YomitanDataStore] facade) for the
 * real-format compatibility fixes:
 *  - format-1 dictionaries (spread glossary / kanji meanings);
 *  - BOM-prefixed index.json and bank files;
 *  - H/L pitch patterns plus a malformed pitch row that must not fail the
 *    whole dictionary import;
 *  - Chinese frequency readings written in a different pinyin format;
 *  - image-only glossary entries retained for the styled renderer, with
 *    media under a "./"-prefixed archive path resolving normally.
 */
@RunWith(RobolectricTestRunner::class)
class YomitanRealFormatCompatTest {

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
        val zip = File.createTempFile("yomitan-compat", ".zip", ctx.cacheDir)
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

    @Test
    fun `format 1 dictionary imports terms and kanji`() = runBlocking {
        val result = importZip(
            listOf(
                indexJson("LegacyV1", format = 1),
                "term_bank_1.json" to
                    """[["猫","ねこ","n","",100,"cat","feline"]]""".toByteArray(),
                "kanji_bank_1.json" to
                    """[["猫","ビョウ","ねこ","joyo","cat","feline"]]""".toByteArray(),
            ),
        )
        assertTrue("import result: $result", result is YomitanImportResult.Success)
        val dict = (result as YomitanImportResult.Success).dictionary
        assertTrue(dict.categories.contains(YomitanCategory.TERMS))
        assertTrue(dict.categories.contains(YomitanCategory.KANJI))

        val lookup = YomitanDataStore.termSensesFor(ctx, "ja", "猫", setOf("ねこ"))
        assertEquals(1, lookup.groups.size)
        assertEquals("cat; feline", lookup.groups[0].senses[0].definition)

        val kanji = YomitanDataStore.kanjiFor(ctx, "ja", listOf('猫'))['猫']!!.single()
        assertEquals(listOf("cat", "feline"), kanji.meanings)
        assertEquals(listOf("ビョウ"), kanji.onReadings)
        assertEquals(listOf("ねこ"), kanji.kunReadings)
    }

    @Test
    fun `BOM-prefixed index and banks import and resolve`() = runBlocking {
        val bom = byteArrayOf(0xEF.toByte(), 0xBB.toByte(), 0xBF.toByte())
        fun withBom(text: String): ByteArray = bom + text.toByteArray(Charsets.UTF_8)
        val result = importZip(
            listOf(
                "index.json" to withBom(
                    """{"title":"BomDict","format":3,"revision":"1","sourceLanguage":"ja","targetLanguage":"en"}"""
                ),
                "term_bank_1.json" to withBom("""[["犬","いぬ","","",1,["dog"]]]"""),
            ),
        )
        assertTrue("import result: $result", result is YomitanImportResult.Success)
        val lookup = YomitanDataStore.termSensesFor(ctx, "ja", "犬", setOf("いぬ"))
        assertEquals(1, lookup.groups.size)
        assertEquals("dog", lookup.groups[0].senses[0].definition)
    }

    @Test
    fun `H L pitch patterns ingest and malformed pitch rows skip without failing import`() = runBlocking {
        val result = importZip(
            listOf(
                indexJson("PitchCompat"),
                "term_bank_1.json" to
                    """[["猫","ねこ","","",1,["cat"]]]""".toByteArray(),
                "term_meta_bank_1.json" to """
                    [
                      ["犬","pitch",42],
                      ["猫","ipa",{"reading":"ねこ","transcriptions":[{"ipa":"neko"}]}],
                      ["猫","pitch",{"reading":"ねこ","pitches":[{"position":"LHLL"},{"position":1}]}],
                      ["猫","pitch",{"reading":"ねこ","pitches":[{"position":"bogus"}]}]
                    ]
                """.trimIndent().toByteArray(),
            ),
        )
        assertTrue("import result: $result", result is YomitanImportResult.Success)
        val dict = (result as YomitanImportResult.Success).dictionary
        assertTrue(dict.categories.contains(YomitanCategory.PITCH_ACCENT))
        assertTrue(dict.categories.contains(YomitanCategory.PRONUNCIATION))

        val pitch = YomitanDataStore.pitchFor(ctx, "ja", listOf("猫" to "ねこ"))
        assertEquals(listOf(2, 1), pitch["猫" to "ねこ"])
    }

    @Test
    fun `Chinese frequency reading matches across pinyin formats`() = runBlocking {
        val result = importZip(
            listOf(
                indexJson("ZhFreq", sourceLanguage = "zh", targetLanguage = "en"),
                "term_meta_bank_1.json" to
                    """[["东西","freq",{"reading":"dong1 xi1","frequency":42}]]""".toByteArray(),
            ),
        )
        assertTrue("import result: $result", result is YomitanImportResult.Success)
        val dict = (result as YomitanImportResult.Success).dictionary
        assertTrue(dict.categories.contains(YomitanCategory.FREQUENCY))

        val tags = YomitanDataStore.frequencyFor(ctx, "zh", listOf("东西" to "dōng xī"))
        val tag = tags["东西" to "dōng xī"]!!.single()
        assertEquals("ZhFreq", tag.source)
        assertEquals("42", tag.display)
        assertEquals(42.0, tag.value!!, 0.0)
    }

    @Test
    fun `image-only glossary entries are retained and normalized media resolves`() = runBlocking {
        val png = byteArrayOf(0x89.toByte(), 0x50, 0x4E, 0x47)
        val result = importZip(
            listOf(
                indexJson("ImageOnly"),
                "./styles.css" to "/* image dict */".toByteArray(),
                "term_bank_1.json" to
                    """[["絵","え","","",1,[{"type":"image","path":"img/pic.png"}],1,""]]""".toByteArray(),
                "./img/pic.png" to png,
            ),
        )
        assertTrue("import result: $result", result is YomitanImportResult.Success)
        val dict = (result as YomitanImportResult.Success).dictionary

        assertTrue(YomitanDataStore.stylingFor(ctx, "ja").stylingActive)
        assertEquals("/* image dict */", YomitanDataStore.stylingFor(ctx, "ja").stylesByDict[dict.id])
        assertArrayEquals(png, YomitanDataStore.mediaBlob(ctx, "ja", dict.id, "img/pic.png"))

        val lookup = YomitanDataStore.termSensesFor(ctx, "ja", "絵", setOf("え"))
        assertEquals(1, lookup.groups.size)
        val sense = lookup.groups[0].senses.single()
        assertEquals("", sense.definition)
        val rowid = sense.scRowid
        assertNotNull(rowid)
        val structured = YomitanDataStore.structuredGlossaries(ctx, "ja", listOf(rowid!!))
        assertTrue(structured.getValue(rowid).contains("\"image\""))
        assertTrue(structured.getValue(rowid).contains("img/pic.png"))
    }
}
