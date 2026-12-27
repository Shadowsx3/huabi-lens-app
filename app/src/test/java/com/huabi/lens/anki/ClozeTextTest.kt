package com.huabi.lens.anki

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Pure JVM tests for [ClozeText]: single and multiple deletions, c1/c2/c3
 * numbering, overlapping and nested targets, repeats, hints, HTML escaping,
 * literal-brace neutralisation, CJK text and blank inputs.
 */
class ClozeTextTest {

    private fun target(s: String, hint: String? = null) = ClozeText.Target(s, hint)
    private fun build(
        sentence: String,
        vararg targets: ClozeText.Target,
        numbering: ClozeText.Numbering = ClozeText.Numbering.SEPARATE,
        startIndex: Int = 1,
    ) = ClozeText.build(
        sentence,
        targets.toList(),
        ClozeText.Options(numbering = numbering, startIndex = startIndex),
    )

    // ─── Basic single deletion ───────────────────────────────────────────

    @Test fun `single Japanese target becomes c1 with the rest untouched`() {
        val r = build("友達に聞いた", target("聞いた"))
        assertEquals("友達に{{c1::聞いた}}", r.text)
        assertEquals(1, r.cardCount)
        assertEquals(1, r.deletions)
        assertEquals(listOf("聞いた"), r.matched)
    }

    @Test fun `sentence equal to the target is entirely wrapped`() {
        assertEquals("{{c1::猫}}", build("猫", target("猫")).text)
    }

    @Test fun `punctuation around the target is preserved`() {
        val r = build("「猫」が好き。", target("猫"))
        assertEquals("「{{c1::猫}}」が好き。", r.text)
    }

    @Test fun `Chinese sentence gets the same cloze markup`() {
        val r = build("今天天气很好", target("天气"))
        assertEquals("今天{{c1::天气}}很好", r.text)
        assertEquals(1, r.cardCount)
    }

    // ─── Multiple deletions c1 c2 c3 ─────────────────────────────────────

    @Test fun `three targets become c1 c2 c3 in sentence order one card each`() {
        val r = build("私は猫と犬が好き", target("好き"), target("猫"), target("犬"))
        assertEquals("私は{{c1::猫}}と{{c2::犬}}が{{c3::好き}}", r.text)
        assertEquals(3, r.cardCount)
        assertEquals(3, r.deletions)
        assertEquals(listOf("猫", "犬", "好き"), r.matched)
    }

    @Test fun `numbering follows where targets appear not the order they were listed`() {
        val r = build("犬が猫を追う", target("猫"), target("犬"))
        assertEquals("{{c1::犬}}が{{c2::猫}}を追う", r.text)
        assertEquals(2, r.cardCount)
    }

    @Test fun `adjacent targets are numbered separately`() {
        val r = build("猫犬", target("猫"), target("犬"))
        assertEquals("{{c1::猫}}{{c2::犬}}", r.text)
        assertEquals(2, r.cardCount)
    }

    @Test fun `SAME numbering hides every target on one card`() {
        val r = build(
            "私は猫と犬が好き",
            target("猫"), target("犬"),
            numbering = ClozeText.Numbering.SAME,
        )
        assertEquals("私は{{c1::猫}}と{{c1::犬}}が好き", r.text)
        assertEquals(1, r.cardCount)
        assertEquals(2, r.deletions)
    }

    @Test fun `startIndex offsets the cloze numbers`() {
        val r = build("猫と犬", target("猫"), target("犬"), startIndex = 2)
        assertEquals("{{c2::猫}}と{{c3::犬}}", r.text)
        assertEquals(2, r.cardCount)
        assertEquals(listOf(2, 3), ClozeText.parseNumbers(r.text))
        assertEquals(4, ClozeText.nextIndex(r.text))
    }

    @Test fun `startIndex below one is clamped to one`() {
        val r = build("猫", target("猫"), startIndex = 0)
        assertEquals("{{c1::猫}}", r.text)
        val zero = ClozeText.wrapWord("猫", index = -3)
        assertEquals("{{c1::猫}}", zero)
    }

    // ─── Repeats of one target ───────────────────────────────────────────

    @Test fun `a repeated target shares one cloze number and makes one card`() {
        val r = build("猫と猫が遊ぶ", target("猫"))
        assertEquals("{{c1::猫}}と{{c1::猫}}が遊ぶ", r.text)
        assertEquals(1, r.cardCount)
        assertEquals(2, r.deletions)
        assertEquals(listOf("猫"), r.matched)
    }

    @Test fun `repeated target plus another target gives two cards`() {
        val r = build("猫と犬と猫", target("猫"), target("犬"))
        assertEquals("{{c1::猫}}と{{c2::犬}}と{{c1::猫}}", r.text)
        assertEquals(2, r.cardCount)
        assertEquals(3, r.deletions)
    }

