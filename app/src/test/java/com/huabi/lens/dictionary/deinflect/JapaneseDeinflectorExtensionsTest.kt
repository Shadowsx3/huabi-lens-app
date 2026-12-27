package com.huabi.lens.dictionary.deinflect

import com.huabi.lens.language.InflectionTag
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Local deinflection extensions on top of the pinned Yomitan table: negative
 * stem + すぎる/そう, なくちゃ, progressive てら, classical べし, the pack's
 * "Suru precursor" POS spelling, and a few occurrence readings. The upstream
 * 1,411-case fixture stays the gate for the unmodified table
 * (JapaneseDeinflectorFixtureTest).
 */
class JapaneseDeinflectorExtensionsTest {

    private fun chainOf(word: String, term: String): List<String>? =
        JapaneseDeinflector.candidates(word).firstOrNull { it.text == term }?.transformKeys

    private fun tagsOf(word: String, term: String): List<InflectionTag>? =
        chainOf(word, term)?.mapNotNull(InflectionTag::fromKey)

    @Test
    fun `negative stem plus sugiru chains to the base word`() {
        assertEquals(listOf("negative", "-すぎる"), chainOf("食べなさすぎる", "食べる"))
        assertEquals(listOf(InflectionTag.NEGATIVE, InflectionTag.SUGIRU), tagsOf("食べなさすぎる", "食べる"))
        assertEquals(listOf("negative", "-すぎる"), chainOf("行かなさすぎる", "行く"))
        assertEquals(listOf("negative", "-すぎる"), chainOf("高くなさすぎる", "高い"))
        assertEquals(listOf("negative", "-過ぎる"), chainOf("食べなさ過ぎる", "食べる"))
        // Past/polite forms chain back from the inflected すぎる.
        assertEquals(
            listOf("negative", "-すぎる", "-た"),
            chainOf("食べなさすぎた", "食べる"),
        )
        assertTrue(JapaneseDeinflector.candidates("食べなさすぎます").any { it.text == "食べる" })
    }

    @Test
    fun `negative stem plus sou chains to the base word`() {
        assertEquals(listOf("negative", "-そう"), chainOf("食べなさそう", "食べる"))
        assertEquals(listOf(InflectionTag.NEGATIVE, InflectionTag.SOU), tagsOf("食べなさそう", "食べる"))
        assertEquals(listOf("negative", "-そう"), chainOf("行かなさそう", "行く"))
        assertEquals(listOf("negative", "-そう"), chainOf("高くなさそう", "高い"))
    }

    @Test
    fun `nakucha and tera contractions resolve`() {
        assertEquals(listOf("negative", "-なくちゃ"), chainOf("行かなくちゃ", "行く"))
        assertEquals(listOf(InflectionTag.NEGATIVE), tagsOf("行かなくちゃ", "行く"))
        assertEquals(listOf("negative", "-なくちゃ"), chainOf("食べなくちゃ", "食べる"))
        assertEquals(listOf("negative", "-なくちゃ"), chainOf("しなくちゃ", "する"))
        assertTrue(JapaneseDeinflector.candidates("行かなくっちゃ").any { it.text == "行く" })

        assertEquals(listOf("-て", "contraction -てら"), chainOf("見てら", "見る"))
        assertEquals(listOf(InflectionTag.TE), tagsOf("見てら", "見る"))
        assertEquals(listOf("-て", "contraction -てら"), chainOf("読んでら", "読む"))
        // 見てた still chains the ordinary way (no regression).
        assertTrue(JapaneseDeinflector.candidates("見てた").any { it.text == "見る" })
    }

    @Test
    fun `classical beshi forms resolve to the dictionary form`() {
        assertEquals(listOf("-べし"), chainOf("行くべし", "行く"))
        assertEquals(listOf("-べし"), chainOf("行くべき", "行く"))
        assertEquals(listOf("-べし"), chainOf("行くべく", "行く"))
        assertEquals(listOf("-べし"), chainOf("行くべからず", "行く"))
        assertEquals(listOf("-べし"), chainOf("食べるべき", "食べる"))
        assertEquals(listOf("-べし"), chainOf("すべき", "する"))
        assertEquals(listOf("-べし"), chainOf("為べき", "為る"))
        // No InflectionTag key exists for べし: the chain still resolves and
        // the unknown frame drops out of the displayed tag list.
        assertEquals(emptyList<InflectionTag>(), tagsOf("行くべし", "行く"))
        assertNull(chainOf("行くべし", "行か"))
    }

    @Test
    fun `suru precursor POS spelling carries the suru condition`() {
        assertEquals(
            JapaneseDeinflector.posFlags(listOf("Suru verb")),
            JapaneseDeinflector.posFlags(listOf("Suru precursor")),
        )
        // A suru candidate accepts a Suru precursor entry: すべき -> する.
        val hit = JapaneseDeinflector.candidates("すべき").first { it.text == "する" }
        assertEquals(
            JapaneseDeinflector.posFlags(listOf("Suru verb (special)")),
            JapaneseDeinflector.posFlags(listOf("Suru precursor")),
        )
        assertTrue(JapaneseDeinflector.accepts(hit, JapaneseDeinflector.posFlags(listOf("Suru precursor"))))
    }

    @Test
    fun `occurrence reading handles irregular and u-verb past forms`() {
        fun reading(surface: String, lemma: String, lemmaReading: String, vararg pos: String) =
            JapaneseDeinflector.occurrenceReading(
                surface, lemma, lemmaReading, JapaneseDeinflector.posFlags(pos.toList()),
            )
        assertEquals("いった", reading("行った", "行く", "いく", "Godan verb (iku)"))
        assertEquals("きいた", reading("聞いた", "聞く", "きく", "Godan verb (ku)"))
        assertEquals("とうた", reading("問うた", "問う", "とう", "Godan verb (u)"))
        assertEquals("こうた", reading("請うた", "請う", "こう", "Godan verb (u)"))
        assertEquals("たかかった", reading("高かった", "高い", "たかい", "I-adjective"))
        assertNull(reading("来た", "来る", "くる", "Kuru verb"))
    }
}
