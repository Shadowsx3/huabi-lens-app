package com.huabi.lens.ui.emulator

import com.huabi.lens.language.SourceLangId
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Pure JVM tests for the system-agnostic pieces of the emulator text
 * analyzer: frame scaling coordinate mapping, OCR language candidates and
 * auto-detection for Japanese / Korean / Chinese (Simplified + Traditional) /
 * English, and dual-screen panel splitting. No Android or native code.
 */
class EmulatorLanguageDetectionTest {

    // ── Frame scaling / coordinate mapping ──────────────────────────────

    @Test
    fun `frame scale plan upscales low res frames and leaves large captures alone`() {
        val gba = GbaTextAnalyzer.frameScalePlan(240, 160)
        assertEquals(1800, gba.ocrWidth)
        assertEquals(1200, gba.ocrHeight)
        assertTrue(gba.isScaled)
        assertEquals(7.5f, gba.scaleX, 0.001f)
        assertEquals(7.5f, gba.scaleY, 0.001f)

        val syntheticPhone = GbaTextAnalyzer.frameScalePlan(960, 640)
        assertEquals(1800, syntheticPhone.ocrWidth)
        assertEquals(1200, syntheticPhone.ocrHeight)

        // Native dual-screen frames upscale as a whole frame.
        val nds = GbaTextAnalyzer.frameScalePlan(256, 384)
        assertEquals(1200, nds.ocrWidth)
        assertEquals(1800, nds.ocrHeight)
        val ds3 = GbaTextAnalyzer.frameScalePlan(400, 480)
        assertEquals(1200, ds3.ocrWidth)
        assertEquals(1440, ds3.ocrHeight)
        val psp = GbaTextAnalyzer.frameScalePlan(480, 272)
        assertEquals(2118, psp.ocrWidth)
        assertEquals(1200, psp.ocrHeight)

        // Already-large captures are neither copied nor shrunk.
        for ((w, h) in listOf(1080 to 2400, 2000 to 1200, 2400 to 1600)) {
            val plan = GbaTextAnalyzer.frameScalePlan(w, h)
            assertFalse("$w x $h", plan.isScaled)
            assertEquals(w, plan.ocrWidth)
            assertEquals(h, plan.ocrHeight)
        }
    }

    @Test
    fun `pixel art frames scale nearest neighbor while phone captures scale smoothly`() {
        for ((w, h) in listOf(240 to 160, 160 to 144, 256 to 240, 256 to 224, 256 to 384, 400 to 480, 480 to 272)) {
            assertTrue("$w x $h", GbaTextAnalyzer.useNearestNeighborScaling(w, h))
        }
        for ((w, h) in listOf(960 to 640, 1080 to 2400, 1280 to 720)) {
            assertFalse("$w x $h", GbaTextAnalyzer.useNearestNeighborScaling(w, h))
        }
    }

    @Test
    fun `frame geometry maps boxes between source ocr and normalized space`() {
        val geometry = GbaTextAnalyzer.frameScalePlan(240, 160)
        val source = GbaTextAnalyzer.FrameBox(24f, 16f, 72f, 48f)
        val ocr = geometry.sourceToOcr(source)
        assertEquals(180f, ocr.left, 0.001f)
        assertEquals(120f, ocr.top, 0.001f)
        assertEquals(540f, ocr.right, 0.001f)
        assertEquals(360f, ocr.bottom, 0.001f)

        // Round trip OCR -> source -> OCR and source -> OCR -> source.
        val back = geometry.ocrToSource(ocr)
        assertEquals(source.left, back.left, 0.01f)
        assertEquals(source.top, back.top, 0.01f)
        assertEquals(source.right, back.right, 0.01f)
        assertEquals(source.bottom, back.bottom, 0.01f)
        val again = geometry.sourceToOcr(back)
        assertEquals(ocr.left, again.left, 0.01f)
        assertEquals(ocr.right, again.right, 0.01f)

        // Normalized coordinates agree in both spaces (exact frame alignment).
        val normFromOcr = geometry.ocrToNorm(ocr)
        val normFromSource = GbaTextAnalyzer.NormBox(24f / 240f, 16f / 160f, 72f / 240f, 48f / 160f)
        assertEquals(normFromSource.left, normFromOcr.left, 0.0001f)
        assertEquals(normFromSource.top, normFromOcr.top, 0.0001f)
        assertEquals(normFromSource.right, normFromOcr.right, 0.0001f)
        assertEquals(normFromSource.bottom, normFromOcr.bottom, 0.0001f)

        // norm -> ocr is the inverse of ocrToNorm.
        val ocrAgain = geometry.normToOcr(normFromOcr)
        assertEquals(ocr.left, ocrAgain.left, 0.01f)
        assertEquals(ocr.top, ocrAgain.top, 0.01f)
        assertEquals(ocr.right, ocrAgain.right, 0.01f)
        assertEquals(ocr.bottom, ocrAgain.bottom, 0.01f)
    }

