package com.huabi.lens.ui.reader

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import com.huabi.lens.language.SourceLangId
import com.huabi.lens.reader.study.KnowledgeStatus
import com.huabi.lens.reader.study.WordKnowledgeStore
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

@RunWith(RobolectricTestRunner::class)
class ReaderPrefsRobolectricTest {

    private fun context(): Context = ApplicationProvider.getApplicationContext()

    @Test
    fun perBookAndGlobalSettingsPersist() {
        val prefs = ReaderPrefs(context())
        val updated = ReaderSettings(
            fontScale = 1.4f,
            lineHeightScale = 1.9f,
            typeface = ReaderTypeface.SANS,
            paper = ReaderPaper.SEPIA,
            furiganaVisible = false,
            keepScreenOn = false,
            imageFit = ReaderImageFit.FIT_WIDTH,
            rtlOverride = true,
            spreadEnabled = true,
        )
        val uniqueBook = "test-book-settings-${System.nanoTime()}"
        assertNull(prefs.loadForBook(uniqueBook))
        prefs.saveForBook(uniqueBook, updated)
        prefs.saveGlobal(updated)

        val loadedBook = prefs.loadForBook(uniqueBook)
        assertTrue(loadedBook != null)
        assertEquals(1.4f, loadedBook!!.fontScale, 0.0001f)
        assertEquals(1.9f, loadedBook.lineHeightScale, 0.0001f)
        assertEquals(ReaderTypeface.SANS, loadedBook.typeface)
        assertEquals(ReaderPaper.SEPIA, loadedBook.paper)
        assertFalse(loadedBook.furiganaVisible)
        assertFalse(loadedBook.keepScreenOn)
        assertEquals(ReaderImageFit.FIT_WIDTH, loadedBook.imageFit)
        assertEquals(true, loadedBook.rtlOverride)
        assertTrue(loadedBook.spreadEnabled)

        val loadedGlobal = prefs.loadGlobal()
        assertEquals(ReaderPaper.SEPIA, loadedGlobal.paper)
        assertEquals(ReaderTypeface.SANS, loadedGlobal.typeface)
        assertFalse(loadedGlobal.furiganaVisible)
    }

    @Test
    fun readingTipsSeenFlagPersistsAndCanReset() {
        val prefs = ReaderPrefs(context())
        prefs.resetTips()
        assertFalse(prefs.tipsSeen())
        prefs.markTipsSeen()
        assertTrue(prefs.tipsSeen())
        // A fresh store instance reads the persisted flag.
        assertTrue(ReaderPrefs(context()).tipsSeen())
        prefs.resetTips()
        assertFalse(ReaderPrefs(context()).tipsSeen())
        prefs.markTipsSeen()
    }

    @Test
    fun bookmarksToggleAndClearPerBook() {
        val prefs = ReaderPrefs(context())
        val book = "test-book-bookmarks-${System.nanoTime()}"
        assertTrue(prefs.bookmarks(book).isEmpty())
        assertFalse(prefs.isBookmarked(book, 3))

        assertEquals(setOf(3), prefs.toggleBookmark(book, 3))
        assertEquals(setOf(3, 7), prefs.toggleBookmark(book, 7))
        assertTrue(prefs.isBookmarked(book, 3))
        assertEquals(setOf(7), prefs.toggleBookmark(book, 3))
        assertFalse(prefs.isBookmarked(book, 3))

        val otherBook = "test-book-bookmarks-other-${System.nanoTime()}"
        assertTrue(prefs.bookmarks(otherBook).isEmpty())

        prefs.clearBookmarks(book)
        assertFalse(prefs.isBookmarked(book, 7))
        assertTrue(prefs.bookmarks(book).isEmpty())
    }

    @Test
    fun wordSaverStoresAndDetectsSavedWords() {
        val ctx = context()
        val suffix = System.nanoTime().toString()
        val model = ReaderLookupModels.buildModel(
            word = "単語$suffix",
            reading = "たんご",
            senses = listOf(ReaderSenseLine("noun", "test word")),
        )
        assertFalse(ReaderWordSaver.isSaved(ctx, model))
        ReaderWordSaver.save(ctx, model)
        assertTrue(ReaderWordSaver.isSaved(ctx, model))
        assertFalse(ReaderWordSaver.isSaved(ctx, model.copy(word = model.word + "x")))
    }

    @Test
    fun perBookLanguagePersistsChangesAndStaysIsolatedPerBook() {
        val prefs = ReaderPrefs(context())
        val suffix = System.nanoTime()
        val bookA = "test-book-language-a-$suffix"
        val bookB = "test-book-language-b-$suffix"
        assertNull(prefs.loadForBook(bookA))
        assertNull(prefs.loadForBook(bookB))

        prefs.saveForBook(
            bookA,
            ReaderSettings(fontScale = 1.3f, paper = ReaderPaper.SEPIA),
        )
        assertNull(prefs.loadForBook(bookA)?.bookLanguage)

        // Explicit per-book override persists and leaves the other book Auto.
        val storedA = prefs.loadForBook(bookA)!!
        prefs.saveForBook(bookA, storedA.copy(bookLanguage = SourceLangId.EN))
        assertEquals(SourceLangId.EN, prefs.loadForBook(bookA)?.bookLanguage)
        assertEquals(1.3f, prefs.loadForBook(bookA)!!.fontScale, 0.0001f)
        assertEquals(ReaderPaper.SEPIA, prefs.loadForBook(bookA)!!.paper)
        assertNull(prefs.loadForBook(bookB))

        // Changing the language replaces the previous override immediately.
        prefs.saveForBook(bookB, ReaderSettings(bookLanguage = SourceLangId.ZH_HANT))
        val changedA = prefs.loadForBook(bookA)!!.copy(bookLanguage = SourceLangId.KO)
        prefs.saveForBook(bookA, changedA)
        assertEquals(SourceLangId.KO, prefs.loadForBook(bookA)?.bookLanguage)
        assertEquals(SourceLangId.ZH_HANT, prefs.loadForBook(bookB)?.bookLanguage)

        // Switching back to Auto clears the override without touching the other book.
        prefs.saveForBook(bookA, prefs.loadForBook(bookA)!!.copy(bookLanguage = null))
        assertNull(prefs.loadForBook(bookA)?.bookLanguage)
        assertEquals(SourceLangId.ZH_HANT, prefs.loadForBook(bookB)?.bookLanguage)
    }

    @Test
    fun wordSaverUsesExplicitBookLanguageForStudyStore() {
        val ctx = context()
        val suffix = System.nanoTime().toString()
        val model = ReaderLookupModels.buildModel(
            word = "中文$suffix",
            reading = "zhōngwén",
            senses = listOf(ReaderSenseLine("noun", "Chinese language")),
        )
        ReaderWordSaver.save(ctx, model, SourceLangId.ZH)
        assertEquals(KnowledgeStatus.LEARNING, WordKnowledgeStore.status(ctx, "zh", model.word))
        assertEquals(KnowledgeStatus.NEW, WordKnowledgeStore.status(ctx, "ja", model.word))
    }
}
