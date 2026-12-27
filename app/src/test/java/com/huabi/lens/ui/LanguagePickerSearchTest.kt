package com.huabi.lens.ui

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Pure list/search behaviour shared by the retro Compose language picker and
 * the View binder: section layout for a blank query, filtered matches for a
 * typed query (leading "Any" and Suggested rows never searched), diacritic
 * and case folding, and the original-string highlight range.
 */
class LanguagePickerSearchTest {

    private fun row(
        title: String,
        endonym: String = "",
        selected: Boolean = false,
        installed: Boolean = false,
        onRowClick: () -> Unit = {},
    ) = LanguagePickerRow(
        titleNorm = normalizeWithMap(title),
        endonymNorm = normalizeWithMap(endonym),
        isSelected = selected,
        canDelete = false,
        installed = installed,
        onRowClick = onRowClick,
        onTrashClick = {},
    )

    private fun page(
        all: List<LanguagePickerRow>,
        suggested: List<LanguagePickerRow> = emptyList(),
        leading: List<LanguagePickerRow> = emptyList(),
    ) = LanguagePickerPageData(
        toolbarTitle = "Pick",
        allRows = all,
        suggestedRows = suggested,
        leadingRows = leading,
    )

    private fun sections(
        page: LanguagePickerPageData,
        query: String,
    ) = buildPickerSections(
        page = page,
        rawQuery = query,
        suggestedTitle = "Suggested",
        allTitle = "All",
        matchCountLabel = { "$it matches" },
    )

    @Test
    fun `blank query shows leading, suggested and all sections in that order`() {
        val any = row("Any", selected = true)
        val japanese = row("Japanese", "日本語", installed = true)
        val spanish = row("Spanish", "Español")
        val out = sections(
            page(all = listOf(japanese, spanish), suggested = listOf(japanese), leading = listOf(any)),
            query = "",
        )
        assertEquals(listOf(null, "Suggested", "All"), out.map { it.title })
        assertEquals(listOf(any), out[0].rows)
        assertEquals(listOf(japanese), out[1].rows)
        assertEquals(listOf(japanese, spanish), out[2].rows)
        assertTrue("blank query has nothing to highlight", out.all { it.query == null })
    }

    @Test
    fun `blank query hides empty sections`() {
        val onlyAll = row("Japanese")
        val out = sections(page(all = listOf(onlyAll)), query = "   ")
        assertEquals(1, out.size)
        assertEquals("All", out.single().title)
        assertEquals(listOf(onlyAll), out.single().rows)
    }

    @Test
    fun `typed query searches all rows only and labels the match count`() {
        val any = row("Any")
        val japanese = row("Japanese", "日本語", installed = true)
        val spanish = row("Spanish", "Español")
        val out = sections(
            page(all = listOf(japanese, spanish), suggested = listOf(spanish), leading = listOf(any)),
            query = "span",
        )
        assertEquals(1, out.size)
        assertEquals("1 matches", out.single().title)
        assertEquals(listOf(spanish), out.single().rows)
        assertEquals("span", out.single().query)
    }

    @Test
    fun `query matches case and diacritics through the endonym`() {
        val spanish = row("Spanish", "Español")
        val japanese = row("Japanese", "日本語")
        val out = sections(page(all = listOf(spanish, japanese)), query = "  ESPANOL ")
        assertEquals(listOf(spanish), out.single().rows)
    }

    @Test
    fun `leading row is never surfaced by a search`() {
        val any = row("Any", selected = true)
        val japanese = row("Japanese", "日本語")
        val out = sections(page(all = listOf(japanese), leading = listOf(any)), query = "any")
        assertTrue("Any must not be searchable", out.isEmpty())
    }

    @Test
    fun `no match yields no sections`() {
        val japanese = row("Japanese", "日本語")
        assertTrue(sections(page(all = listOf(japanese)), query = "zzz").isEmpty())
    }

    @Test
    fun `original range maps a folded query back to the accented title`() {
        val norm = normalizeWithMap("Español")
        val range = norm.originalRange(normalizeQuery("espanol"))
        assertEquals(0, range?.first ?: -1)
        assertEquals("Español".length - 1, range?.last ?: -1)
    }

    @Test
    fun `original range maps a mid-string match without shifting`() {
        val title = "Chinese (Traditional, Taiwan)"
        val norm = normalizeWithMap(title)
        val range = norm.originalRange(normalizeQuery("TAIWAN"))
        val start = title.indexOf("Taiwan")
        assertEquals(start, range?.first ?: -1)
        assertEquals(start + "Taiwan".length - 1, range?.last ?: -1)
    }

    @Test
    fun `original range is null for blank or missing queries`() {
        val norm = normalizeWithMap("Japanese")
        assertNull(norm.originalRange(null))
        assertNull(norm.originalRange(""))
        assertNull(norm.originalRange(normalizeQuery("korean")))
    }

    @Test
    fun `row matches both display title and endonym`() {
        val japanese = row("Japanese", "日本語")
        assertTrue(japanese.matches(normalizeQuery("japan")))
        assertTrue(japanese.matches(normalizeQuery("日本")))
        assertTrue(!japanese.matches(normalizeQuery("Spanish")))
    }
}
