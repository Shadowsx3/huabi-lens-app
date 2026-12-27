package com.huabi.lens.ui

import com.huabi.lens.language.HintTextAnnotation
import com.huabi.lens.language.HintTextKind
import com.huabi.lens.language.SourceLangId
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Pins the pure hover-magnifier reading logic in [HoverFurigana]:
 *  - the zoom projection mirrors `MagnifierLens.LensView.drawZoom` exactly
 *    (integer truncation, clamping, card mapping);
 *  - readings are culled to the visible source slice and clipped to the card;
 *  - only kanji (Japanese furigana) or hanzi (Chinese pinyin) get readings;
 *    kana, katakana, Latin and base-equal readings are dropped and katakana
 *    readings normalize to hiragana;
 *  - placement matches the live overlay's furigana bands (above horizontal
 *    glyphs, right of vertical columns, rotated for slanted lines), with
 *    collision merging;
 *  - the annotation cache is a bounded LRU keyed by language + text;
 *  - the pref gate and palette choice behave.
 */
class HoverFuriganaTest {

    private fun assertRect(expected: Float, actual: Float, msg: String = "") =
        assertEquals(msg, expected, actual, 0.001f)

    // ── Projection (mirrors drawZoom) ────────────────────────────────────

    @Test fun `lens projection mirrors drawZoom window and maps source to card`() {
        // card 400x300, zoom 2 -> src 200x150 centered on (100,100).
        val p = HoverFurigana.lensProjection(
            cardW = 400, cardH = 300, zoom = 2f,
            sourceX = 100f, sourceY = 100f, boundsW = 1000, boundsH = 1000,
        )
        assertEquals(0, p.srcLeft)
        assertEquals(25, p.srcTop)
        assertEquals(200, p.srcW)
        assertEquals(150, p.srcH)
        assertEquals(2f, p.scaleX, 0.0001f)
        assertEquals(2f, p.scaleY, 0.0001f)
        // Visible slice, clamped to the bitmap: y 25..175.
        assertEquals(0f, p.visible.left, 0f)
        assertEquals(25f, p.visible.top, 0f)
        assertEquals(200f, p.visible.right, 0f)
        assertEquals(175f, p.visible.bottom, 0f)
        // Center maps to the card center; the slice corners to the card corners.
        assertRect(200f, p.projectX(100f))
        assertRect(150f, p.projectY(100f))
        assertRect(0f, p.projectX(0f))
        assertRect(0f, p.projectY(25f))
        assertRect(400f, p.projectX(200f))
        assertRect(300f, p.projectY(175f))
    }

    @Test fun `projection clamps to the bitmap near a screen edge`() {
        // Center near top-left: srcLeft = 10-100 = -90, srcTop = 10-75 = -65.
        val p = HoverFurigana.lensProjection(
            cardW = 400, cardH = 300, zoom = 2f,
            sourceX = 10f, sourceY = 10f, boundsW = 1000, boundsH = 1000,
        )
        assertEquals(-90, p.srcLeft)
        assertEquals(-65, p.srcTop)
        assertEquals(0f, p.visible.left, 0f)
        assertEquals(0f, p.visible.top, 0f)
        assertEquals(110f, p.visible.right, 0f)
        assertEquals(85f, p.visible.bottom, 0f)
        // Source (0,0) lands at 400*90/200=180, 300*65/150=130 inside the card.
        assertRect(180f, p.projectX(0f))
        assertRect(130f, p.projectY(0f))
        assertRect(400f, p.projectX(110f))
        assertRect(300f, p.projectY(85f))
    }

    @Test fun `no visible readings when the zoom center is off the bitmap`() {
        val p = HoverFurigana.lensProjection(
            cardW = 400, cardH = 300, zoom = 2f,
            sourceX = -500f, sourceY = 500f, boundsW = 1000, boundsH = 1000,
        )
        assertTrue(p.visible.isEmpty)
        val reading = HoverFurigana.HoverReading("た", -100f, 10f, 20f, 30f)
        assertTrue(HoverFurigana.projectReadings(listOf(reading), p).isEmpty())
    }

    // ── Visible culling / card clipping ──────────────────────────────────