    // ─── Overlap and nesting ─────────────────────────────────────────────

    @Test fun `nested shorter target inside a longer one is dropped`() {
        val r = build("日本語を勉強する", target("日本"), target("日本語"))
        assertEquals("{{c1::日本語}}を勉強する", r.text)
        assertEquals(1, r.deletions)
        assertEquals(listOf("日本語"), r.matched)
    }

    @Test fun `prefix overlap resolves to the longer target`() {
        val r = build("東京都に行く", target("京都"), target("東京都"))
        assertEquals("{{c1::東京都}}に行く", r.text)
        assertEquals(1, r.deletions)
    }

    @Test fun `overlapping targets that start at different positions keep the earlier longer match`() {
        // "abcd" and "cdef" overlap on "cd": the first accepted (abcd) wins,
        // and the overlapping cdef is dropped whole rather than half-wrapped.
        val r = build("abcdef", target("cdef"), target("abcd"))
        assertEquals("{{c1::abcd}}ef", r.text)
        assertEquals(1, r.cardCount)
    }

    @Test fun `same target listed twice is deduplicated and keeps the first hint`() {
        val r = build("猫", target("猫", "ねこ"), target("猫", "ねこじゃない"))
        assertEquals("{{c1::猫::ねこ}}", r.text)
        assertEquals(1, r.deletions)
    }

    @Test fun `target list order does not change hint selection for separate matches`() {
        val r = build("猫と犬", target("犬", "いぬ"), target("猫", "ねこ"))
        assertEquals("{{c1::猫::ねこ}}と{{c2::犬::いぬ}}", r.text)
        assertEquals(2, r.cardCount)
    }

    // ─── Hints ───────────────────────────────────────────────────────────

    @Test fun `target hint renders as reading after the second double colon`() {
        val r = build("友達に聞いた", target("聞いた", "きいた"))
        assertEquals("友達に{{c1::聞いた::きいた}}", r.text)
    }

    @Test fun `blank hint is omitted`() {
        val r = build("猫", target("猫", "   "))
        assertEquals("{{c1::猫}}", r.text)
    }

    @Test fun `hint is cleaned of newlines braces and double colons`() {
        val clean = ClozeText.sanitizeHint("ね こ\n{{x}}::y")
        // Both brace pairs are neutralised (a raw }} would close the outer
        // cloze markup early); :: becomes two colon entities.
        assertEquals("ね こ &#123;{x}&#125;&#58;&#58;y", clean)
        assertFalse(clean.contains("\n"))
        assertFalse(clean.contains("{{"))
        assertFalse(clean.contains("}}"))
    }

    @Test fun `hint with HTML characters is escaped`() {
        val r = build("猫", target("猫", "<b>ねこ</b>"))
        assertEquals("{{c1::猫::&lt;b&gt;ねこ&lt;/b&gt;}}", r.text)
    }

    @Test fun `wrapWord builds a hinted cloze at the requested index`() {
        assertEquals("{{c2::猫::ねこ}}", ClozeText.wrapWord("猫", hint = "ねこ", index = 2))
    }

    // ─── Escaping ────────────────────────────────────────────────────────

    @Test fun `literal HTML around and inside targets is escaped`() {
        val r = build("<b>猫</b> & \"犬\" 'x'", target("猫"), target("犬"))
        assertEquals(
            "&lt;b&gt;{{c1::猫}}&lt;/b&gt; &amp; &quot;{{c2::犬}}&quot; &#39;x&#39;",
            r.text,
        )
    }

    @Test fun `target containing ampersand and angle brackets is escaped in the body`() {
        val r = build("R&D <x>", target("R&D"))
        assertEquals("{{c1::R&amp;D}} &lt;x&gt;", r.text)
    }

    @Test fun `literal double braces in the source are neutralised`() {
        val r = build("a {{c1::b}} c", target("c"))
        assertEquals("a &#123;{c1::b}&#125; {{c1::c}}", r.text)
        assertEquals(1, r.cardCount)
    }

    @Test fun `pre-existing cloze spans in the source are not wrapped a second time`() {
        val r = build("既存 {{c1::猫}} と 犬", target("猫"), target("犬"))
        assertEquals("既存 &#123;{c1::猫}&#125; と {{c1::犬}}", r.text)
        assertEquals(1, r.deletions)
        assertEquals(listOf("犬"), r.matched)
    }

    @Test fun `target text with regex metacharacters matches literally`() {
        val r = build("a.b axb", target("a.b"))
        assertEquals("{{c1::a.b}} axb", r.text)
        assertEquals(1, r.deletions)
    }

    @Test fun `colon colon inside the target body is neutralised so the hint split stays intact`() {
        assertEquals("{{c1::a&#58;&#58;b}}", ClozeText.wrapWord("a::b"))
        assertEquals("{{c1::a&#58;&#58;b::hint}}", ClozeText.wrapWord("a::b", hint = "hint"))
    }

