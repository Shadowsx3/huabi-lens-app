package com.huabi.lens.ankiexport

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.security.MessageDigest
import java.time.ZoneId

/** Pure checks for the naming, HTML, id and media rules of the `.apkg` exporter. */
class AnkiExportFormatTest {

    // ── Deck and model names ─────────────────────────────────────────────

    @Test
    fun `deck names keep subdeck separators and collapse bad characters`() {
        assertEquals("Huabi Lens", AnkiExportFormat.sanitizeDeckName("Huabi Lens"))
        assertEquals("Japanese::Core 2000", AnkiExportFormat.sanitizeDeckName("  Japanese ::  Core 2000  "))
        assertEquals("A B C", AnkiExportFormat.sanitizeDeckName("A<B>/?*|\\\"C"))
        assertEquals("A::B", AnkiExportFormat.sanitizeDeckName("A:::B"))
        assertEquals("A::B C", AnkiExportFormat.sanitizeDeckName("A::<B>/?*|\\\"C"))
        assertEquals("Huabi Lens", AnkiExportFormat.sanitizeDeckName("   "))
        assertEquals("Huabi Lens", AnkiExportFormat.sanitizeDeckName(":: ::..::"))
        assertEquals("Line One Two", AnkiExportFormat.sanitizeDeckName("Line\nOne\u0000 Two"))
        // Trailing dots are not allowed in deck names by Anki / desktop file systems.
        assertEquals("Vocab", AnkiExportFormat.sanitizeDeckName("..Vocab..."))
    }

    @Test
    fun `very long deck names are shortened without dangling separators`() {
        val long = "Long Deck " + "x".repeat(300)
        val sanitized = AnkiExportFormat.sanitizeDeckName(long)
        assertTrue(sanitized.length <= AnkiExportFormat.MAX_DECK_NAME_LENGTH)
        assertTrue(sanitized.startsWith("Long Deck xxx"))
        assertFalse(sanitized.endsWith(" "))
        assertFalse(sanitized.endsWith(":"))
    }

    @Test
    fun `default deck name is canonicalised regardless of case`() {
        assertEquals("Default", AnkiExportFormat.sanitizeDeckName("default"))
        assertEquals("Default", AnkiExportFormat.sanitizeDeckName("  DeFaUlT  "))
        assertEquals("Default::Sub", AnkiExportFormat.sanitizeDeckName("Default::Sub"))
        assertEquals("Huabi Lens", AnkiExportFormat.sanitizeDeckName("::"))
    }

    @Test
    fun `numbered deck names suffix the last hierarchy component within the length limit`() {
        assertEquals("Study A (2)", AnkiExportFormat.numberedDeckName("Study A", 2))
        assertEquals("Parent::Child (3)", AnkiExportFormat.numberedDeckName("Parent::Child", 3))
        val long = "Parent::" + "c".repeat(AnkiExportFormat.MAX_DECK_NAME_LENGTH)
        val trimmed = AnkiExportFormat.sanitizeDeckName(long)
        val numbered = AnkiExportFormat.numberedDeckName(trimmed, 2)
        assertTrue(numbered.length <= AnkiExportFormat.MAX_DECK_NAME_LENGTH)
        assertTrue(numbered.startsWith("Parent::"))
        assertTrue(numbered.endsWith(" (2)"))
    }

    @Test
    fun `model names lose hierarchy separators and forbidden characters`() {
        assertEquals("Huabi Lens", AnkiExportFormat.sanitizeModelName("  Huabi  Lens "))
        assertEquals("Huabi Lens Reversed", AnkiExportFormat.sanitizeModelName("Huabi::Lens <Reversed>"))
        assertEquals("Huabi Lens", AnkiExportFormat.sanitizeModelName("   "))
    }