    @Test fun `projectReadings culls bands outside the visible slice and clips to the card`() {
        val p = HoverFurigana.lensProjection(
            cardW = 400, cardH = 300, zoom = 2f,
            sourceX = 10f, sourceY = 10f, boundsW = 1000, boundsH = 1000,
        )
        // Visible source slice is (0,0)-(110,85).
        val inside = HoverFurigana.HoverReading("た", 10f, 10f, 50f, 20f)
        val offLeft = HoverFurigana.HoverReading("た", -150f, 0f, -120f, 20f)
        val offBelow = HoverFurigana.HoverReading("た", 10f, 90f, 50f, 100f)
        // Partly past the right edge of the bitmap: source right 110 hits the card's right edge.
        val clipped = HoverFurigana.HoverReading("た", 100f, 70f, 130f, 82f)

        val out = HoverFurigana.projectReadings(listOf(inside, offLeft, offBelow, clipped), p)
        assertEquals(listOf("た", "た"), out.map { it.reading.text })
        // inside: x 10..50 -> 400*(10+90)/200..400*(50+90)/200 = 200..280;
        // y 10..20 -> 300*(10+65)/150..300*(20+65)/150 = 150..170.
        val first = out[0]
        assertRect(200f, first.dst.left)
        assertRect(280f, first.dst.right)
        assertRect(150f, first.dst.top)
        assertRect(170f, first.dst.bottom)
        assertRect(280f, first.visible.right)
        // Reading text size follows the 0.7 ratio of the magnified band height.
        assertRect(0.7f * 20f, first.textSizePx)

        // clipped: x 100..130 -> 380..440, so only 380..400 is on the card.
        val second = out[1]
        assertRect(380f, second.dst.left)
        assertRect(440f, second.dst.right)
        assertRect(380f, second.visible.left)
        assertRect(400f, second.visible.right)
        assertEquals(HoverFurigana.lensProjection(
            cardW = 400, cardH = 300, zoom = 2f,
            sourceX = 10f, sourceY = 10f, boundsW = 1000, boundsH = 1000,
        ), p)
    }

    @Test fun `reading completely off the card after clamping is dropped`() {
        // Visible source slice x 0..110 maps to card x 180..400; a band at
        // source x 0..5 maps to 180..190, visible. A band is never off-card
        // while intersecting the visible slice, so the card cull guards the
        // degenerate empty slice instead.
        val p = HoverFurigana.lensProjection(
            cardW = 400, cardH = 300, zoom = 2f,
            sourceX = 10f, sourceY = 10f, boundsW = 1000, boundsH = 1000,
        )
        val degenerate = p.copy(visible = HoverFurigana.FloatRect(0f, 0f, 0f, 0f))
        val reading = HoverFurigana.HoverReading("た", 0f, 0f, 20f, 10f)
        assertTrue(HoverFurigana.projectReadings(listOf(reading), degenerate).isEmpty())
    }

    // ── Filtering: only kanji / hanzi get readings ───────────────────────

    @Test fun `furigana hints drop kana katakana and latin bases and normalize readings`() {
        val text = "食べるカタカナABC"
        val annotations = listOf(
            HintTextAnnotation(0, 1, "タ"),   // 食 -> た (katakana reading normalized)
            HintTextAnnotation(1, 2, "べ"),   // べ is kana -> dropped
            HintTextAnnotation(2, 3, "る"),   // る is kana -> dropped
            HintTextAnnotation(3, 7, "かたかな"), // katakana base -> dropped
            HintTextAnnotation(7, 10, "えーびーしー"), // Latin base -> dropped
            HintTextAnnotation(0, 3, "食べる"), // reading equal to base -> dropped
            HintTextAnnotation(-1, 1, "た"),  // bad range -> dropped
            HintTextAnnotation(9, 50, "x"),   // clipped out of range and Latin -> dropped
        )
        val clean = HoverFurigana.normalizeHints(text, annotations, HintTextKind.FURIGANA)
        assertEquals(1, clean.size)
        assertEquals(0, clean[0].baseStart)
        assertEquals(1, clean[0].baseEnd)
        assertEquals("た", clean[0].hintText)
    }