    @Test
    fun `frame geometry clamps out of bounds and unordered boxes`() {
        val geometry = GbaTextAnalyzer.frameScalePlan(256, 192)
        // An OCR box that overhangs the scaled bitmap edge stays inside 0..1.
        val over = geometry.ocrToNorm(GbaTextAnalyzer.FrameBox(-50f, -20f, 5000f, 5000f))
        assertEquals(0f, over.left, 0f)
        assertEquals(0f, over.top, 0f)
        assertEquals(1f, over.right, 0f)
        assertEquals(1f, over.bottom, 0f)

        // Unordered corners are normalized so left <= right, top <= bottom.
        val flipped = geometry.ocrToNorm(GbaTextAnalyzer.FrameBox(600f, 500f, 300f, 200f))
        assertTrue(flipped.left <= flipped.right)
        assertTrue(flipped.top <= flipped.bottom)

        val clamped = geometry.ocrToSource(GbaTextAnalyzer.FrameBox(-100f, -100f, 99999f, 99999f))
        assertEquals(0f, clamped.left, 0f)
        assertEquals(0f, clamped.top, 0f)
        assertEquals(256f, clamped.right, 0f)
        assertEquals(192f, clamped.bottom, 0f)

        // Invalid dimensions never divide by zero.
        val empty = GbaTextAnalyzer.frameScalePlan(0, 0)
        assertFalse(empty.isScaled)
        assertEquals(1f, empty.scaleX, 0f)
        assertEquals(1f, empty.scaleY, 0f)
    }

    // ── OCR language candidates / auto detection ────────────────────────

    @Test
    fun `no hint auto candidates include every supported ocr language`() {
        val candidates = GbaTextAnalyzer.buildOcrCandidates(
            headerHint = null,
            cachedDetected = null,
            appLanguage = SourceLangId.EN,
        )
        assertEquals(5, candidates.size)
        assertTrue(
            candidates.containsAll(
                listOf(SourceLangId.JA, SourceLangId.ZH, SourceLangId.KO, SourceLangId.TH, SourceLangId.EN),
            ),
        )
        assertEquals(
            listOf(SourceLangId.EN, SourceLangId.JA, SourceLangId.ZH, SourceLangId.KO, SourceLangId.TH),
            candidates,
        )

        // Header hint and cache come first for the fast path; Chinese
        // variants share the ZH OCR engine and are still all tried.
        assertEquals(
            SourceLangId.JA,
            GbaTextAnalyzer.buildOcrCandidates(SourceLangId.JA, null, SourceLangId.EN).first(),
        )
        val hant = GbaTextAnalyzer.buildOcrCandidates(SourceLangId.ZH_HANT, null, SourceLangId.EN)
        assertEquals(SourceLangId.ZH, hant.first())
        assertEquals(5, hant.size)
        assertEquals(
            SourceLangId.KO,
            GbaTextAnalyzer.buildOcrCandidates(null, SourceLangId.KO, SourceLangId.JA).first(),
        )
        // Thai header/cache/app hints lead the candidate order too.
        assertEquals(
            SourceLangId.TH,
            GbaTextAnalyzer.buildOcrCandidates(SourceLangId.TH, null, SourceLangId.EN).first(),
        )
        assertEquals(
            SourceLangId.TH,
            GbaTextAnalyzer.buildOcrCandidates(null, SourceLangId.TH, SourceLangId.JA).first(),
        )
        assertEquals(
            SourceLangId.TH,
            GbaTextAnalyzer.buildOcrCandidates(null, null, SourceLangId.TH).first(),
        )
        // Latin-script app languages (Spanish/French) put English first.
        val es = GbaTextAnalyzer.buildOcrCandidates(null, null, SourceLangId.ES)
        assertEquals(SourceLangId.EN, es.first())
        assertEquals(5, es.size)
    }

