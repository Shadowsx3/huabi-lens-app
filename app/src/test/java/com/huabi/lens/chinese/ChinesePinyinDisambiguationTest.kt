package com.huabi.lens.chinese

import com.huabi.lens.language.HeteronymOccurrence
import com.huabi.lens.language.PinyinDisambiguator
import org.junit.Assert.assertEquals
import org.junit.Test

/**
 * Context-driven heteronym reading selection and the per-surface override
 * guard. Pure JVM: the engine hands in candidate readings and HanLP's
 * per-hanzi context syllables; nothing here needs Android or HanLP.
 */
class ChinesePinyinDisambiguationTest {

    @Test fun `the candidate matching the context tone wins`() {
        // 东西: dōng xi "thing" against dōng xī "east and west".
        assertEquals("dōng xi", PinyinDisambiguator.choose(listOf("dōng xī", "dōng xi"), listOf("dōng", "xi")))
        assertEquals("dōng xī", PinyinDisambiguator.choose(listOf("dōng xi", "dōng xī"), listOf("dōng", "xī")))
        // 还: hái "still" against huán "return".
        assertEquals("huán", PinyinDisambiguator.choose(listOf("hái", "huán"), listOf("huán")))
        // 长: cháng "long" against zhǎng "grow".
        assertEquals("zhǎng", PinyinDisambiguator.choose(listOf("cháng", "zhǎng"), listOf("zhǎng")))
        // 乐: lè "happy" against yuè "music".
        assertEquals("yuè", PinyinDisambiguator.choose(listOf("lè", "yuè"), listOf("yuè")))
        // 重: zhòng "heavy" against chóng "again".
        assertEquals("chóng", PinyinDisambiguator.choose(listOf("zhòng", "chóng"), listOf("chóng")))
        // 行: xíng "walk" against háng "row" in 银行.
        assertEquals("háng", PinyinDisambiguator.choose(listOf("xíng", "háng"), listOf("háng")))
        // 长 in 长大 is zhǎng dà, not cháng dà.
        assertEquals("zhǎng dà", PinyinDisambiguator.choose(listOf("cháng dà", "zhǎng dà"), listOf("zhǎng", "dà")))
    }

    @Test fun `tone-exact match dominates a toneless match and ties keep the default`() {
        assertEquals("shì", PinyinDisambiguator.choose(listOf("shí", "shì"), listOf("shì")))
        // Both candidates match the bare syllables; the earlier default stays.
        assertEquals("shí", PinyinDisambiguator.choose(listOf("shí", "shì"), listOf("shǐ")))
        assertEquals("lǜ", PinyinDisambiguator.choose(listOf("lǜ", "shuài"), listOf("lǜ")))
        assertEquals("nǚ", PinyinDisambiguator.choose(listOf("nǚ", "rǔ"), listOf("nǚ")))
    }

    @Test fun `a candidate with the wrong syllable count is skipped and a total miss falls back`() {
        assertEquals(
            "dōng xī",
            PinyinDisambiguator.choose(listOf("dōng xī", "dōng xi ér"), listOf("dōng", "xī")),
        )
        assertEquals("cháng", PinyinDisambiguator.choose(listOf("cháng", "zhǎng"), listOf("xìng")))
        assertEquals("dōng xī", PinyinDisambiguator.choose(listOf("dōng xī", "dōng xi"), emptyList()))
        assertEquals("", PinyinDisambiguator.choose(emptyList(), listOf("dōng")))
        assertEquals("yín háng", PinyinDisambiguator.choose(listOf("yín háng"), listOf("yín", "háng")))
    }

    private fun occ(
        surface: String,
        candidates: List<String>,
        context: List<String>?,
        standalone: List<String>? = null,
    ) = HeteronymOccurrence(surface, candidates, context, standalone)

    @Test fun `agreeing occurrences are corrected once per surface`() {
        assertEquals(
            mapOf("还" to "huán"),
            PinyinDisambiguator.resolveOverrides(listOf(occ("还", listOf("hái", "huán"), listOf("huán")))),
        )
        assertEquals(
            mapOf("長" to "zhǎng"),
            PinyinDisambiguator.resolveOverrides(listOf(
                occ("長", listOf("cháng", "zhǎng"), listOf("zhǎng")),
                occ("長", listOf("cháng", "zhǎng"), listOf("zhǎng")),
            )),
        )
        assertEquals(
            mapOf("東西" to "dōng xi"),
            PinyinDisambiguator.resolveOverrides(listOf(
                occ("東西", listOf("dōng xī", "dōng xi"), listOf("dōng", "xi")),
            )),
        )
    }

    @Test fun `disagreeing or unresolvable occurrences suppress the surface`() {
        assertEquals(
            emptyMap<String, String>(),
            PinyinDisambiguator.resolveOverrides(listOf(
                occ("还", listOf("hái", "huán"), listOf("huán")),
                occ("还", listOf("hái", "huán"), listOf("hái")),
            )),
        )
        assertEquals(
            emptyMap<String, String>(),
            PinyinDisambiguator.resolveOverrides(listOf(
                occ("还", listOf("hái", "huán"), listOf("huán")),
                occ("还", listOf("hái", "huán"), null),
            )),
        )
        // A third agreeing occurrence does not resurrect a suppressed surface.
        assertEquals(
            emptyMap<String, String>(),
            PinyinDisambiguator.resolveOverrides(listOf(
                occ("还", listOf("hái", "huán"), listOf("huán")),
                occ("还", listOf("hái", "huán"), null),
                occ("还", listOf("hái", "huán"), listOf("huán")),
            )),
        )
    }

    @Test fun `a context equal to the word's standing reading keeps the default`() {
        // 东西 leads with dōng xi "thing"; HanLP's standalone reading dōng xī
        // is no evidence that this occurrence is "east and west".
        assertEquals(
            emptyMap<String, String>(),
            PinyinDisambiguator.resolveOverrides(listOf(
                occ("东西", listOf("dōng xi", "dōng xī"), context = listOf("dōng", "xī"), standalone = listOf("dōng", "xī")),
            )),
        )
        // The table's default for 结果 is jié guǒ, but HanLP standing reads
        // jiē guǒ: only a phrase the sentence changed counts as a correction.
        assertEquals(
            emptyMap<String, String>(),
            PinyinDisambiguator.resolveOverrides(listOf(
                occ("结果", listOf("jié guǒ", "jiē guǒ"), context = listOf("jiē", "guǒ"), standalone = listOf("jiē", "guǒ")),
            )),
        )
        // 还 before 钱: HanLP's phrase 还钱 reads huán where the word alone is
        // hái, so the sentence changed it.
        assertEquals(
            mapOf("还" to "huán"),
            PinyinDisambiguator.resolveOverrides(listOf(
                occ("还", listOf("hái", "huán"), context = listOf("huán"), standalone = listOf("hái")),
            )),
        )
        // With no named default every context counts (於 under Simplified).
        assertEquals(
            mapOf("於" to "yú"),
            PinyinDisambiguator.resolveOverrides(listOf(
                occ("於", listOf("wū", "yú"), context = listOf("yú"), standalone = null),
            )),
        )
    }

    @Test fun `no override when context is the default and unambiguous surfaces are ignored`() {
        assertEquals(
            emptyMap<String, String>(),
            PinyinDisambiguator.resolveOverrides(listOf(
                occ("东西", listOf("dōng xī", "dōng xi"), listOf("dōng", "xī")),
                occ("银行", listOf("yín háng"), listOf("yín", "háng")),
            )),
        )
    }
}