    @Test fun `furigana hint over a multi-kanji word clips to the text and keeps the reading`() {
        val clean = HoverFurigana.normalizeHints(
            "今日",
            listOf(HintTextAnnotation(0, 5, "きょう")),
            HintTextKind.FURIGANA,
        )
        assertEquals(1, clean.size)
        assertEquals(0, clean[0].baseStart)
        assertEquals(2, clean[0].baseEnd)
        assertEquals("きょう", clean[0].hintText)
        assertTrue(HoverFurigana.normalizeHints("今日", listOf(HintTextAnnotation(0, 2, "きょう")), HintTextKind.NONE).isEmpty())
    }

    @Test fun `pinyin hints keep hanzi bases trim readings and skip kana and latin`() {
        val text = "汉字のABC"
        val annotations = listOf(
            HintTextAnnotation(0, 1, " hàn "),
            HintTextAnnotation(1, 2, "zì"),
            HintTextAnnotation(2, 3, "no"),     // kana base -> dropped
            HintTextAnnotation(3, 4, "no"),     // kana base -> dropped
            HintTextAnnotation(6, 7, "A"),      // latin base -> dropped
            HintTextAnnotation(0, 1, "汉"),     // equal to base -> dropped
            HintTextAnnotation(1, 2, "   "),    // blank -> dropped
        )
        val clean = HoverFurigana.normalizeHints(text, annotations, HintTextKind.PINYIN)
        assertEquals(listOf("hàn", "zì"), clean.map { it.hintText })
        assertEquals(listOf(0, 1), clean.map { it.baseStart })
        assertTrue(HoverFurigana.normalizeHints("", listOf(HintTextAnnotation(0, 1, "hàn")), HintTextKind.PINYIN).isEmpty())
    }

    @Test fun `pref gate skips disabled non-hint pure-kana and blank lines`() {
        assertTrue(HoverFurigana.wantsHoverReadings(true, SourceLangId.JA, "食べる"))
        assertTrue(HoverFurigana.wantsHoverReadings(true, SourceLangId.ZH, "汉字"))
        assertFalse("pref off", HoverFurigana.wantsHoverReadings(false, SourceLangId.JA, "食べる"))
        assertFalse("pure kana", HoverFurigana.wantsHoverReadings(true, SourceLangId.JA, "たべる"))
        assertFalse("katakana", HoverFurigana.wantsHoverReadings(true, SourceLangId.JA, "カタカナ"))
        assertFalse("latin", HoverFurigana.wantsHoverReadings(true, SourceLangId.JA, "ABC"))
        assertFalse("language without hint", HoverFurigana.wantsHoverReadings(true, SourceLangId.EN, "eat"))
        assertFalse("blank", HoverFurigana.wantsHoverReadings(true, SourceLangId.JA, "  "))
    }

    // ── Placement ────────────────────────────────────────────────────────

    @Test fun `horizontal placement puts furigana above the symbol cells`() {
        val symbols = listOf(
            HoverFurigana.SourceSymbol(0, 100f, 50f, 130f, 80f),
            HoverFurigana.SourceSymbol(1, 132f, 50f, 160f, 80f),
            HoverFurigana.SourceSymbol(2, 160f, 50f, 190f, 80f),
        )
        val annotations = listOf(
            HintTextAnnotation(0, 1, "タ"),
            HintTextAnnotation(1, 2, "べ"),
            HintTextAnnotation(2, 3, "る"),
        )
        val out = HoverFurigana.placeLine(
            lineText = "食べる",
            bounds = HoverFurigana.FloatRect(100f, 50f, 190f, 80f),
            symbols = symbols,
            annotations = annotations,
            hintKind = HintTextKind.FURIGANA,
            lineIndex = 4,
        )
        assertEquals(1, out.size)
        val r = out[0]
        assertEquals("た", r.text)
        assertRect(100f, r.left)
        assertRect(130f, r.right)
        // Band height = 0.75 * 30 = 22.5, sitting directly above the glyph top (50).
        assertRect(27.5f, r.top)
        assertRect(50f, r.bottom)
        assertFalse(r.vertical)
        assertEquals(4, r.lineIndex)
    }

    @Test fun `horizontal fallback without symbols distributes over the line bounds`() {
        val out = HoverFurigana.placeLine(
            lineText = "漢字",
            bounds = HoverFurigana.FloatRect(0f, 100f, 100f, 140f),
            symbols = emptyList(),
            annotations = listOf(HintTextAnnotation(0, 1, "かん")),
            hintKind = HintTextKind.FURIGANA,
        )
        assertEquals(1, out.size)
        val r = out[0]
        assertEquals("かん", r.text)
        assertRect(0f, r.left)
        assertRect(50f, r.right)
        assertRect(70f, r.top)   // 100 - 0.75*40
        assertRect(100f, r.bottom)
    }