    @Test
    fun `thai script wins auto detection and resolves from thai ocr`() {
        assertEquals(
            SourceLangId.TH,
            GbaTextAnalyzer.resolveOcrLanguage("สวัสดีครับ", SourceLangId.TH, null, SourceLangId.EN),
        )
        assertEquals(
            SourceLangId.TH,
            GbaTextAnalyzer.resolveOcrLanguage("HP 100 เลือด", SourceLangId.TH, null, SourceLangId.EN),
        )
        assertEquals(
            SourceLangId.TH,
            GbaTextAnalyzer.resolveOcrLanguage("ยินดีต้อนรับ", SourceLangId.TH, SourceLangId.TH, SourceLangId.EN),
        )
        // A pure Latin line still resolves to English even under the Thai engine.
        assertEquals(
            SourceLangId.EN,
            GbaTextAnalyzer.resolveOcrLanguage("Now Loading", SourceLangId.TH, null, SourceLangId.TH),
        )

        val choice = GbaTextAnalyzer.chooseAutoOcrResult(
            listOf(
                GbaTextAnalyzer.OcrCandidateResult(SourceLangId.EN, "oil 01 HH"),
                GbaTextAnalyzer.OcrCandidateResult(SourceLangId.TH, "สวัสดีครับ ยินดีต้อนรับ"),
                GbaTextAnalyzer.OcrCandidateResult(SourceLangId.ZH, ""),
            ),
            SourceLangId.EN,
        )
        assertNotNull(choice)
        assertEquals(SourceLangId.TH, choice!!.language)
        assertEquals(1, choice.candidateIndex)
    }

    @Test
    fun `auto detection picks japanese kana over latin and chinese misreads`() {
        val candidates = listOf(
            GbaTextAnalyzer.OcrCandidateResult(SourceLangId.EN, "HAJIMExKARA"),
            GbaTextAnalyzer.OcrCandidateResult(SourceLangId.JA, "はじめから"),
            GbaTextAnalyzer.OcrCandidateResult(SourceLangId.ZH, "波女孙力"),
            GbaTextAnalyzer.OcrCandidateResult(SourceLangId.KO, ""),
        )
        val choice = GbaTextAnalyzer.chooseAutoOcrResult(candidates, SourceLangId.EN)
        assertNotNull(choice)
        assertEquals(SourceLangId.JA, choice!!.language)
        assertEquals(1, choice.candidateIndex)
    }

    @Test
    fun `auto detection picks korean hangul even when another engine returns kana noise`() {
        val candidates = listOf(
            GbaTextAnalyzer.OcrCandidateResult(SourceLangId.JA, "ケーム", confidence = 0.35f),
            GbaTextAnalyzer.OcrCandidateResult(SourceLangId.ZH, "戏 戏"),
            GbaTextAnalyzer.OcrCandidateResult(SourceLangId.KO, "게임을 시작합니다", confidence = 0.94f),
            GbaTextAnalyzer.OcrCandidateResult(SourceLangId.EN, "oil 01 HH"),
        )
        val choice = GbaTextAnalyzer.chooseAutoOcrResult(candidates, SourceLangId.EN)
        assertNotNull(choice)
        assertEquals(SourceLangId.KO, choice!!.language)
        assertEquals(2, choice.candidateIndex)

        // Without confidence metadata hangul count breaks the tie.
        val noConfidence = candidates.map { it.copy(confidence = -1f) }
        val choice2 = GbaTextAnalyzer.chooseAutoOcrResult(noConfidence, SourceLangId.EN)
        assertEquals(SourceLangId.KO, choice2!!.language)
    }

    @Test
    fun `auto detection picks simplified and traditional chinese from hanzi`() {
        val simplified = GbaTextAnalyzer.chooseAutoOcrResult(
            listOf(
                GbaTextAnalyzer.OcrCandidateResult(SourceLangId.EN, "HIHI HIHI"),
                GbaTextAnalyzer.OcrCandidateResult(SourceLangId.JA, "开始游戏 复制 删除"),
                GbaTextAnalyzer.OcrCandidateResult(SourceLangId.ZH, "开始游戏 复制 删除 退出"),
                GbaTextAnalyzer.OcrCandidateResult(SourceLangId.KO, ""),
            ),
            SourceLangId.EN,
        )
        assertEquals(SourceLangId.ZH, simplified!!.language)
        assertEquals(2, simplified.candidateIndex)

        // Traditional Chinese UI with Traditional-only characters.
        val traditional = GbaTextAnalyzer.chooseAutoOcrResult(
            listOf(
                GbaTextAnalyzer.OcrCandidateResult(SourceLangId.EN, "HH HH"),
                GbaTextAnalyzer.OcrCandidateResult(SourceLangId.JA, "開始遊戲 存檔"),
                GbaTextAnalyzer.OcrCandidateResult(SourceLangId.ZH, "開始遊戲 存檔"),
                GbaTextAnalyzer.OcrCandidateResult(SourceLangId.KO, ""),
            ),
            SourceLangId.EN,
        )
        assertEquals(SourceLangId.ZH_HANT, traditional!!.language)
        assertEquals(2, traditional.candidateIndex)
    }