    @Test
    fun `suggested file name follows the Huabi-Lens pattern with an ISO date`() {
        val now = 1_700_000_000_000L // 2023-11-14T22:13:20Z
        val utc = ZoneId.of("UTC")
        assertEquals(
            "Huabi-Lens-2023-11-14.apkg",
            AnkiExportFormat.suggestedFileName("Huabi Lens", now, utc),
        )
        assertEquals(
            "Huabi-Lens-Japanese-N5-Vocab-2023-11-14.apkg",
            AnkiExportFormat.suggestedFileName("Japanese::N5 Vocab!", now, utc),
        )
        assertEquals(
            "Huabi-Lens-2023-11-14.apkg",
            AnkiExportFormat.suggestedFileName("   ", now, utc),
        )
        // Only letters and digits survive in the slug.
        assertFalse(AnkiExportFormat.suggestedFileName("a/b\\c:d?", now, utc).contains("/"))
        assertFalse(AnkiExportFormat.suggestedFileName("a/b\\c:d?", now, utc).contains(":"))
    }

    // ── Tags ─────────────────────────────────────────────────────────────

    @Test
    fun `tags drop whitespace and quotes and dedupe ignoring case`() {
        assertEquals("source::word_log", AnkiExportFormat.sanitizeTag(" source::word log "))
        assertEquals("say_hi", AnkiExportFormat.sanitizeTag("say \"hi\""))
        assertEquals("", AnkiExportFormat.sanitizeTag("   "))
        assertEquals("lang::ja", AnkiExportFormat.languageTag(" JA "))
        assertEquals("lang::und", AnkiExportFormat.languageTag(""))
        assertEquals("lang::zh-hant", AnkiExportFormat.languageTag("zh Hant!"))
        assertEquals(
            listOf("huabi-lens", "lang::ja", "source::word_log"),
            AnkiExportFormat.sanitizeTags(listOf("huabi-lens", "lang::ja", "HuaBi-Lens", "source::word log")),
        )
        assertEquals("", AnkiExportFormat.tagsColumn(emptyList()))
        assertEquals(" a b ", AnkiExportFormat.tagsColumn(listOf("a", "b", "A")))
    }

    // ── HTML fields ──────────────────────────────────────────────────────

    @Test
    fun `plain text fields escape HTML and turn newlines into br`() {
        assertEquals(
            "a &lt;b&gt; &amp; &quot;c&quot; &#39;d&#39;",
            AnkiExportFormat.renderField("a <b> & \"c\" 'd'", emptyMap()),
        )
        assertEquals("line one<br>line two<br>line three", AnkiExportFormat.renderField("line one\r\nline two\rline three", emptyMap()))
        assertEquals("no specials", AnkiExportFormat.renderField("no specials", emptyMap()))
    }

    @Test
    fun `media markers become real Anki markup with resolved file names`() {
        val names = mapOf(
            "cat pic.png" to "cat_pic.png",
            "meow 1.mp3" to "meow_1.mp3",
        )
        val rendered = AnkiExportFormat.renderField(
            "Look {{img:cat pic.png}} and {{sound:meow 1.mp3}} then [sound:meow 1.mp3]",
            names,
        )
        assertEquals(
            "Look <img src=\"cat_pic.png\"> and [sound:meow_1.mp3] then [sound:meow_1.mp3]",
            rendered,
        )
        // A literal sound reference to a name that is not bundled is left alone.
        assertEquals("[sound:other.mp3]", AnkiExportFormat.renderField("[sound:other.mp3]", names))
        // Unknown image markers still point at a sanitized, escaped name.
        assertEquals(
            "<img src=\"x_y.png\">",
            AnkiExportFormat.renderField("{{img:x y.png}}", emptyMap()),
        )
        // Marker text is never double-escaped and surrounding text still is.
        assertEquals(
            "&lt;b&gt;<img src=\"a.png\">&lt;/b&gt;",
            AnkiExportFormat.renderField("<b>{{img:a.png}}</b>", mapOf("a.png" to "a.png")),
        )
        // An empty marker is not a marker at all: it stays literal text.
        assertEquals("before {{img:}} after", AnkiExportFormat.renderField("before {{img:}} after", emptyMap()))
    }