    @Test fun `adjacent readings merge when their rendered text would overlap`() {
        val symbols = listOf(
            HoverFurigana.SourceSymbol(0, 10f, 50f, 30f, 80f),
            HoverFurigana.SourceSymbol(1, 32f, 50f, 52f, 80f),
        )
        val out = HoverFurigana.placeLine(
            lineText = "大人",
            bounds = HoverFurigana.FloatRect(10f, 50f, 52f, 80f),
            symbols = symbols,
            annotations = listOf(
                HintTextAnnotation(0, 1, "おお"),
                HintTextAnnotation(1, 2, "ひと"),
            ),
            hintKind = HintTextKind.FURIGANA,
        )
        // 「おお」 at 0.7*22.5px is ~31.5px wide from x=10, past the next band at 32.
        assertEquals(1, out.size)
        assertEquals("おおひと", out[0].text)
        assertRect(10f, out[0].left)
        assertRect(52f, out[0].right)
        assertRect(27.5f, out[0].top)
        assertRect(50f, out[0].bottom)
    }

    @Test fun `separated readings stay distinct`() {
        val symbols = listOf(
            HoverFurigana.SourceSymbol(0, 10f, 50f, 20f, 80f),
            HoverFurigana.SourceSymbol(1, 60f, 50f, 80f, 80f),
        )
        val out = HoverFurigana.placeLine(
            lineText = "大人",
            bounds = HoverFurigana.FloatRect(10f, 50f, 80f, 80f),
            symbols = symbols,
            annotations = listOf(
                HintTextAnnotation(0, 1, "おお"),
                HintTextAnnotation(1, 2, "ひと"),
            ),
            hintKind = HintTextKind.FURIGANA,
        )
        assertEquals(listOf("おお", "ひと"), out.map { it.text })
    }

    @Test fun `pinyin placements sit over each hanzi`() {
        val symbols = listOf(
            HoverFurigana.SourceSymbol(0, 10f, 20f, 20f, 40f),
            HoverFurigana.SourceSymbol(1, 40f, 20f, 60f, 40f),
        )
        val out = HoverFurigana.placeLine(
            lineText = "汉字",
            bounds = HoverFurigana.FloatRect(10f, 20f, 60f, 40f),
            symbols = symbols,
            annotations = listOf(
                HintTextAnnotation(0, 1, "hàn"),
                HintTextAnnotation(1, 2, "zì"),
            ),
            hintKind = HintTextKind.PINYIN,
        )
        assertEquals(listOf("hàn", "zì"), out.map { it.text })
        assertRect(10f, out[0].left)
        assertRect(20f, out[0].right)
        assertRect(5f, out[0].top)    // 20 - 0.75*20
        assertRect(20f, out[0].bottom)
        assertRect(40f, out[1].left)
        assertRect(60f, out[1].right)
    }

    @Test fun `no readings for kana-only lines or when hint kind is none`() {
        val symbols = listOf(HoverFurigana.SourceSymbol(0, 0f, 0f, 20f, 30f))
        val kanaOnly = HoverFurigana.placeLine(
            lineText = "あいう",
            bounds = HoverFurigana.FloatRect(0f, 0f, 60f, 30f),
            symbols = symbols,
            annotations = listOf(HintTextAnnotation(0, 1, "あ")),
            hintKind = HintTextKind.FURIGANA,
        )
        assertTrue(kanaOnly.isEmpty())
        val none = HoverFurigana.placeLine(
            lineText = "食べる",
            bounds = HoverFurigana.FloatRect(0f, 0f, 60f, 30f),
            symbols = symbols,
            annotations = listOf(HintTextAnnotation(0, 1, "た")),
            hintKind = HintTextKind.NONE,
        )
        assertTrue(none.isEmpty())
    }

