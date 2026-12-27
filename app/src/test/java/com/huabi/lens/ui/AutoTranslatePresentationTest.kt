package com.huabi.lens.ui

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Pure JVM tests for the "leave original art untouched" rules used by every
 * auto-translate tier (live reconciler, pinhole, one-shot overlay):
 * punctuation/symbol/number rows are not translatable, a translation that is
 * effectively identical to its source is redundant (hidden, not covered), and
 * a blank finished translation is redundant. No Android framework types are
 * touched, so this runs without Robolectric.
 */
class AutoTranslatePresentationTest {

    private val id = TranslationIdentity

    // ── Source translatability ────────────────────────────────────────────

    @Test
    fun symbolAndNumberOnlyRows_areNotTranslatable() {
        assertFalse(id.isTranslatableSource("？ ？ ？"))
        assertFalse(id.isTranslatableSource("? ? ?"))
        assertFalse(id.isTranslatableSource("……"))
        assertFalse(id.isTranslatableSource("!?!"))
        assertFalse(id.isTranslatableSource("100"))
        assertFalse(id.isTranslatableSource("2026"))
        assertFalse(id.isTranslatableSource("　 "))
        assertFalse(id.isTranslatableSource(""))
    }

    @Test
    fun realWords_areTranslatable() {
        assertTrue(id.isTranslatableSource("ください"))
        assertTrue(id.isTranslatableSource("異議あり!"))
        assertTrue(id.isTranslatableSource("エマ"))
        assertTrue(id.isTranslatableSource("OK"))
        assertTrue(id.isTranslatableSource("2026年"))
        assertTrue(id.isTranslatableSource("Item 3"))
    }

    // ── Effectively-identical translations ────────────────────────────────

    @Test
    fun identicalText_isRedundant_evenAcrossWidthCaseWhitespaceAndPunctuation() {
        assertTrue(id.isRedundantTranslation("こんにちは", "こんにちは"))
        assertTrue(id.isRedundantTranslation("？ ？ ？", "? ? ?"))
        assertTrue(id.isRedundantTranslation("？ ？ ？", "？？？"))
        assertTrue(id.isRedundantTranslation("ＧＯ！", "Go!"))
        assertTrue(id.isRedundantTranslation("Naruto", "naruto"))
        assertTrue(id.isRedundantTranslation("Naruto", " Naruto "))
        assertTrue(id.isRedundantTranslation("50%", "50"))
        assertTrue(id.isRedundantTranslation("１２３", "123"))
        assertTrue(id.isRedundantTranslation("カタカナ", "ｶﾀｶﾅ"))
    }

    @Test
    fun genuinelyTranslatedText_isNotRedundant() {
        assertFalse(id.isRedundantTranslation("こんにちは", "Hello"))
        assertFalse(id.isRedundantTranslation("ください", "Please"))
        assertFalse(id.isRedundantTranslation("異議あり!", "Objection!"))
        assertFalse(id.isRedundantTranslation("猫", "ねこ"))
        assertFalse(id.isRedundantTranslation("Naruto", "Naruto Uzumaki"))
        assertFalse(id.isRedundantTranslation("2026年", "2026"))
        // Hiragana vs katakana readings are different content, not fold-equal.
        assertFalse(id.isRedundantTranslation("ねこ", "ネコ"))
    }

    @Test
    fun blankOrPureSymbolTranslation_isRedundant() {
        assertTrue(id.isRedundantTranslation("こんにちは", ""))
        assertTrue(id.isRedundantTranslation("こんにちは", "   "))
        assertTrue(id.isRedundantTranslation("こんにちは", "…"))
        assertTrue(id.isRedundantTranslation("こんにちは", "!!!"))
        assertTrue(id.isRedundantTranslation("？ ？ ？", "whatever"))
        // Blank source is unknown provenance: never declared redundant here.
        assertFalse(id.isRedundantTranslation("", "Hello"))
        assertFalse(id.isRedundantTranslation("   ", "Hello"))
    }

    @Test
    fun normalizedText_foldsAsDocumented() {
        assertEquals("go", id.normalizedText("ＧＯ！"))
        assertEquals("123", id.normalizedText("１２３"))
        assertEquals("", id.normalizedText("？ ？ ？"))
        assertEquals("ください", id.normalizedText(" ください。 "))
        assertEquals("カタカナ", id.normalizedText("ｶﾀｶﾅ"))
        assertEquals("naruto", id.normalizedText("Naruto"))
    }
}
