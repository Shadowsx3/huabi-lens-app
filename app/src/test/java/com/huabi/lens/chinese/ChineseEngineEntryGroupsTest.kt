package com.huabi.lens.chinese

import com.huabi.lens.language.CedictLine
import com.huabi.lens.language.ChineseEntryGroups
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.Locale

/**
 * [ChineseEntryGroups] for Simplified and Traditional readers: one entry per
 * reading and displayed form, hint selection by tone-marked or numbered
 * reading, cross-reference pruning and gloss citation formatting. Pure JVM,
 * no database.
 */
class ChineseEngineEntryGroupsTest {

    private fun line(
        id: Long,
        reading: String,
        simplified: String,
        traditional: String? = null,
        glosses: List<String>,
        freq: Int = 71,
        common: Boolean = true,
    ) = CedictLine(
        id = id, freqScore = freq, isCommon = common, reading = reading,
        simplified = simplified, traditional = traditional, pos = "", glosses = glosses, misc = emptyList(),
    )

    private fun lead(vararg rows: Pair<String, String>): (String) -> String? = mapOf(*rows)::get

    private val dongxi = listOf(
        line(41964, "dong1 xi1", "东西", "東西", listOf("east and west"), freq = 64),
        line(41965, "dong1 xi5", "东西", "東西", listOf("thing", "stuff"), freq = 64),
    )

    private val li = listOf(
        line(71264, "li3", "里", "裏", listOf("variant of 裡|里[li3]")),
        line(71416, "li3", "里", "裡", listOf("lining", "interior", "inside", "internal", "also written 裏|里[li3]")),
        line(80257, "Li3", "里", null, listOf("Li (surname)")),
        line(80258, "li3", "里", null, listOf("li, ancient measure of length, approx. 500 m", "neighborhood")),
    )

    @Test fun `Traditional reader gets Traditional headwords while keeping Simplified lookup forms`() {
        val groups = ChineseEntryGroups.groups(dongxi, "東西", preferTraditional = true, leadReading = lead("东西" to "dong1 xi5"))
        assertEquals(listOf("dōng xi", "dōng xī"), groups.map { it.reading })
        assertEquals(listOf("東西", "東西"), groups.map { it.displayedForm })
        assertEquals(listOf("東西", "东西"), groups[0].forms)
        val entry = ChineseEntryGroups.toEntry(groups[0])
        assertEquals("東西", entry.slug)
        assertEquals(listOf("東西", "东西"), entry.headwords.map { it.written })
        assertEquals(listOf("dōng xi", "dōng xi"), entry.headwords.map { it.reading })
        assertEquals(listOf("thing", "stuff"), entry.senses.single().targetDefinitions)
        assertEquals(3, entry.freqScore)
        assertEquals(true, entry.isCommon)
    }

    @Test fun `Simplified reader merges the traditional forms of one reading into one entry`() {
        val groups = ChineseEntryGroups.groups(li, "里", preferTraditional = false)
        assertEquals(listOf("lǐ", "Lǐ"), groups.map { it.reading })
        assertEquals(listOf("里", "里"), groups.map { it.displayedForm })
        assertEquals(listOf("里", "裏", "裡"), groups[0].forms)
        // The cross-reference line is dropped; the two defining lines remain.
        assertEquals(listOf(71416L, 80258L), groups[0].lines.map { it.id })
        assertEquals(
            listOf("lining", "li, ancient measure of length, approx. 500 m"),
            groups[0].lines.map { it.glosses.first() },
        )
        assertFalse(groups[0].isProperNoun)
        assertTrue(groups[1].isProperNoun)
    }

    @Test fun `Traditional reader keeps 裡 and 裏 as their own entries`() {
        val groups = ChineseEntryGroups.groups(li, "里", preferTraditional = true)
        assertEquals(listOf("里", "裡", "裏", "里"), groups.map { it.displayedForm })
        assertEquals(listOf("lǐ", "lǐ", "lǐ", "Lǐ"), groups.map { it.reading })
        // Tapped 里 is its own word; 裡 defines "lining"; 裏 only cross-refers.
        assertEquals(listOf(80258L), groups[0].lines.map { it.id })
        assertEquals(listOf("裡", "里"), groups[1].forms)
        assertEquals(listOf(71264L), groups[2].lines.map { it.id })
        assertTrue(groups[2].lines.all { it.glosses.single().startsWith("variant of ") })
    }