    @Test
    fun `plain text for sort fields strips media markers and collapses whitespace`() {
        assertEquals("Listen now", AnkiExportFormat.plainText("  Listen\n  {{sound:a.mp3}} now [sound:b.mp3] "))
        assertEquals("word", AnkiExportFormat.plainText("word"))
        assertTrue(AnkiExportFormat.plainText("x".repeat(5000)).length <= AnkiExportFormat.MAX_SORT_TEXT_LENGTH)
    }

    // ── Cloze fields ─────────────────────────────────────────────────────

    @Test
    fun `cloze rendering preserves deletion markup and escapes surrounding text`() {
        assertEquals(
            "{{c1::東京}}は日本の首都です。",
            AnkiExportFormat.renderClozeField("{{c1::東京}}は日本の首都です。"),
        )
        assertEquals(
            "5 &lt; 10 &amp; {{c1::a&lt;b&gt;&amp;&quot;c&quot;}} {{c2::東京::hint &lt;x&gt;}}",
            AnkiExportFormat.renderClozeField("5 < 10 & {{c1::a<b>&\"c\"}} {{c2::東京::hint <x>}}"),
        )
        // Thai and CJK pass through untouched.
        assertEquals(
            "ฉัน{{c1::กิน}}ข้าว {{c2::東京::เมืองหลวง}}",
            AnkiExportFormat.renderClozeField("ฉัน{{c1::กิน}}ข้าว {{c2::東京::เมืองหลวง}}"),
        )
        // Line breaks in literal text become <br>.
        assertEquals(
            "a<br>b {{c1::c}}",
            AnkiExportFormat.renderClozeField("a\nb {{c1::c}}"),
        )
    }

    @Test
    fun `cloze rendering neutralises stray markers and invalid numbers safely`() {
        assertEquals(
            "a &#123;{not cloze}&#125; {{c1::x}}",
            AnkiExportFormat.renderClozeField("a {{not cloze}} {{c1::x}}"),
        )
        assertEquals(
            "&#123;{c0::x}&#125; {{c1::y}}",
            AnkiExportFormat.renderClozeField("{{c0::x}} {{c1::y}}"),
        )
        assertEquals(
            "{{c1::a::x&#58;&#58;y}}",
            AnkiExportFormat.renderClozeField("{{c1::a::x::y}}"),
        )
        assertEquals(
            "{{c1::a}}",
            AnkiExportFormat.renderClozeField("{{c1::a::   }}"),
        )
        assertEquals("", AnkiExportFormat.renderClozeField(""))
    }

    @Test
    fun `cloze numbers and ordinals follow Anki rules`() {
        val raw = "{{c1::a}} {{c2::b}} {{c1::c}} {{c0::z}} {{c501::q}} {{c500::last}}"
        assertEquals(listOf(1, 2, 500), AnkiExportFormat.clozeNumbers(raw))
        assertEquals(listOf(0, 1, 499), AnkiExportFormat.clozeCardOrds(raw))
        assertTrue(AnkiExportFormat.hasClozeDeletion(raw))
        assertFalse(AnkiExportFormat.hasClozeDeletion("plain {{c0::only}} {{c999::nope}}"))
        assertTrue(AnkiExportFormat.clozeNumbers("no markup").isEmpty())
        assertEquals(
            "The moon orbits Earth.",
            AnkiExportFormat.clozeStrippedText("The {{c1::moon::🌛}} orbits {{c2::Earth::this hint has \"::\" in it}}."),
        )
    }

    // ── Media names ──────────────────────────────────────────────────────

    @Test
    fun `media file names are sanitized and bounded`() {
        assertEquals("cat.png", AnkiExportFormat.sanitizeMediaFileName("cat.png"))
        assertEquals("my_file.png", AnkiExportFormat.sanitizeMediaFileName("../evil path/my file.png"))
        assertEquals("a_b_c_.mp3", AnkiExportFormat.sanitizeMediaFileName("a:b*c?.mp3"))
        assertEquals("media", AnkiExportFormat.sanitizeMediaFileName("   "))
        assertEquals("fallback_1", AnkiExportFormat.sanitizeMediaFileName("...", "fallback_1"))
        val longName = AnkiExportFormat.sanitizeMediaFileName("x".repeat(300) + ".mp3")
        assertTrue(longName.length <= AnkiExportFormat.MAX_MEDIA_NAME_LENGTH)
        assertTrue(longName.endsWith(".mp3"))
    }