    @Test
    fun `auto detection handles japanese kanji only menus and english latin`() {
        // Kanji-only with Japanese app language stays Japanese.
        val jaApp = GbaTextAnalyzer.chooseAutoOcrResult(
            listOf(
                GbaTextAnalyzer.OcrCandidateResult(SourceLangId.JA, "開始"),
                GbaTextAnalyzer.OcrCandidateResult(SourceLangId.ZH, "開始"),
            ),
            SourceLangId.JA,
        )
        assertEquals(SourceLangId.JA, jaApp!!.language)

        // Japanese iteration mark is a strong Japanese-only signal.
        val iteration = GbaTextAnalyzer.chooseAutoOcrResult(
            listOf(
                GbaTextAnalyzer.OcrCandidateResult(SourceLangId.JA, "日々"),
                GbaTextAnalyzer.OcrCandidateResult(SourceLangId.ZH, "日々"),
            ),
            SourceLangId.EN,
        )
        assertEquals(SourceLangId.JA, iteration!!.language)

        // Chinese app language with traditional glyphs resolves script.
        val zhApp = GbaTextAnalyzer.chooseAutoOcrResult(
            listOf(
                GbaTextAnalyzer.OcrCandidateResult(SourceLangId.JA, "開始"),
                GbaTextAnalyzer.OcrCandidateResult(SourceLangId.ZH, "開始"),
            ),
            SourceLangId.ZH_HANT,
        )
        assertEquals(SourceLangId.ZH_HANT, zhApp!!.language)

        // Higher-confidence Chinese reading wins the ambiguous hanzi tie.
        val confidentZh = GbaTextAnalyzer.chooseAutoOcrResult(
            listOf(
                GbaTextAnalyzer.OcrCandidateResult(SourceLangId.JA, "開始", confidence = 0.62f),
                GbaTextAnalyzer.OcrCandidateResult(SourceLangId.ZH, "開始", confidence = 0.93f),
            ),
            SourceLangId.EN,
        )
        assertEquals(SourceLangId.ZH_HANT, confidentZh!!.language)

        // Empty / non-readable results never produce a language.
        assertNull(
            GbaTextAnalyzer.chooseAutoOcrResult(
                listOf(
                    GbaTextAnalyzer.OcrCandidateResult(SourceLangId.JA, "… !!"),
                    GbaTextAnalyzer.OcrCandidateResult(SourceLangId.EN, "   "),
                ),
                SourceLangId.EN,
            ),
        )
        assertNull(GbaTextAnalyzer.chooseAutoOcrResult(emptyList(), SourceLangId.EN))
    }

    @Test
    fun `auto detection picks english for latin text and does not confuse it with cjk`() {
        val choice = GbaTextAnalyzer.chooseAutoOcrResult(
            listOf(
                GbaTextAnalyzer.OcrCandidateResult(SourceLangId.EN, "New Game Continue"),
                GbaTextAnalyzer.OcrCandidateResult(SourceLangId.JA, "New Game Continue"),
                GbaTextAnalyzer.OcrCandidateResult(SourceLangId.ZH, ""),
                GbaTextAnalyzer.OcrCandidateResult(SourceLangId.KO, ""),
            ),
            SourceLangId.JA,
        )
        assertEquals(SourceLangId.EN, choice!!.language)
        assertEquals(0, choice.candidateIndex)

        // Full-width Latin (pixel-font OCR) folds to English too.
        val fullWidth = GbaTextAnalyzer.chooseAutoOcrResult(
            listOf(GbaTextAnalyzer.OcrCandidateResult(SourceLangId.EN, "ＳＡＶＥ")),
            SourceLangId.JA,
        )
        assertEquals(SourceLangId.EN, fullWidth!!.language)
    }