    @Test fun `a numbered or tone-marked hint picks the matching reading group`() {
        val groups = ChineseEntryGroups.groups(dongxi, "东西", preferTraditional = false, leadReading = lead("东西" to "dong1 xi5"))
        assertEquals(0, ChineseEntryGroups.hintedIndex(groups, "dōng xi"))
        assertEquals(0, ChineseEntryGroups.hintedIndex(groups, "dong1 xi5"))
        assertEquals(1, ChineseEntryGroups.hintedIndex(groups, "dōng xī"))
        assertEquals(1, ChineseEntryGroups.hintedIndex(groups, "dong1 xi1"))
        assertEquals(1, ChineseEntryGroups.hintedIndex(groups, "dong1xi1"))
        assertEquals(null, ChineseEntryGroups.hintedIndex(groups, "dong1 xi2"))
        assertEquals(null, ChineseEntryGroups.hintedIndex(groups, null))
        assertEquals(null, ChineseEntryGroups.hintedIndex(groups, ""))
    }

    @Test fun `other readings leave out variants whose pinyin is the same word`() {
        val simplified = ChineseEntryGroups.groups(li, "里", preferTraditional = false)
        assertEquals(setOf("Lǐ"), ChineseEntryGroups.otherReadings(simplified, 0))
        assertEquals(setOf("lǐ"), ChineseEntryGroups.otherReadings(simplified, 1))
        val traditional = ChineseEntryGroups.groups(li, "里", preferTraditional = true)
        assertEquals(setOf("Lǐ"), ChineseEntryGroups.otherReadings(traditional, 0))
        assertEquals(setOf("Lǐ"), ChineseEntryGroups.otherReadings(traditional, 1))
        assertEquals(setOf("Lǐ"), ChineseEntryGroups.otherReadings(traditional, 2))
        val thingFirst = ChineseEntryGroups.groups(dongxi, "東西", preferTraditional = true, leadReading = lead("东西" to "dong1 xi5"))
        assertEquals(listOf("dōng xi", "dōng xī"), ChineseEntryGroups.candidateReadings(thingFirst))
        assertEquals(setOf("dōng xī"), ChineseEntryGroups.otherReadings(thingFirst, 0))
        assertEquals(setOf("dōng xi"), ChineseEntryGroups.otherReadings(thingFirst, 1))
    }

    @Test fun `a traditional-only word with several readings orders by frequency`() {
        // 著 as a Traditional reader writes both the particle (着 zhe) and
        // 著 zhù; the commoner written word leads.
        val zhu = listOf(
            line(69030, "zhe5", "着", "著", listOf("aspect particle indicating action in progress or ongoing state"), freq = 73),
            line(69032, "zhu4", "著", null, listOf("to make known", "to show"), freq = 56),
        )
        val groups = ChineseEntryGroups.groups(zhu, "著", preferTraditional = true)
        assertEquals(listOf("zhe", "zhù"), groups.map { it.reading })
        assertEquals(listOf(69030L, 69032L), groups.map { it.packId })
        assertEquals(listOf("著", "着"), groups[0].forms)
        assertEquals(listOf("著"), groups[1].forms)
        assertEquals("aspect particle indicating action in progress or ongoing state", groups[0].lines.single().glosses.single())
    }

    @Test fun `gloss citations convert numbered pinyin inside brackets only`() {
        val hebei = listOf(
            line(1001, "He2 bei3 sheng3", "河北省", "河北省", listOf("Hebei Province, capital of Hebei Province 河北省[He2 bei3 sheng3] in China")),
        )
        val entry = ChineseEntryGroups.toEntry(ChineseEntryGroups.groups(hebei, "河北省", false).single())
        assertTrue(entry.senses.single().targetDefinitions.single().endsWith("河北省[Hé běi shěng] in China"))
        assertEquals(listOf("Hé běi shěng"), entry.headwords.map { it.reading }.distinct())
    }

