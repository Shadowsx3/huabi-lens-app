package com.huabi.lens.grammar

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Catalog, shape and search checks for the pure-Kotlin Thai grammar library.
 * No Robolectric, no Android Context: everything here runs on a plain JVM.
 */
class ThaiGrammarDatabaseTest {

    private val thaiChar = Regex("[\\u0E01-\\u0E2E]")

    @Test
    fun allCoversEveryLevelWithCompleteOriginalContent() {
        val all = ThaiGrammarDatabase.all()
        assertTrue("Expected a substantial Thai guide, got ${all.size}", all.size in 45..70)
        assertEquals(ThaiGrammarDatabase.LEVELS.toSet(), all.map { it.level }.toSet())
        for (level in ThaiGrammarDatabase.LEVELS) {
            assertTrue("Expected multiple points at $level", all.count { it.level == level } >= 4)
        }
        assertTrue(all.all { it.language == "th" && it.langTag == "th" })
        assertTrue(all.all { it.anchor.isEmpty() })
        assertTrue(all.all { it.pattern.isNotBlank() && it.romaji.isNotBlank() })
        assertTrue(all.all { it.meaning.isNotBlank() && it.formation.isNotBlank() && it.notes.isNotBlank() })
        assertTrue(all.all { it.tags.isNotEmpty() })
        assertTrue(all.all { it.examples.isNotEmpty() })
        assertTrue(all.all { point ->
            point.examples.all { example ->
                example.ja.isNotBlank() && example.en.isNotBlank() && example.pinyin.isNotBlank() &&
                    example.furigana.isEmpty() && example.ja.any { c -> c in '\u0E01'..'\u0E2E' }
            }
        })
        assertEquals(all.size, all.map { it.id }.distinct().size)
        assertEquals(all.size, all.map { it.pattern }.distinct().size)
        assertTrue(all.all { it.id.startsWith("th-") })
        for (point in all) {
            val text = buildString {
                append(point.pattern).append('\n').append(point.meaning).append('\n')
                append(point.formation).append('\n').append(point.notes).append('\n').append(point.romaji)
                for (example in point.examples) {
                    append('\n').append(example.ja).append('\n').append(example.en).append('\n').append(example.pinyin)
                }
            }
            assertFalse("${point.id}: em dash in content", text.contains("—"))
            assertFalse("${point.id}: en dash in content", text.contains("–"))
            assertFalse("${point.id}: raw markup", text.contains("**") || text.contains("TODO") || text.contains("TBD"))
            // Examples must actually be Thai, not another language's script.
            assertTrue("${point.id}: example lacks Thai script", point.examples.any { thaiChar.containsMatchIn(it.ja) })
        }
    }

    @Test
    fun catalogCoversRequestedCoreAreas() {
        val ids = ThaiGrammarDatabase.all().map { it.id }.toSet()
        val required = listOf(
            "th-word-order-svo", "th-copula-pen", "th-copula-khue", "th-location-yuu", "th-possession-mii",
            "th-negation-mai", "th-negation-mai-dai", "th-negation-yang-mai", "th-negation-mai-chai",
            "th-negation-mai-mii", "th-never-mai-khoei",
            "th-polite-khrap", "th-polite-kha", "th-polite-na",
            "th-question-mai", "th-question-rue-plao", "th-question-or", "th-question-khrai",
            "th-question-arai", "th-question-nai", "th-question-muearai", "th-question-thammai",
            "th-question-yangrai", "th-question-thaorai", "th-tag-chai-mai",
            "th-classifier", "th-language-phasa",
            "th-future-cha", "th-progressive-kamlang", "th-completed-laew", "th-experience-khoei",
            "th-just-poeng", "th-request-dai-mai", "th-please-chuai-noi", "th-imperative-si",
            "th-prohibition-ya", "th-ability-dai", "th-desire-yaak", "th-obligation-tong",
            "th-should-khuan", "th-ability-samart", "th-conjunction-lae-kap", "th-but-dtae",
            "th-because-phro", "th-if-tha", "th-if-then-ko", "th-so-doi",
            "th-before-korn", "th-after-lang", "th-comparative-kwa", "th-superlative-thi-sut",
            "th-relative-thi", "th-passive-thuuk", "th-reciprocal-kan", "th-serial-verb",
            "th-complement-wa", "th-complement-hai", "th-causative-thamhai", "th-concessive-mae",
            "th-purpose-phuea", "th-only-thaonan", "th-since-tang-tae", "th-maybe-at",
            "th-probably-na-cha", "th-particle-ko", "th-which-sung", "th-not-only-mai-thiang",
            "th-as-soon-thanthi", "th-seem-du-muean",
        )
        val missing = required.filterNot { it in ids }
        assertTrue("Missing expected Thai grammar points: $missing", missing.isEmpty())
    }

    @Test
    fun searchFindsThaiPatternsRomanizationMeaningsAndLevels() {
        assertTrue(ThaiGrammarDatabase.search("ไม่").any { it.id == "th-negation-mai" })
        assertEquals("th-copula-pen", ThaiGrammarDatabase.search("เป็น").first().id)
        assertTrue(ThaiGrammarDatabase.search("mai dai").any { it.id == "th-negation-mai-dai" })
        assertTrue(ThaiGrammarDatabase.search("kamlang").any { it.id == "th-progressive-kamlang" })
        assertTrue(ThaiGrammarDatabase.search("khrap").any { it.id == "th-polite-khrap" })
        assertTrue(ThaiGrammarDatabase.search("passive").any { it.id == "th-passive-thuuk" })
        assertTrue(ThaiGrammarDatabase.search("classifier").any { it.id == "th-classifier" })
        assertTrue(ThaiGrammarDatabase.search("relative clause").any { it.id == "th-relative-thi" })

        val a1 = ThaiGrammarDatabase.search("particle", level = "A1")
        assertTrue(a1.isNotEmpty())
        assertTrue(a1.all { it.level == "A1" })

        val b2 = ThaiGrammarDatabase.search("", level = "B2")
        assertTrue(b2.any { it.id == "th-which-sung" })
        assertTrue(b2.all { it.level == "B2" })

        val all = ThaiGrammarDatabase.all()
        assertEquals(all.size, ThaiGrammarDatabase.search("").size)
        assertEquals(all.size, ThaiGrammarDatabase.search("", level = "not-a-level", limit = 500).size)
        assertEquals(3, ThaiGrammarDatabase.search("", limit = 3).size)
        assertEquals(2, ThaiGrammarDatabase.search("ไม่", limit = 2).size)
        assertTrue(ThaiGrammarDatabase.search("zzzzzz").isEmpty())
        assertTrue(ThaiGrammarDatabase.search("ไม่", level = "B2").all { it.level == "B2" })
    }

    @Test
    fun everyPointMatchesAtLeastOneOfItsOwnExamples() {
        val all = ThaiGrammarDatabase.all()
        for (point in all) {
            val hit = point.examples.any { example ->
                ThaiGrammarDatabase.matchSentence(example.ja, 12).any { it.id == point.id }
            }
            assertTrue("${point.id} (${point.level}) matches none of its own examples", hit)
        }
    }

    @Test
    fun levelsAreDeclaredInProgressionOrder() {
        assertEquals(listOf("A1", "A2", "B1", "B2"), ThaiGrammarDatabase.LEVELS)
        val firstLevels = ThaiGrammarDatabase.all().map { it.level }.distinct()
        // Catalog order walks A1 -> A2 -> B1 -> B2 without going backwards.
        val ranks = firstLevels.map { ThaiGrammarDatabase.LEVELS.indexOf(it) }
        assertEquals(ranks.sorted(), ranks)
    }
}