    @Test
    fun `media plan dedupes identical files and renames name collisions`() {
        val a = byteArrayOf(1, 2, 3)
        val b = byteArrayOf(4, 5, 6)
        val plan = planMedia(
            listOf(
                AnkiExportMedia("cat.png", a),
                AnkiExportMedia("cat.png", a), // exact duplicate
                AnkiExportMedia("cat.png", b), // same name, different bytes
                AnkiExportMedia("folder/other.png", b), // same bytes, other name
                AnkiExportMedia("dir/my file?.png", b),
            ),
        )
        assertEquals(listOf("cat.png", "cat-2.png", "other.png", "my_file_.png"), plan.files.map { it.name })
        assertEquals(a.toList(), plan.files[0].bytes.toList())
        assertEquals(b.toList(), plan.files[1].bytes.toList())
        assertEquals("cat.png", plan.namesByOriginal["cat.png"])
        assertEquals("cat-2.png", plan.namesByOriginal["cat-2.png"] ?: plan.files[1].name)
        assertEquals("other.png", plan.namesByOriginal["folder/other.png"])
        assertEquals("my_file_.png", plan.namesByOriginal["dir/my file?.png"])
    }

    // ── Ids, GUIDs, checksums ────────────────────────────────────────────

    @Test
    fun `field checksum matches the first 8 hex digits of SHA-1`() {
        val text = "食べる"
        val digest = MessageDigest.getInstance("SHA-1").digest(text.toByteArray(Charsets.UTF_8))
        val expected = digest.take(4).joinToString("") { "%02x".format(it) }.toLong(16)
        assertEquals(expected, AnkiExportFormat.fieldChecksum(text))
        assertTrue(AnkiExportFormat.fieldChecksum("") in 0..0xFFFFFFFFL)
        assertTrue(AnkiExportFormat.fieldChecksum("猫") in 0..0xFFFFFFFFL)
        assertNotEquals(AnkiExportFormat.fieldChecksum("a"), AnkiExportFormat.fieldChecksum("b"))
    }

    @Test
    fun `guids are deterministic base91 strings that differ by seed and attempt`() {
        val alphabet = "abcdefghijklmnopqrstuvwxyzABCDEFGHIJKLMNOPQRSTUVWXYZ0123456789!#\$%&()*+,-./:;<=>?@[]^_`{|}~"
        val guids = HashSet<String>()
        for (i in 0 until 500) {
            val guid = AnkiExportFormat.guidFor("ja\u0000word-$i")
            assertTrue("length ${guid.length}", guid.length in 1..10)
            assertTrue("chars of $guid", guid.all { it in alphabet })
            assertTrue("unique $guid", guids.add(guid))
        }
        assertEquals(AnkiExportFormat.guidFor("同じ"), AnkiExportFormat.guidFor("同じ"))
        assertNotEquals(AnkiExportFormat.guidFor("同じ", 0), AnkiExportFormat.guidFor("同じ", 1))
        assertNotEquals(AnkiExportFormat.guidFor("a"), AnkiExportFormat.guidFor("b"))
    }

    @Test
    fun `stable ids stay in a positive JSON-safe range and depend on namespace`() {
        val a = AnkiExportFormat.stableId("deck", "Huabi Lens")
        val b = AnkiExportFormat.stableId("deck", "Huabi Lens")
        val c = AnkiExportFormat.stableId("model", "Huabi Lens")
        val d = AnkiExportFormat.stableId("deck", "Other")
        assertEquals(a, b)
        assertNotEquals(a, c)
        assertNotEquals(a, d)
        for (id in listOf(a, c, d)) {
            assertTrue(id >= 1_600_000_000_000L)
            assertTrue(id < 2_600_000_000_000L)
            assertTrue(id < (1L shl 53))
            assertNotEquals(1L, id)
        }
    }
}