    @Test fun `character groups keep the written character and lead with the word's reading`() {
        val sha = listOf(
            line(46766, "Sha1", "沙", glosses = listOf("surname Sha"), freq = 47, common = false),
            line(46767, "sha1", "沙", glosses = listOf("granule", "sand", "CL:粒[li4]"), freq = 47, common = false),
            line(46768, "sha4", "沙", glosses = listOf("(dialect) to sift; to sieve"), freq = 47, common = false),
        )
        val lookup = ChineseEntryGroups.groups(sha, "沙", false)
        assertEquals(listOf("shā", "shà", "Shā"), lookup.map { it.reading })
        assertEquals(listOf("shà", "shā", "Shā"), ChineseEntryGroups.characterGroups(lookup, listOf("shà")).map { it.reading })
        assertEquals(listOf("shà", "shā", "Shā"), ChineseEntryGroups.characterGroups(lookup, listOf("sha4")).map { it.reading })
        assertEquals(lookup.map { it.displayedForm }, ChineseEntryGroups.characterGroups(lookup, listOf("zzz")).map { it.displayedForm })
        // A Traditional reader's 里 row is 里, not 裡/裏.
        val traditional = ChineseEntryGroups.characterGroups(ChineseEntryGroups.groups(li, "里", true), listOf("lǐ"))
        assertEquals(listOf("里", "里"), traditional.map { it.displayedForm })
        assertEquals(listOf("lǐ", "Lǐ"), traditional.map { it.reading })
        // A word's reading is matched case-insensitively for a compound's capital.
        val xing = listOf(
            line(90001, "hang2", "行", glosses = listOf("row"), freq = 70),
            line(90003, "xing2", "行", glosses = listOf("to walk"), freq = 70),
        )
        val xingGroups = ChineseEntryGroups.groups(xing, "行", false)
        assertEquals(listOf("háng", "xíng"), ChineseEntryGroups.characterGroups(xingGroups, listOf("Háng")).map { it.reading })
    }

    @Test fun `simplified lookup forms of a traditional group do not pollute its Hanzi row`() {
        // 乾 is both a simplified character (the trigram) and the traditional
        // form of 干 "dry"; a Traditional reader's row for 乾 holds both.
        val qian = listOf(
            line(3060, "Gan1", "干", "乾", listOf("surname Gan"), freq = 63),
            line(3061, "gan1", "干", "乾", listOf("dry", "dried food"), freq = 63),
            line(3062, "qian2", "乾", null, listOf("one of the Eight Trigrams 八卦[ba1 gua4]"), freq = 50),
        )
        val traditional = ChineseEntryGroups.groups(qian, "乾", true)
        assertEquals(listOf("gān", "qián", "Gān"), traditional.map { it.reading })
        assertEquals(listOf("乾", "乾", "乾"), traditional.map { it.displayedForm })
        val hans = ChineseEntryGroups.groups(qian, "乾", false)
        assertEquals(listOf("qián", "gān", "Gān"), hans.map { it.reading })
        assertEquals(listOf("乾", "干", "干"), hans.map { it.displayedForm })
    }

    @Test fun `group lookup by locale-independent lowercasing is stable`() {
        val original = Locale.getDefault()
        try {
            Locale.setDefault(Locale.forLanguageTag("tr-TR"))
            val groups = ChineseEntryGroups.groups(
                lines = listOf(
                    line(90001, "hang2", "行", glosses = listOf("row")),
                    line(90003, "xing2", "行", glosses = listOf("to walk")),
                ),
                surface = "行",
                preferTraditional = false,
            )
            assertEquals(listOf("háng", "xíng"), groups.map { it.reading })
            assertEquals(
                listOf("xíng", "háng"),
                ChineseEntryGroups.characterGroups(groups, listOf("XÍNG")).map { it.reading },
            )
        } finally {
            Locale.setDefault(original)
        }
    }
}
