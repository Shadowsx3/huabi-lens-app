package com.huabi.lens.yomitan

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.File
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.util.zip.CRC32
import java.util.zip.ZipFile

/**
 * Pure-JVM tests for the Yomitan format-compatibility helpers: BOM
 * tolerance, duplicate zip entry collapsing, media path normalisation and
 * pitch position decoding (integers, H/L patterns, numeric strings).
 */
class YomitanCompatTest {

    // ── PitchData ───────────────────────────────────────────────────────

    @Test
    fun `integer downsteps pass through`() {
        assertEquals(0, PitchData.downstepFromNumber(0.0))
        assertEquals(3, PitchData.downstepFromNumber(3.0))
        assertEquals(12, PitchData.downstepFromNumber(12.0))
    }

    @Test
    fun `non-integral negative and non-finite numbers are rejected`() {
        assertNull(PitchData.downstepFromNumber(-1.0))
        assertNull(PitchData.downstepFromNumber(1.5))
        assertNull(PitchData.downstepFromNumber(Double.NaN))
        assertNull(PitchData.downstepFromNumber(Double.POSITIVE_INFINITY))
    }

    @Test
    fun `H L patterns convert to the drop mora`() {
        // "HL": atamadaka 1 mora (+ suffix L) -> downstep 1.
        assertEquals(1, PitchData.downstepFromString("HL"))
        // "HHLL": 2-mora atamadaka -> downstep 2.
        assertEquals(2, PitchData.downstepFromString("HHLL"))
        // "LHLL": nakadaka with accent on mora 2.
        assertEquals(2, PitchData.downstepFromString("LHLL"))
        // "LHHL": odaka 3 mora (+ suffix L) -> downstep 3.
        assertEquals(3, PitchData.downstepFromString("LHHL"))
        // Heiban: no H->L drop at all -> 0.
        assertEquals(0, PitchData.downstepFromString("LHHH"))
        assertEquals(0, PitchData.downstepFromString("LHHHH"))
    }

    @Test
    fun `numeric strings are tolerated as downsteps`() {
        assertEquals(2, PitchData.downstepFromString("2"))
        assertEquals(0, PitchData.downstepFromString(" 0 "))
    }

    @Test
    fun `invalid pattern strings are rejected`() {
        assertNull(PitchData.downstepFromString(""))
        assertNull(PitchData.downstepFromString("   "))
        assertNull(PitchData.downstepFromString("abc"))
        assertNull(PitchData.downstepFromString("HXL"))
        assertNull(PitchData.downstepFromString("hl"))
        assertNull(PitchData.downstepFromString("123abc"))
    }

    // ── UTF-8 BOM tolerance ─────────────────────────────────────────────

    @Test
    fun `stripUtf8Bom removes only a leading BOM`() {
        assertEquals("[]", "\uFEFF[]".stripUtf8Bom())
        assertEquals("[]", "[]".stripUtf8Bom())
        assertEquals("[\uFEFF]", "[\uFEFF]".stripUtf8Bom())
    }

    @Test
    fun `skipUtf8Bom removes the three BOM bytes and keeps the JSON`() {
        val body = """[["猫","ねこ","","",1,["cat"]]]""".toByteArray(Charsets.UTF_8)
        val withBom = byteArrayOf(0xEF.toByte(), 0xBB.toByte(), 0xBF.toByte()) + body
        val stripped = ByteArrayInputStream(withBom).skipUtf8Bom().readBytes()
        assertArrayEquals(body, stripped)
    }

    @Test
    fun `skipUtf8Bom replays streams without a BOM byte for byte`() {
        val body = "[]".toByteArray(Charsets.UTF_8)
        assertArrayEquals(body, ByteArrayInputStream(body).skipUtf8Bom().readBytes())
        val one = byteArrayOf(0x7B)
        assertArrayEquals(one, ByteArrayInputStream(one).skipUtf8Bom().readBytes())
        val looksLikePrefix = byteArrayOf(0xEF.toByte(), 0xBB.toByte())
        assertArrayEquals(looksLikePrefix, ByteArrayInputStream(looksLikePrefix).skipUtf8Bom().readBytes())
    }

    @Test
    fun `bomStrippedJsonReader parses a BOM-prefixed bank`() {
        val json = "\uFEFF[[\"猫\",\"ねこ\",\"\",\"\",1,[\"cat\"]]]"
        val reader = bomStrippedJsonReader(ByteArrayInputStream(json.toByteArray(Charsets.UTF_8)))
        reader.use {
            it.beginArray()
            assertTrue(it.hasNext())
            it.beginArray()
            assertEquals("猫", it.nextString())
        }
    }

    // ── Media path normalisation ────────────────────────────────────────

    @Test
    fun `normalizeMediaPath strips dot-slash and leading slash prefixes`() {
        assertEquals("image/a.png", normalizeMediaPath("./image/a.png"))
        assertEquals("image/a.png", normalizeMediaPath("/image/a.png"))
        assertEquals("image/a.png", normalizeMediaPath("././image/a.png"))
        assertEquals("image/a.png", normalizeMediaPath("image/a.png"))
        assertEquals("a.png", normalizeMediaPath("a.png"))
        assertEquals("", normalizeMediaPath("/"))
    }

