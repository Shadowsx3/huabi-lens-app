package com.huabi.lens.language

import org.junit.Assert.assertEquals
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * [furiganaPartsFor], [repairFurigana] and the hint projection's guards.
 * These pin the lossless kana-anchored alignment that replaces the lossy
 * Deinflector.splitFurigana output at annotation boundaries: the reading must
 * reconstruct exactly, repeated okurigana kana must not be swallowed, and
 * unalignable mixed spans fall back to one exact whole-span ruby.
 */
class JapaneseFuriganaAlignmentTest {

    private fun parts(surface: String, reading: String): List<Pair<String, String?>> =
        furiganaPartsFor(surface, reading).map { it.text to it.reading }

    private fun assertReconstructs(surface: String, reading: String) {
        val out = furiganaPartsFor(surface, reading)
        assertEquals("parts must tile the surface", surface, out.joinToString("") { it.text })
        assertEquals(
            "parts must reconstruct the reading",
            reading,
            out.joinToString("") { it.reading ?: it.text },
        )
        assertTrue("no ruby on kana-only parts", out.all { it.reading == null || it.text.any(::isKanjiForTest) })
    }

    private fun isKanjiForTest(c: Char): Boolean =
        c.code in 0x4E00..0x9FFF || c.code in 0x3400..0x4DBF || c.code in 0xF900..0xFAFF

    @Test
    fun `repeated okurigana kana is not dropped`() {
        assertEquals(
            listOf("可愛" to "かわい", "い" to null),
            parts("可愛い", "かわいい"),
        )
        assertReconstructs("可愛い", "かわいい")
        assertReconstructs("可愛かった", "かわいかった")
        assertReconstructs("可愛くない", "かわいくない")
    }

    @Test
    fun `okurigana anchors kanji runs correctly`() {
        assertEquals(listOf("聞" to "き", "い" to null, "た" to null), parts("聞いた", "きいた"))
        assertEquals(listOf("行" to "い", "っ" to null, "た" to null), parts("行った", "いった"))
        assertEquals(listOf("多" to "おお", "い" to null), parts("多い", "おおい"))
        assertEquals(listOf("通" to "とお", "る" to null), parts("通る", "とおる"))
        assertEquals(listOf("食" to "た", "べ" to null, "た" to null), parts("食べた", "たべた"))
        assertEquals(listOf("大人" to "おとな"), parts("大人", "おとな"))
        assertEquals(listOf("今日" to "きょう"), parts("今日", "きょう"))
        assertEquals(listOf("氷" to "こおり"), parts("氷", "こおり"))
    }

    @Test
    fun `internal kana and leading okurigana split at shared boundaries`() {
        assertEquals(
            listOf("取" to "と", "り" to null, "出" to "だ", "す" to null),
            parts("取り出す", "とりだす"),
        )
        assertEquals(
            listOf("お" to null, "父" to "とう", "さ" to null, "ん" to null),
            parts("お父さん", "おとうさん"),
        )
        assertReconstructs("取り出す", "とりだす")
        assertReconstructs("お父さん", "おとうさん")
        assertReconstructs("申し上げる", "もうしあげる")
    }

    @Test
    fun `all-kanji compounds stay one part and kana surfaces stay plain`() {
        assertEquals(listOf("日本" to "にほん"), parts("日本", "にほん"))
        assertEquals(listOf("学校" to "ガッコウ"), parts("学校", "ガッコウ"))
        assertEquals(listOf("カタカナ" to null), parts("カタカナ", "かたかな"))
        assertEquals(listOf("学校" to null), parts("学校", ""))
    }

    @Test
    fun `unalignable spans fall back to one exact whole-span part`() {
        assertEquals(listOf("時々" to "ときどき"), parts("時々", "ときどき"))
        assertEquals(listOf("第1回" to "だいいっかい"), parts("第1回", "だいいっかい"))
        assertEquals(listOf("二十歳" to "はたち"), parts("二十歳", "はたち"))
        // A shorter but alignable reading still anchors on the okurigana.
        assertEquals(listOf("可愛" to "かわ", "い" to null), parts("可愛い", "かわい"))
        // A reading that cannot reconstruct the surface at all falls back whole.
        assertEquals(listOf("可愛い" to "かわ"), parts("可愛い", "かわ"))
    }

    private fun span(
        start: Int,
        surface: String,
        reading: String?,
        ruby: List<Pair<String, String?>>,
    ) = AnnotatedSpan(
        start = start, end = start + surface.length, surface = surface,
        reading = reading,
        furigana = ruby.map { ReadingPart(it.first, it.second) },
    )

    @Test
    fun `repair fixes a lossy or mis-tiled span and leaves good spans alone`() {
        val lossy = span(0, "可愛い", "かわいい", listOf("可愛" to "かわ", "い" to null))
        val good = span(3, "聞いた", "きいた", listOf("聞" to "き", "い" to null, "た" to null))
        val kana = span(6, "ぴあの", "ぴあの", listOf("ぴあの" to null))
        val ann = SentenceAnnotation(
            text = "可愛い聞いたぴあの", lang = SourceLangId.JA, importGeneration = 0,
            spans = listOf(lossy, good, kana),
        )
        val fixed = ann.repairFurigana()
        assertEquals(
            listOf("可愛" to "かわい", "い" to null),
            fixed.spans[0].furigana.map { it.text to it.reading },
        )
        assertEquals("かわいい", fixed.spans[0].reading)
        assertSame("already-consistent span is not copied", good, fixed.spans[1])
        assertSame("kana-only span is not touched", kana, fixed.spans[2])
    }

    @Test
    fun `a consistent annotation is returned as the same instance`() {
        val good = span(0, "聞いた", "きいた", listOf("聞" to "き", "い" to null, "た" to null))
        val ann = SentenceAnnotation("聞いた", SourceLangId.JA, 0, listOf(good))
        assertSame(ann, ann.repairFurigana())
    }

    @Test
    fun `mis-tiled parts and ruby on kana are repaired`() {
        val misTiled = span(
            0, "取り出す", "とりだす",
            listOf("取" to "と", "り出" to "りだ", "す" to null),
        )
        val rubyOnKana = span(0, "お父さん", "おとうさん", listOf("お" to "お", "父" to "とう", "さ" to null, "ん" to null))
        val ann = SentenceAnnotation("取り出す", SourceLangId.JA, 0, listOf(misTiled))
        assertEquals(
            listOf("取" to "と", "り" to null, "出" to "だ", "す" to null),
            ann.repairFurigana().spans.single().furigana.map { it.text to it.reading },
        )
        val ann2 = SentenceAnnotation("お父さん", SourceLangId.JA, 0, listOf(rubyOnKana))
        assertEquals(
            listOf("お" to null, "父" to "とう", "さ" to null, "ん" to null),
            ann2.repairFurigana().spans.single().furigana.map { it.text to it.reading },
        )
    }

    @Test
    fun `hint projection skips empty parts and keeps offsets aligned`() {
        val ann = SentenceAnnotation(
            text = "可愛い", lang = SourceLangId.JA, importGeneration = 0,
            spans = listOf(
                AnnotatedSpan(
                    start = 0, end = 3, surface = "可愛い", reading = "かわいい",
                    furigana = listOf(ReadingPart("", "x"), ReadingPart("可愛", "かわい"), ReadingPart("い", null)),
                ),
            ),
        )
        assertEquals(listOf(HintTextAnnotation(0, 2, "かわい")), ann.hintAnnotations())
    }
}