    @Test
    fun `resolve ocr language keeps hanzi ties chinese instead of falling back to english`() {
        assertEquals(
            SourceLangId.ZH,
            GbaTextAnalyzer.resolveOcrLanguage("中文", SourceLangId.ZH, null, SourceLangId.EN),
        )
        assertEquals(
            SourceLangId.ZH_HANT,
            GbaTextAnalyzer.resolveOcrLanguage("中文", SourceLangId.ZH, null, SourceLangId.ZH_HANT),
        )
        // Simplified text read by the Japanese model is still Chinese.
        assertEquals(
            SourceLangId.ZH,
            GbaTextAnalyzer.resolveOcrLanguage("开始游戏", SourceLangId.JA, null, SourceLangId.EN),
        )
        assertEquals(
            SourceLangId.ZH_HANT,
            GbaTextAnalyzer.resolveOcrLanguage("開始遊戲", SourceLangId.ZH, null, SourceLangId.EN),
        )
        // Kana / Hangul remain decisive for Japanese / Korean.
        assertEquals(
            SourceLangId.JA,
            GbaTextAnalyzer.resolveOcrLanguage("ゲーム", SourceLangId.JA, null, SourceLangId.EN),
        )
        assertEquals(
            SourceLangId.KO,
            GbaTextAnalyzer.resolveOcrLanguage("게임", SourceLangId.KO, null, SourceLangId.EN),
        )
    }

    // ── Dual-screen panels ──────────────────────────────────────────────

    private fun norm(l: Float, t: Float, r: Float, b: Float) = GbaTextAnalyzer.NormBox(l, t, r, b)

    @Test
    fun `stacked dual screen rows split into top then bottom panels`() {
        val boxes = listOf(
            // Top screen (NDS) two rows
            norm(0.05f, 0.06f, 0.60f, 0.14f),
            norm(0.05f, 0.18f, 0.55f, 0.26f),
            // Bottom screen two rows, separated by a screen bezel gap
            norm(0.05f, 0.56f, 0.80f, 0.64f),
            norm(0.05f, 0.68f, 0.70f, 0.76f),
        )
        val panels = GbaTextAnalyzer.splitDualScreenPanels(boxes, 256, 384)
        assertEquals(2, panels.size)
        assertEquals(listOf(0, 1), panels[0])
        assertEquals(listOf(2, 3), panels[1])
    }

    @Test
    fun `side by side dual screen splits left then right on wide frames`() {
        // Native side-by-side NDS frame 512x192; left and right screens each
        // have screen-like (wide) columns with a vertical bezel gap.
        val boxes = listOf(
            norm(0.03f, 0.18f, 0.42f, 0.34f),
            norm(0.03f, 0.42f, 0.40f, 0.58f),
            norm(0.58f, 0.22f, 0.97f, 0.38f),
            norm(0.56f, 0.46f, 0.95f, 0.62f),
        )
        val panels = GbaTextAnalyzer.splitDualScreenPanels(boxes, 512, 192)
        assertEquals(2, panels.size)
        assertEquals(listOf(0, 1), panels[0])
        assertEquals(listOf(2, 3), panels[1])
    }

    @Test
    fun `single screen columns and small gaps stay one panel`() {
        // Two-column stat menu on a 3:2 GBA-style frame: each column is tall
        // and narrow, so it must not be mistaken for side-by-side screens.
        val menu = listOf(
            norm(0.05f, 0.20f, 0.20f, 0.28f),
            norm(0.05f, 0.32f, 0.20f, 0.40f),
            norm(0.72f, 0.20f, 0.95f, 0.28f),
            norm(0.72f, 0.32f, 0.95f, 0.40f),
        )
        val menuPanels = GbaTextAnalyzer.splitDualScreenPanels(menu, 480, 320)
        assertEquals(1, menuPanels.size)
        assertEquals(listOf(0, 1, 2, 3), menuPanels[0])

        // Rows with only a small leading gap stay together.
        val tightRows = listOf(
            norm(0.05f, 0.10f, 0.60f, 0.20f),
            norm(0.05f, 0.22f, 0.60f, 0.32f),
        )
        val tightPanels = GbaTextAnalyzer.splitDualScreenPanels(tightRows, 240, 160)
        assertEquals(1, tightPanels.size)
        assertEquals(listOf(0, 1), tightPanels[0])

        // Empty input is safe.
        assertTrue(GbaTextAnalyzer.splitDualScreenPanels(emptyList(), 240, 160).isEmpty())
    }

    @Test
    fun `panel indices cover every box exactly once`() {
        val boxes = listOf(
            norm(0.04f, 0.05f, 0.45f, 0.2f),
            norm(0.05f, 0.3f, 0.45f, 0.45f),
            norm(0.05f, 0.6f, 0.45f, 0.75f),
            norm(0.55f, 0.6f, 0.95f, 0.75f),
        )
        val panels = GbaTextAnalyzer.splitDualScreenPanels(boxes, 256, 384)
        val flat = panels.flatten()
        assertEquals(boxes.indices.toList(), flat.sorted())
    }
}