    @Test fun `line breaks in the sentence become br`() {
        val r = build("一行目\n二行目\r\n三行目", target("二行目"))
        assertEquals("一行目<br>{{c1::二行目}}<br>三行目", r.text)
    }

    @Test fun `escapeLiteral escapes markup and braces but leaves plain text alone`() {
        assertEquals("plain", ClozeText.escapeLiteral("plain"))
        assertEquals("a &lt; b &amp;&amp; c &gt; d", ClozeText.escapeLiteral("a < b && c > d"))
        assertEquals("&#123;{x}&#125;", ClozeText.escapeLiteral("{{x}}"))
        assertEquals("", ClozeText.escapeLiteral(""))
    }

    // ─── Empty, blank and unmatched input ────────────────────────────────

    @Test fun `empty sentence returns empty text and zero cards`() {
        val r = build("", target("猫"))
        assertEquals("", r.text)
        assertEquals(0, r.cardCount)
        assertEquals(0, r.deletions)
        assertTrue(r.matched.isEmpty())
    }

    @Test fun `blank sentence is returned escaped without deletions`() {
        val r = build("   ", target("猫"))
        assertEquals("   ", r.text)
        assertEquals(0, r.cardCount)
        assertEquals(0, r.deletions)
    }

    @Test fun `blank and empty targets are ignored`() {
        val r = build("猫", target(""), target("   "), target("猫"))
        assertEquals("{{c1::猫}}", r.text)
        assertEquals(1, r.deletions)
    }

    @Test fun `no targets leaves the sentence escaped and creates no card`() {
        val r = build("猫 < 犬", target("鳥"))
        assertEquals("猫 &lt; 犬", r.text)
        assertEquals(0, r.cardCount)
        assertEquals(0, r.deletions)
        assertTrue(r.matched.isEmpty())
        assertEquals("猫 &lt; 犬", build("猫 < 犬").text)
    }

    @Test fun `surrounding whitespace on a target is trimmed before matching`() {
        val r = build("猫が好き", target("  猫  "))
        assertEquals("{{c1::猫}}が好き", r.text)
    }

    @Test fun `wrapWord trims and returns empty for blank input`() {
        assertEquals("", ClozeText.wrapWord(""))
        assertEquals("", ClozeText.wrapWord("   "))
        assertEquals("{{c1::猫}}", ClozeText.wrapWord(" 猫 "))
    }

    @Test fun `wrapWord escapes markup and neutralises literal braces`() {
        assertEquals("{{c1::&lt;猫&gt;}}", ClozeText.wrapWord("<猫>"))
        assertEquals("{{c1::&#123;{x}&#125;}}", ClozeText.wrapWord("{{x}}"))
    }

    // ─── Inspection and stripping helpers ─────────────────────────────────

    @Test fun `parseNumbers reports distinct ascending cloze numbers`() {
        assertEquals(listOf(1, 3), ClozeText.parseNumbers("{{c1::a}} {{c3::b}} {{c1::c}}"))
        assertEquals(listOf(2, 7), ClozeText.parseNumbers("{{c7::x}} {{c2::y}}"))
        assertEquals(emptyList<Int>(), ClozeText.parseNumbers("plain"))
    }

    @Test fun `cardCount maxIndex nextIndex and hasCloze agree with the numbers`() {
        val text = "{{c1::猫}}と{{c2::犬}}と{{c1::猫}}"
        assertEquals(2, ClozeText.cardCount(text))
        assertEquals(2, ClozeText.maxIndex(text))
        assertEquals(3, ClozeText.nextIndex(text))
        assertTrue(ClozeText.hasCloze(text))

        assertEquals(0, ClozeText.cardCount("plain"))
        assertEquals(0, ClozeText.maxIndex("plain"))
        assertEquals(1, ClozeText.nextIndex("plain"))
        assertFalse(ClozeText.hasCloze("plain"))
    }

    @Test fun `stripCloze removes markers and hints while keeping answers`() {
        assertEquals("友達に聞いたが", ClozeText.stripCloze("友達に{{c1::聞いた::きく}}が"))
        assertEquals("猫と犬", ClozeText.stripCloze("{{c1::猫}}と{{c2::犬}}"))
        assertEquals("一行目\n二行目", ClozeText.stripCloze("一行目\n{{c1::二行目}}"))
        assertEquals("plain", ClozeText.stripCloze("plain"))
    }

    @Test fun `parseNumbers ignores zero and unparseable numbers`() {
        assertEquals(emptyList<Int>(), ClozeText.parseNumbers("{{c0::x}}"))
        assertEquals(emptyList<Int>(), ClozeText.parseNumbers("{{c::x}}"))
        assertEquals(listOf(2), ClozeText.parseNumbers("{{c2::x}}"))
    }
}