    // ── Duplicate zip entries ───────────────────────────────────────────

    @Test
    fun `uniqueFileEntries keeps the last entry of a duplicated name`() {
        val file = File.createTempFile("dup-entries", ".zip")
        try {
            writeStoredZip(
                file,
                listOf(
                    "index.json" to """{"title":"x"}""".toByteArray(),
                    "term_bank_1.json" to """[["old"]]""".toByteArray(),
                    "term_bank_1.json" to """[["new"]]""".toByteArray(),
                ),
            )
            ZipFile(file).use { zip ->
                val entries = zip.uniqueFileEntries()
                assertEquals(listOf("index.json", "term_bank_1.json"), entries.map { it.name })
                val content = zip.getInputStream(entries[1]).use { it.readBytes() }.toString(Charsets.UTF_8)
                assertEquals("""[["new"]]""", content)
                // Sanity: the archive really carries three entries, so the
                // duplicate was collapsed by uniqueFileEntries itself.
                var raw = 0
                val all = zip.entries()
                while (all.hasMoreElements()) { all.nextElement(); raw++ }
                assertEquals(3, raw)
            }
        } finally {
            file.delete()
        }
    }

    @Test
    fun `uniqueFileEntries drops directory entries`() {
        val file = File.createTempFile("dir-entries", ".zip")
        try {
            writeStoredZip(
                file,
                listOf(
                    "media/" to ByteArray(0),
                    "media/a.png" to byteArrayOf(1, 2, 3),
                ),
            )
            ZipFile(file).use { zip ->
                assertEquals(listOf("media/a.png"), zip.uniqueFileEntries().map { it.name })
            }
        } finally {
            file.delete()
        }
    }

    /** Int convenience for the zip writer's 16-bit fields. */
    private fun ByteBuffer.short(value: Int): ByteBuffer = putShort(value.toShort())

    /** Minimal stored-mode zip writer that allows duplicate entry names
     *  (java.util.zip.ZipOutputStream refuses them). */
    private fun writeStoredZip(file: File, entries: List<Pair<String, ByteArray>>) {
        val out = ByteArrayOutputStream()
        val central = ByteArrayOutputStream()
        val offsets = mutableListOf<Int>()
        for ((name, data) in entries) {
            val nameBytes = name.toByteArray(Charsets.UTF_8)
            val crc = CRC32().apply { update(data) }.value
            offsets += out.size()
            val local = ByteBuffer.allocate(30).order(ByteOrder.LITTLE_ENDIAN)
            local.putInt(0x04034b50)
            local.short(20)        // version needed
            local.short(0)         // flags
            local.short(0)         // method: stored
            local.short(0)         // mod time
            local.short(0)         // mod date
            local.putInt(crc.toInt())
            local.putInt(data.size)
            local.putInt(data.size)
            local.short(nameBytes.size)
            local.short(0)
            val localBytes = local.array()
            out.write(localBytes, 0, localBytes.size)
            out.write(nameBytes, 0, nameBytes.size)
            out.write(data, 0, data.size)
        }
        val centralStart = out.size()
        for ((i, pair) in entries.withIndex()) {
            val nameBytes = pair.first.toByteArray(Charsets.UTF_8)
            val data = pair.second
            val crc = CRC32().apply { update(data) }.value
            val cd = ByteBuffer.allocate(46).order(ByteOrder.LITTLE_ENDIAN)
            cd.putInt(0x02014b50)
            cd.short(20)           // version made by
            cd.short(20)           // version needed
            cd.short(0)            // flags
            cd.short(0)            // method stored
            cd.short(0)            // mod time
            cd.short(0)            // mod date
            cd.putInt(crc.toInt())
            cd.putInt(data.size)
            cd.putInt(data.size)
            cd.short(nameBytes.size)
            cd.short(0)            // extra len
            cd.short(0)            // comment len
            cd.short(0)            // disk number
            cd.short(0)            // internal attrs
            cd.putInt(0)              // external attrs
            cd.putInt(offsets[i])
            val cdBytes = cd.array()
            central.write(cdBytes, 0, cdBytes.size)
            central.write(nameBytes, 0, nameBytes.size)
        }
        val centralBytes = central.toByteArray()
        out.write(centralBytes, 0, centralBytes.size)
        val eocd = ByteBuffer.allocate(22).order(ByteOrder.LITTLE_ENDIAN)
        eocd.putInt(0x06054b50)
        eocd.short(0)
        eocd.short(0)
        eocd.short(entries.size)
        eocd.short(entries.size)
        eocd.putInt(centralBytes.size)
        eocd.putInt(centralStart)
        eocd.short(0)
        val eocdBytes = eocd.array()
        out.write(eocdBytes, 0, eocdBytes.size)
        file.writeBytes(out.toByteArray())
        // Guard: the bytes really are a readable zip.
        assertFalse(file.length() == 0L)
    }
}
