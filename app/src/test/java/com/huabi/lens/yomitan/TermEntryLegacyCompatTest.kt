package com.huabi.lens.yomitan

import com.google.gson.stream.JsonReader
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Test
import java.io.StringReader

/**
 * Parser compatibility tests for legacy format-1 term/kanji banks and the
 * defensive shapes real-world banks carry beyond the v3 schema:
 *  - format-1 term entries spread their glossary strings after the score;
 *  - format-1 kanji entries spread their meanings after the tags;
 *  - a v3-like entry with a bare string glossary still yields a definition;
 *  - kanji reading fields may arrive as arrays instead of space strings.
 */
class TermEntryLegacyCompatTest {

    private fun parseTerm(json: String, legacyV1: Boolean = false): TermEntry.Parsed? {
        val reader = JsonReader(StringReader("[$json, \"sentinel\"]"))
        reader.beginArray()
        val parsed = TermEntry.parse(reader, legacyV1)
        assertEquals("parser must consume exactly the entry", "sentinel", reader.nextString())
        reader.endArray()
        return parsed
    }

    private fun parseKanji(json: String, legacyV1: Boolean = false): KanjiBankEntry.Parsed? {
        val reader = JsonReader(StringReader("[$json, \"sentinel\"]"))
        reader.beginArray()
        val parsed = KanjiBankEntry.parse(reader, legacyV1)
        assertEquals("parser must consume exactly the entry", "sentinel", reader.nextString())
        reader.endArray()
        return parsed
    }

    // ── Format-1 term banks ─────────────────────────────────────────────

    @Test
    fun `v1 term entry spreads glossary strings after the score`() {
        // Yomitan's v1 schema: [term, reading, defTags, rules, score, gloss, ...]
        val parsed = parseTerm(
            """["猫","ねこ","n","",100,"cat","feline"]""",
            legacyV1 = true,
        )!!
        assertEquals("猫", parsed.term)
        assertEquals("ねこ", parsed.reading)
        assertEquals("n", parsed.defTags)
        assertEquals(100.0, parsed.score, 0.0)
        assertEquals(listOf("cat", "feline"), parsed.defs)
        assertNull(parsed.scJson)
    }

    @Test
    fun `v1 term entry with no glossary yields empty defs`() {
        val parsed = parseTerm("""["猫","ねこ","","",1]""", legacyV1 = true)!!
        assertEquals("猫", parsed.term)
        assertEquals(emptyList<String>(), parsed.defs)
    }

    @Test
    fun `v1 term entry ignores non-string trailing items`() {
        val parsed = parseTerm(
            """["猫","ねこ","","",1,"cat",null,{"unexpected":true},"feline"]""",
            legacyV1 = true,
        )!!
        assertEquals(listOf("cat", "feline"), parsed.defs)
    }

    @Test
    fun `v3 entry read with legacy flag does not mistake the glossary array for strings`() {
        // Not a format to expect from a real v1 dictionary, but the parser
        // must stay consume-exact and non-crashing either way.
        val parsed = parseTerm(
            """["猫","ねこ","","",1,["cat"],1,""]""",
            legacyV1 = true,
        )!!
        assertEquals("猫", parsed.term)
        assertEquals(emptyList<String>(), parsed.defs)
    }

    // ── v3 defensive shapes ─────────────────────────────────────────────

    @Test
    fun `bare string glossary still yields a definition`() {
        val parsed = parseTerm("""["猫","ねこ","","",1,"cat"]""")!!
        assertEquals(listOf("cat"), parsed.defs)
        assertNull(parsed.scJson)
    }

    @Test
    fun `blank string glossary yields no definition`() {
        val parsed = parseTerm("""["猫","ねこ","","",1,"   "]""")!!
        assertEquals(emptyList<String>(), parsed.defs)
    }

    // ── Format-1 kanji banks ────────────────────────────────────────────

    @Test
    fun `v1 kanji entry spreads meanings after the tags`() {
        // Yomitan's v1 schema: [character, onyomi, kunyomi, tags, meaning, ...]
        val parsed = parseKanji(
            """["猫","ビョウ","ねこ","joyo","cat","feline"]""",
            legacyV1 = true,
        )!!
        assertEquals("猫", parsed.character)
        assertEquals("ビョウ", parsed.onyomi)
        assertEquals("ねこ", parsed.kunyomi)
        assertEquals(listOf("cat", "feline"), parsed.meanings)
        assertNull(parsed.freq)
    }

    @Test
    fun `v1 kanji entry without meanings parses empty`() {
        val parsed = parseKanji("""["猫","ビョウ","ねこ","tag"]""", legacyV1 = true)!!
        assertEquals(emptyList<String>(), parsed.meanings)
    }

    // ── Kanji reading arrays ────────────────────────────────────────────

    @Test
    fun `array-valued kanji readings join into the space-separated form`() {
        val parsed = parseKanji(
            """["水",["スイ","ズイ"],["みず"],"",["water"],{}]""",
        )!!
        assertEquals("スイ ズイ", parsed.onyomi)
        assertEquals("みず", parsed.kunyomi)
        assertEquals(listOf("water"), parsed.meanings)
        assertEquals("スイ ズイ".split(' '), KanjiData.splitReadings(parsed.onyomi))
    }

    @Test
    fun `array-valued kanji readings still align the stats object`() {
        val parsed = parseKanji(
            """["水",["スイ"],"","",["water"],{"freq":"223"}]""",
        )!!
        assertNotNull(parsed.freq)
        assertEquals("223", parsed.freq!!.display)
    }
}
