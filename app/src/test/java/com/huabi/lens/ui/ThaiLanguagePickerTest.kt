package com.huabi.lens.ui

import com.huabi.lens.language.SourceLangId
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.Locale

/**
 * Pure-JVM checks that Thai is selectable and searchable in the shared
 * language picker rows (English title, Thai endonym, and Thai-localized
 * names on a Thai device). Mirrors [LanguagePickerSearchTest] without
 * Android resources.
 */
class ThaiLanguagePickerTest {

    private fun row(
        title: String,
        endonym: String,
    ) = LanguagePickerRow(
        titleNorm = normalizeWithMap(title),
        endonymNorm = normalizeWithMap(endonym),
        isSelected = false,
        canDelete = false,
        onRowClick = {},
        onTrashClick = {},
    )

    @Test
    fun thaiRowIsFoundByEnglishTitleAndThaiEndonym() {
        val thai = row(
            title = SourceLangId.TH.displayName(Locale.ENGLISH),
            endonym = SourceLangId.TH.displayName(SourceLangId.TH.locale),
        )
        assertEquals("Thai", thai.title)
        assertEquals("ไทย", thai.endonym)
        assertTrue(thai.matches(normalizeQuery("thai")))
        assertTrue(thai.matches(normalizeQuery("THAI")))
        assertTrue(thai.matches(normalizeQuery("ไทย")))
        assertFalse(thai.matches(normalizeQuery("japanese")))
    }

    @Test
    fun thaiLocalizedPickerNamesNormativelyMatchWithMarks() {
        // On a Thai device the picker title is the Thai name (e.g. ภาษาญี่ปุ่น).
        // Both the row text and the typed query run through normalizeWithMap,
        // so Thai combining marks are handled symmetrically.
        val thaiUi = Locale.forLanguageTag("th")
        val japanese = row(
            title = SourceLangId.JA.displayName(thaiUi),
            endonym = SourceLangId.JA.displayName(SourceLangId.JA.locale),
        )
        assertEquals("ญี่ปุ่น", japanese.title)
        assertTrue(japanese.matches(normalizeQuery("ญี่ปุ่น")))
        assertTrue(japanese.matches(normalizeQuery("ญปน")))
        assertTrue(japanese.matches(normalizeQuery("日本")))
        val original = japanese.titleNorm.originalRange(normalizeQuery("ญี่ปุ่น"))
        assertEquals(0, original?.first ?: -1)
        assertEquals(japanese.title.length - 1, original?.last ?: -1)
    }

    @Test
    fun thaiNameStaysSelectableInPickerSections() {
        val thai = row(
            title = SourceLangId.TH.displayName(Locale.ENGLISH),
            endonym = SourceLangId.TH.displayName(SourceLangId.TH.locale),
        )
        val japanese = row(
            title = SourceLangId.JA.displayName(Locale.ENGLISH),
            endonym = SourceLangId.JA.displayName(SourceLangId.JA.locale),
        )
        val page = LanguagePickerPageData(
            toolbarTitle = "Pick",
            allRows = listOf(japanese, thai),
            suggestedRows = emptyList(),
        )
        val out = buildPickerSections(
            page = page,
            rawQuery = "th",
            suggestedTitle = "Suggested",
            allTitle = "All",
            matchCountLabel = { "$it matches" },
        )
        assertEquals(1, out.size)
        assertEquals("1 matches", out.single().title)
        assertEquals(listOf(thai), out.single().rows)
    }
}