    @Test fun `vertical placement puts furigana to the right of the column`() {
        val symbols = listOf(
            HoverFurigana.SourceSymbol(0, 100f, 50f, 130f, 80f),
            HoverFurigana.SourceSymbol(1, 100f, 82f, 130f, 112f),
        )
        val out = HoverFurigana.placeLine(
            lineText = "縦書",
            bounds = HoverFurigana.FloatRect(100f, 50f, 130f, 112f),
            symbols = symbols,
            annotations = listOf(HintTextAnnotation(0, 1, "たて")),
            hintKind = HintTextKind.FURIGANA,
            vertical = true,
        )
        assertEquals(1, out.size)
        val r = out[0]
        assertEquals("たて", r.text)
        assertTrue(r.vertical)
        assertRect(130f, r.left)
        assertRect(152.5f, r.right)  // 130 + 0.75*30
        assertRect(50f, r.top)
        assertRect(80f, r.bottom)
    }

    @Test fun `slanted placement rotates the band about the line and returns its screen AABB`() {
        // 90 degrees clockwise about center (100,100); oriented 60 x 30.
        val out = HoverFurigana.placeLine(
            lineText = "漢字",
            bounds = HoverFurigana.FloatRect(70f, 40f, 130f, 160f),
            symbols = emptyList(),
            annotations = listOf(HintTextAnnotation(0, 1, "かん")),
            hintKind = HintTextKind.FURIGANA,
            angleDeg = 90f,
            orientedWidth = 60f,
            orientedHeight = 30f,
            lineIndex = 2,
        )
        assertEquals(1, out.size)
        val r = out[0]
        assertEquals(90f, r.angleDeg, 0f)
        assertRect(30f, r.orientedWidth)
        assertRect(22.5f, r.orientedHeight)
        // Frame band u -30..0, v -37.5..-15 -> rotated 90° around (100,100):
        // screen center (126.25, 85), AABB 22.5 wide by 30 tall.
        assertRect(115f, r.left)
        assertRect(137.5f, r.right)
        assertRect(70f, r.top)
        assertRect(100f, r.bottom)
        assertEquals(2, r.lineIndex)
    }

    // ── Cache ────────────────────────────────────────────────────────────

    @Test fun `annotation cache is bounded LRU keyed by language and text`() {
        val cache = HoverReadingCache(maxEntries = 2)
        val han = HintTextAnnotation(0, 1, "hàn")
        val zi = HintTextAnnotation(1, 2, "zì")
        val kan = HintTextAnnotation(0, 1, "かん")
        cache.put(SourceLangId.JA, "漢", listOf(kan))
        cache.put(SourceLangId.JA, "字", emptyList())
        assertEquals(2, cache.size())
        // Touching 漢 makes it most-recently-used, so 字 is evicted next.
        assertEquals(listOf(kan), cache.get(SourceLangId.JA, "漢"))
        cache.put(SourceLangId.JA, "汉", listOf(han, zi))
        assertEquals(2, cache.size())
        assertNotNull(cache.get(SourceLangId.JA, "漢"))
        assertNull("least recently used entry evicted", cache.get(SourceLangId.JA, "字"))
        assertEquals(listOf(han, zi), cache.get(SourceLangId.JA, "汉"))
        // Same text under another language is a distinct key.
        assertNull(cache.get(SourceLangId.ZH, "漢"))
        cache.put(SourceLangId.ZH, "漢", emptyList())
        assertNotNull(cache.get(SourceLangId.ZH, "漢"))
        assertEquals(2, cache.maxSize)
        cache.clear()
        assertEquals(0, cache.size())
        assertNull(cache.get(SourceLangId.JA, "漢"))
    }

    // ── Palette ──────────────────────────────────────────────────────────

    @Test fun `palette picks white on dark scenes and dark ink on light scenes`() {
        assertEquals(0f, HoverFurigana.luminanceOf(0xFF000000.toInt()), 0.001f)
        assertEquals(1f, HoverFurigana.luminanceOf(0xFFFFFFFF.toInt()), 0.001f)
        val dark = HoverFurigana.chooseReadingPalette(0.1f)
        assertEquals(0xFFFFFFFF.toInt(), dark.fill)
        assertEquals(0xFF000000.toInt(), dark.outline)
        assertEquals(HoverFurigana.DEFAULT_PALETTE, dark)
        val light = HoverFurigana.chooseReadingPalette(0.85f)
        assertEquals(0xFF111418.toInt(), light.fill)
        assertEquals(0xFFFFFFFF.toInt(), light.outline)
    }
}
