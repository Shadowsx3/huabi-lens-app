package com.huabi.lens.ui.reader

import com.huabi.lens.language.TokenSpan
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ReaderLookupSettingsTest {

    @Test
    fun displayReadingDropsDuplicateAndBlank() {
        assertEquals("たべる", ReaderLookupModels.displayReading("食べる", " たべる "))
        assertNull(ReaderLookupModels.displayReading("なぜ", "なぜ"))
        assertNull(ReaderLookupModels.displayReading("なぜ", "  "))
        assertNull(ReaderLookupModels.displayReading("なぜ", null))
    }

    @Test
    fun buildModelCleansSensesAndLines() {
        val model = ReaderLookupModels.buildModel(
            word = " 食べる ",
            reading = "たべる",
            senses = listOf(
                ReaderSenseLine(" verb ", " to eat "),
                ReaderSenseLine("verb", "to eat"),
                ReaderSenseLine("noun", "   "),
                ReaderSenseLine("", "to consume"),
            ),
            grammarLines = listOf("  godan verb ", "", "godan verb", "te-form"),
            conjugationLines = listOf("食べる (たべる): dictionary form", " ", "食べる (たべる): dictionary form"),
        )
        assertEquals("食べる", model.word)
        assertEquals("たべる", model.reading)
        assertEquals(2, model.senses.size)
        assertEquals(ReaderSenseLine("verb", "to eat"), model.senses[0])
        assertEquals(ReaderSenseLine("", "to consume"), model.senses[1])
        assertEquals(listOf("godan verb", "te-form"), model.grammarLines)
        assertEquals(listOf("食べる (たべる): dictionary form"), model.conjugationLines)
        assertTrue(model.hasEntry)
    }

    @Test
    fun noDefinitionModelIsEmptyButKeepsWord() {
        val model = ReaderLookupModels.noDefinition("未知語", "みちご")
        assertEquals("未知語", model.word)
        assertEquals("みちご", model.reading)
        assertTrue(model.senses.isEmpty())
        assertTrue(model.grammarLines.isEmpty())
        assertTrue(model.conjugationLines.isEmpty())
        assertFalse(model.hasEntry)
    }

    @Test
    fun furiganaInsertsReadingsOnlyForKanjiTokensAndShiftsSpans() {
        val tokens = listOf(
            TokenSpan("私", "私", "わたし"),
            TokenSpan("は", "は", "は"),
            TokenSpan("食べる", "食べる", "たべる"),
        )
        val spans = ReaderTokenizer.spansFor("私は食べる", tokens)
        val rendered = ReaderFurigana.render("私は食べる", spans, showReadings = true)
        assertEquals("私(わたし)は食べる(たべる)", rendered.text)
        assertEquals(3, rendered.spans.size)
        assertEquals("私", rendered.text.substring(rendered.spans[0].start, rendered.spans[0].endExclusive))
        assertEquals("は", rendered.text.substring(rendered.spans[1].start, rendered.spans[1].endExclusive))
        assertEquals("食べる", rendered.text.substring(rendered.spans[2].start, rendered.spans[2].endExclusive))
        assertEquals(2, rendered.readingRanges.size)
        assertEquals("わたし", rendered.text.substring(rendered.readingRanges[0].first, rendered.readingRanges[0].last + 1))
        assertEquals("たべる", rendered.text.substring(rendered.readingRanges[1].first, rendered.readingRanges[1].last + 1))
    }

    @Test
    fun furiganaDisabledReturnsOriginalTextAndSpans() {
        val tokens = listOf(TokenSpan("食べる", "食べる", "たべる"))
        val spans = ReaderTokenizer.spansFor("食べる", tokens)
        val rendered = ReaderFurigana.render("食べる", spans, showReadings = false)
        assertEquals("食べる", rendered.text)
        assertEquals(spans, rendered.spans)
        assertTrue(rendered.readingRanges.isEmpty())
    }

    @Test
    fun furiganaSkipsEqualReadingsAndKanaOnlyTokens() {
        assertTrue(ReaderFurigana.isKanjiSurface("食"))
        assertTrue(ReaderFurigana.isKanjiSurface("々"))
        assertFalse(ReaderFurigana.isKanjiSurface("たべる"))
        assertFalse(ReaderFurigana.isKanjiSurface("カタカナ"))
        val tokens = listOf(
            TokenSpan("する", "する", "する"),
            TokenSpan("漢字", "漢字", "かんじ"),
        )
        val spans = ReaderTokenizer.spansFor("する漢字", tokens)
        val rendered = ReaderFurigana.render("する漢字", spans, showReadings = true)
        assertEquals("する漢字(かんじ)", rendered.text)
    }

    @Test
    fun originalOffsetMapsThroughInsertedFurigana() {
        val tokens = listOf(
            TokenSpan("私", "私", "わたし"),
            TokenSpan("は", "は", "は"),
            TokenSpan("食べる", "食べる", "たべる"),
        )
        val paragraph = "私は食べる。"
        val spans = ReaderTokenizer.spansFor(paragraph, tokens)
        val rendered = ReaderFurigana.render(paragraph, spans, showReadings = true)
        assertEquals("私(わたし)は食べる(たべる)。", rendered.text)
        val renderedOffset = rendered.text.indexOf("食べる") + 1
        val originalOffset = ReaderFurigana.originalOffsetFor(rendered, renderedOffset)
        assertTrue(originalOffset in paragraph.indices)
        assertEquals("私は食べる。", ReaderSentence.sentenceAt(paragraph, originalOffset))
        assertEquals(
            paragraph.length,
            ReaderFurigana.originalOffsetFor(rendered, rendered.text.length + 10),
        )
    }

    @Test
    fun sentenceAtFindsJapaneseAndEnglishSentences() {
        val jp = "最初の文。次の文です！最後の文？"
        assertEquals("最初の文。", ReaderSentence.sentenceAt(jp, 0))
        assertEquals("次の文です！", ReaderSentence.sentenceAt(jp, jp.indexOf("次")))
        assertEquals("最後の文？", ReaderSentence.sentenceAt(jp, jp.length - 1))

        val en = "Hello world. Second sentence here. Third."
        assertEquals("Second sentence here.", ReaderSentence.sentenceAt(en, en.indexOf("Second")))
        assertEquals("Hello world.", ReaderSentence.sentenceAt(en, 2))

        assertEquals("Line two", ReaderSentence.sentenceAt("Line one\nLine two", 12))
        val quoted = "「行く。」次は「帰る。」"
        assertEquals("「行く。」", ReaderSentence.sentenceAt(quoted, quoted.indexOf("行")))
        assertEquals("次は「帰る。」", ReaderSentence.sentenceAt(quoted, quoted.indexOf("次")))
        val inner = "彼は「行く。」と言った。次。"
        assertEquals("彼は「行く。」と言った。", ReaderSentence.sentenceAt(inner, inner.indexOf("言")))
        assertEquals("次。", ReaderSentence.sentenceAt(inner, inner.indexOf("次")))
        assertEquals("「行く。」", ReaderSentence.sentenceAt("「行く。」次。", 1))
        assertEquals("", ReaderSentence.sentenceAt("   ", 0))
        assertEquals("The end.", ReaderSentence.sentenceAt("The end.", 999))
        assertEquals("The end.", ReaderSentence.sentenceAt("The end.", 5))
    }

    @Test
    fun settingsCodecRoundTripsAllFields() {
        val original = ReaderSettings(
            fontScale = 1.25f,
            lineHeightScale = 1.9f,
            typeface = ReaderTypeface.SANS,
            paper = ReaderPaper.SEPIA,
            furiganaVisible = false,
            keepScreenOn = false,
            imageFit = ReaderImageFit.FIT_WIDTH,
            rtlOverride = true,
            spreadEnabled = true,
        )
        val encoded = ReaderSettingsCodec.encode(original)
        assertTrue(encoded.contains("font=1.25"))
        val decoded = ReaderSettingsCodec.decode(encoded, defaultPaper = ReaderPaper.PAPER)
        assertEquals(1.25f, decoded.fontScale, 0.0001f)
        assertEquals(1.9f, decoded.lineHeightScale, 0.0001f)
        assertEquals(ReaderTypeface.SANS, decoded.typeface)
        assertEquals(ReaderPaper.SEPIA, decoded.paper)
        assertFalse(decoded.furiganaVisible)
        assertFalse(decoded.keepScreenOn)
        assertEquals(ReaderImageFit.FIT_WIDTH, decoded.imageFit)
        assertEquals(true, decoded.rtlOverride)
        assertTrue(decoded.spreadEnabled)
    }

    @Test
    fun settingsCodecDefaultsAndRtlNull() {
        val defaultPaper = ReaderSettingsCodec.decode(null, defaultPaper = ReaderPaper.DIM)
        assertEquals(ReaderPaper.DIM, defaultPaper.paper)
        assertEquals(ReaderTypeface.SERIF, defaultPaper.typeface)
        assertEquals(ReaderImageFit.FIT_PAGE, defaultPaper.imageFit)
        assertNull(defaultPaper.rtlOverride)
        assertFalse(defaultPaper.furiganaVisible)
        assertTrue(defaultPaper.keepScreenOn)
        assertFalse(defaultPaper.spreadEnabled)

        val ltr = ReaderSettings(rtlOverride = false)
        val encodedLtr = ReaderSettingsCodec.encode(ltr)
        assertTrue(encodedLtr.contains("rtl=0"))
        assertEquals(false, ReaderSettingsCodec.decode(encodedLtr).rtlOverride)
        val auto = ReaderSettingsCodec.decode(ReaderSettingsCodec.encode(ReaderSettings(rtlOverride = null)))
        assertNull(auto.rtlOverride)
    }

    @Test
    fun settingsCodecIsTolerantOfMalformedValues() {
        val decoded = ReaderSettingsCodec.decode(
            "v=1;font=9.9;line=0.1;type=UNKNOWN;paper=ALIEN;furi=yes;keep=;fit=;rtl=maybe;spread=2",
            defaultPaper = ReaderPaper.DARK,
        )
        assertEquals(ReaderNav.MAX_FONT_SCALE, decoded.fontScale, 0.0001f)
        assertEquals(ReaderNav.MIN_LINE_HEIGHT, decoded.lineHeightScale, 0.0001f)
        assertEquals(ReaderTypeface.SERIF, decoded.typeface)
        assertEquals(ReaderPaper.DARK, decoded.paper)
        assertFalse(decoded.furiganaVisible)
        assertTrue(decoded.keepScreenOn)
        assertEquals(ReaderImageFit.FIT_PAGE, decoded.imageFit)
        assertNull(decoded.rtlOverride)
        assertFalse(decoded.spreadEnabled)

        val defaults = ReaderSettingsCodec.decode("garbage", defaultPaper = ReaderPaper.SEPIA)
        assertEquals(ReaderPaper.SEPIA, defaults.paper)
        assertEquals(ReaderSettings(paper = ReaderPaper.SEPIA), defaults)
    }

    @Test
    fun paperPalettesAreDistinctAndReadable() {
        val palettes = ReaderPaper.entries.map { ReaderPaperPalettes.forPaper(it) }
        assertEquals(4, palettes.map { it.backgroundArgb }.distinct().size)
        assertEquals(0xFFF6ECD3L, ReaderPaperPalettes.forPaper(ReaderPaper.PAPER).backgroundArgb)
        assertEquals(0xFFEFE2C4L, ReaderPaperPalettes.forPaper(ReaderPaper.SEPIA).backgroundArgb)
        assertEquals(0xFF17151FL, ReaderPaperPalettes.forPaper(ReaderPaper.DARK).backgroundArgb)
        assertEquals(0xFF24232BL, ReaderPaperPalettes.forPaper(ReaderPaper.DIM).backgroundArgb)
        // Dark palettes use light text; paper palettes use dark text.
        val dark = ReaderPaperPalettes.forPaper(ReaderPaper.DARK)
        val paper = ReaderPaperPalettes.forPaper(ReaderPaper.PAPER)
        assertTrue((dark.textArgb and 0xFFFFFF) > (dark.backgroundArgb and 0xFFFFFF))
        assertTrue((paper.textArgb and 0xFFFFFF) < (paper.backgroundArgb and 0xFFFFFF))
    }
    @Test
    fun furiganaDefaultsOffMigratesOldPrefsAndRemembersOnChoice() {
        // Fresh installs read with furigana off.
        assertFalse(ReaderSettings().furiganaVisible)
        // Old persisted settings only carried furi= (written while on by
        // default); they migrate to off because no explicit choice exists.
        val legacyOn = ReaderSettingsCodec.decode("v=1;font=1.05;furi=1")
        assertFalse(legacyOn.furiganaVisible)
        assertFalse(legacyOn.furiganaPreferenceSet)
        val legacyOff = ReaderSettingsCodec.decode("v=1;furi=0")
        assertFalse(legacyOff.furiganaVisible)
        // An explicit post-migration On choice is remembered both ways.
        val on = ReaderSettings(furiganaVisible = true, furiganaPreferenceSet = true)
        val encodedOn = ReaderSettingsCodec.encode(on)
        assertTrue(encodedOn.contains("furiset=1"))
        val decodedOn = ReaderSettingsCodec.decode(encodedOn)
        assertTrue(decodedOn.furiganaVisible)
        assertTrue(decodedOn.furiganaPreferenceSet)
        // Explicit Off stays off and is remembered.
        val off = ReaderSettings(furiganaVisible = false, furiganaPreferenceSet = true)
        val decodedOff = ReaderSettingsCodec.decode(ReaderSettingsCodec.encode(off))
        assertFalse(decodedOff.furiganaVisible)
        assertTrue(decodedOff.furiganaPreferenceSet)
    }

    @Test
    fun ocrPreferenceMarkerRoundTrips() {
        val explicit = ReaderSettings(ocrTextLayerEnabled = false, ocrPreferenceSet = true)
        val decoded = ReaderSettingsCodec.decode(ReaderSettingsCodec.encode(explicit))
        assertFalse(decoded.ocrTextLayerEnabled)
        assertTrue(decoded.ocrPreferenceSet)
        val default = ReaderSettingsCodec.decode("v=1;ocr=1")
        assertTrue(default.ocrTextLayerEnabled)
        assertFalse(default.ocrPreferenceSet)
    }

}
