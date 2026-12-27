package com.huabi.lens

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import com.huabi.lens.grammar.GrammarDatabase
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/**
 * The bundled OpenJLPT grammar database: every asset loads, search finds by
 * pattern/meaning, and sentence matching gives clean, non-overlapping hints.
 */
@RunWith(RobolectricTestRunner::class)
class GrammarDatabaseTest {

    private val ctx: Context get() = ApplicationProvider.getApplicationContext()

    @Test
    fun loadsAll588PointsAcrossFiveLevels() {
        val all = GrammarDatabase.all(ctx)
        assertEquals(588, all.size)
        for (level in listOf("N5", "N4", "N3", "N2", "N1")) {
            assertTrue("missing level $level", all.any { it.level == level && it.meaning.isNotBlank() })
        }
        val n5 = all.first { it.id == "wa" }
        assertEquals("〜は", n5.pattern)
        assertTrue(n5.meaning.contains("topic"))
        assertTrue(n5.examples.isNotEmpty())
        assertTrue(n5.formation.isNotBlank())
    }

    @Test
    fun searchMatchesMeaningPatternAndFiltersByLevel() {
        val byMeaning = GrammarDatabase.search(ctx, "permission")
        assertTrue(byMeaning.any { it.pattern.contains("てもいい") })
        val byPattern = GrammarDatabase.search(ctx, "てください")
        assertEquals("〜てください", byPattern.first().pattern)
        val n1 = GrammarDatabase.search(ctx, "がてら", level = "N1")
        assertTrue(n1.any { it.pattern.contains("がてら") })
        assertTrue(n1.all { it.level == "N1" })
    }

    @Test
    fun sentenceMatchingFindsCorePatternsWithoutNoise() {
        val teKudasai = GrammarDatabase.matchSentence(ctx, "食べてください。").map { it.pattern }
        assertTrue(teKudasai.any { it.contains("てください") })
        assertFalse(teKudasai.any { it.contains("くて") })

        val desu = GrammarDatabase.matchSentence(ctx, "私は学生です。").map { it.pattern }
        assertTrue(desu.any { it.contains("です") })
        // Bare particles are left to the Grammar guide and must not fire here.
        assertFalse(desu.any { it == "〜は" })

        val teMoi = GrammarDatabase.matchSentence(ctx, "読んでもいいですか。").map { it.pattern }
        assertTrue(teMoi.any { it.contains("てもいい") })
        // "でも (suggestion)" overlaps the stronger てもいい match and is dropped.
        assertFalse(teMoi.any { it.contains("suggestion") || it == "〜でも（suggestion）" })
    }

    @Test
    fun sentenceMatchingHandlesPoliteVariants() {
        val kotoGaDekiru = GrammarDatabase.matchSentence(ctx, "日本語を勉強することができます。")
            .map { it.pattern }
        assertTrue(kotoGaDekiru.any { it.contains("ことができる") })

        val taKotoGaAru = GrammarDatabase.matchSentence(ctx, "行ったことがあります。")
            .map { it.pattern }
        assertTrue(taKotoGaAru.any { it.contains("たことがある") })
    }

    @Test
    fun annotationsAreReadyForWordCards() {
        val lines = GrammarDatabase.annotationsFor(ctx, "まだ食べていない。")
        assertTrue(lines.any { it.contains("まだ〜ていない") && it.contains("(N5)") })
    }
}
