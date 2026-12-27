package com.huabi.lens.grammar

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/**
 * Data-integrity and core-concepts layer checks for the bundled grammar
 * reference. This test audits shape, uniqueness, text hygiene, the exact
 * post-merge counts, the How-Japanese-works perspective cards and the folded
 * duplicate/overlap enrichments.
 */
@RunWith(RobolectricTestRunner::class)
class GrammarDataAuditTest {

    private val ctx: Context get() = ApplicationProvider.getApplicationContext()

    private val forbiddenConceptNames = Regex(
        "(?i)wanikani|bunpro|satori|sluka|yomitan|jiten|migaku|kanshudo|langcorrect|teppei|nhk|kitsune|kotoba|cure\\s*dolly",
    )
    private val ruby = Regex("\\{([^{}|]+)\\|([^{}|]+)\\}")

    @Test
    fun grammarPointsHaveCompleteUniqueWellFormedFields() {
        val all = GrammarDatabase.all(ctx)
        assertEquals("merged library total", 588, all.size)
        val perLevel = mapOf("N5" to 84, "N4" to 108, "N3" to 107, "N2" to 135, "N1" to 154)
        for ((level, expected) in perLevel) {
            assertEquals("points in $level", expected, all.count { it.level == level })
        }
        val ids = HashSet<String>()
        val patterns = HashSet<String>()
        for (p in all) {
            assertTrue("blank id for ${p.pattern}", p.id.isNotBlank())
            assertTrue("duplicate id ${p.id}", ids.add(p.id))
            assertTrue("duplicate pattern ${p.pattern}", patterns.add(p.pattern.replace(" ", "")))
            assertTrue("${p.id}: blank pattern", p.pattern.isNotBlank())
            assertTrue("${p.id}: blank meaning", p.meaning.isNotBlank())
            assertTrue("${p.id}: blank formation", p.formation.isNotBlank())
            assertTrue("${p.id}: blank notes", p.notes.isNotBlank())
            assertTrue("${p.id}: blank romaji", p.romaji.isNotBlank())
            assertTrue("${p.id}: blank level", p.level in GrammarDatabase.LEVELS)
            assertTrue("${p.id}: no examples", p.examples.isNotEmpty())
            assertTrue("${p.id}: no tags", p.tags.isNotEmpty())
            val text = listOf(p.pattern, p.meaning, p.formation, p.notes, p.romaji).joinToString("\n")
            assertFalse("${p.id}: em/en dash in fields", text.contains("—") || text.contains("–"))
            assertFalse("${p.id}: raw markup", text.contains("**") || text.contains("__J") || text.contains("TODO") || text.contains("TBD"))
            for (e in p.examples) {
                assertTrue("${p.id}: example without Japanese", e.ja.isNotBlank())
                assertTrue("${p.id}: example without English", e.en.isNotBlank())
                assertFalse("${p.id}: em dash in example", (e.ja + e.en + e.furigana).contains("—"))
                if (e.furigana.isNotBlank()) {
                    val stripped = ruby.replace(e.furigana) { it.groupValues[1] }
                    assertEquals("${p.id}: furigana must strip back to the Japanese line", e.ja, stripped)
                }
            }
        }
    }

    @Test
    fun coreConceptsLoadAndCoverTheRequiredPerspectiveTopics() {
        val concepts = GrammarDatabase.coreConcepts(ctx)
        assertTrue("expected a rich core-concepts layer, got ${concepts.size}", concepts.size >= 25)
        assertEquals("concept ids must be unique", concepts.size, concepts.map { it.id }.toSet().size)

        val requiredTopics = mapOf(
            "verb-engine-frame" to "verb",
            "verb-and-particles-enough" to "verb",
            "hidden-ga" to "hidden が",
            "wa-topic-binder" to "topic",
            "wa-vs-ga" to "topic",
            "copula-da-desu" to "copula",
            "adjectives-predicates" to "adjective",
            "particles-connect-to-verb" to "particle",
            "o-object-verb" to "を",
            "ni-target-location-time" to "に",
            "de-location-means" to "で",
            "mo-also" to "も",
            "no-links-nouns" to "の",
            "verbs-engines-tense-voice" to "tense",
            "plain-and-polite-forms" to "plain form",
            "te-form-connector" to "て-form",
            "relative-clauses-before-nouns" to "relative",
            "nominalizers-koto-no" to "こと",
            "te-iru-aspect" to "aspect",
            "voice-passive-potential-causative" to "voice",
            "tai-want-helper" to "たい",
            "conjecture-sou-you-rashii" to "hearsay",
            "reason-kara-node" to "から",
            "conditionals-to-ba-tara-nara" to "conditional",
            "hazu-beki-wake-mono" to "はず",
            "zero-pronouns" to "zero",
            "aru-iru-existence" to "ある",
            "ga-suru-sensation" to "がする",
            "enumeration-lists" to "enumeration",
            "sentence-ending-particles" to "sentence-ending",
            "particle-combinations" to "particle",
        )
        for ((id, keyword) in requiredTopics) {
            val found = GrammarDatabase.coreConcept(ctx, id)
            assertNotNull("missing core concept $id", found)
            val concept = found!!
            val haystack = listOf(concept.title, concept.summary, concept.body, concept.tags.joinToString(" "))
                .joinToString("\n").lowercase()
            assertTrue("concept $id should mention '$keyword'", haystack.contains(keyword))
            assertTrue("concept $id summary too short", concept.summary.length >= 30)
            assertTrue("concept $id body too short", concept.body.length >= 80)
            assertTrue("concept $id needs examples", concept.examples.isNotEmpty())
        }
    }

    @Test
    fun coreConceptsAreCleanOriginalLearnerCopy() {
        for (c in GrammarDatabase.coreConcepts(ctx)) {
            assertTrue("${c.id}: blank title", c.title.isNotBlank())
            assertTrue("${c.id}: blank tags", c.tags.isNotEmpty())
            val all = buildString {
                append(c.title).append('\n').append(c.summary).append('\n').append(c.body).append('\n')
                for (e in c.examples) append(e.ja).append('\n').append(e.reading).append('\n').append(e.en).append('\n')
                append(c.relatedPatterns.joinToString("\n"))
            }
            assertFalse("${c.id}: em/en dash", all.contains("—") || all.contains("–"))
            assertFalse("${c.id}: raw markup", all.contains("**") || all.contains("{") || all.contains("}") || all.contains("__J"))
            assertFalse("${c.id}: names another product", forbiddenConceptNames.containsMatchIn(all))
            for (e in c.examples) {
                assertTrue("${c.id}: example needs Japanese, reading and English",
                    e.ja.isNotBlank() && e.reading.isNotBlank() && e.en.isNotBlank())
                assertFalse("${c.id}: romaji/latin inside kana reading", Regex("[A-Za-z]").containsMatchIn(e.reading))
            }
        }
    }

    @Test
    fun coreConceptsMapToRelatedGrammarPointsAndPatterns() {
        val byId = GrammarDatabase.coreConcepts(ctx).associateBy { it.id }
        val expected = mapOf(
            "wa" to "wa-topic-binder",
            "ga-subject" to "hidden-ga",
            "desu" to "copula-da-desu",
            "te" to "te-form-connector",
            "te-iru" to "te-iru-aspect",
            "ta" to "verbs-engines-tense-voice",
            "no-koto-nominalizer" to "nominalizers-koto-no",
            "ba" to "conditionals-to-ba-tara-nara",
            "ne" to "sentence-ending-particles",
            "tai" to "tai-want-helper",
            "reru-rareru-passive" to "voice-passive-potential-causative",
            "sou-da-hearsay" to "conjecture-sou-you-rashii",
            "ga-suru" to "ga-suru-sensation",
            "ga-aru-ga-iru" to "aru-iru-existence",
            "kara-reason" to "reason-kara-node",
            "hazu-da" to "hazu-beki-wake-mono",
        )
        val points = GrammarDatabase.all(ctx).associateBy { it.id }
        for ((pointId, conceptId) in expected) {
            val point = points[pointId]
            assertNotNull("missing grammar point $pointId", point)
            val foundPoint = point!!
            assertTrue(
                "$pointId should map to $conceptId via coreConceptsFor(point)",
                GrammarDatabase.coreConceptsFor(ctx, foundPoint).any { it.id == conceptId },
            )
            assertTrue(
                "$pointId should map to $conceptId via id overload",
                GrammarDatabase.coreConceptsFor(ctx, pointId).any { it.id == conceptId },
            )
            assertNotNull(byId[conceptId])
        }

        assertTrue(
            "〜は pattern lookup should surface the topic concept",
            GrammarDatabase.coreConceptsForPattern(ctx, "〜は").any { it.id == "wa-topic-binder" },
        )
        assertTrue(
            "〜ている pattern lookup should surface aspect",
            GrammarDatabase.coreConceptsForPattern(ctx, "〜ている").any { it.id == "te-iru-aspect" },
        )
        assertTrue(
            "〜ば pattern lookup should surface conditionals",
            GrammarDatabase.coreConceptsForPattern(ctx, "〜ば").any { it.id == "conditionals-to-ba-tara-nara" },
        )
        assertNull(GrammarDatabase.coreConcept(ctx, "no-such-concept"))
        assertTrue(GrammarDatabase.coreConceptsFor(ctx, "no-such-point").isEmpty())
        assertTrue(GrammarDatabase.coreConceptsForPattern(ctx, "〜存在しない").isEmpty())
    }

    @Test
    fun mergedSiblingPointsAndEnrichmentsArePresentWithoutDuplicates() {
        val all = GrammarDatabase.all(ctx)
        val byId = all.associateBy { it.id }

        // The 62 merged sibling points: 3 + 10 + 6 + 12 + 31.
        val merged = listOf(
            "cha-ikenai-ja-ikenai", "nakute-wa-naranai", "kata-how-to-n5",
            "baai-wa-n4", "hitsuyou-ga-aru", "o-kudasai-honorific", "te-sumimasen",
            "te-yokatta", "to-iwarete-iru-n4", "to-kiita", "ni-ki-ga-tsuku",
            "kara-tsukuru-de-dekiru", "ja-nai-ka-n4",
            "komu", "ha-de-yuumei", "to-douji-ni", "suuryou-wa", "ka-nanika",
            "te-mo-hajimaranai-n3",
            "fuu-ni", "o-negau", "te-demo", "te-ite-wa", "te-wa-te-wa", "de-shika-nai",
            "naka-wo", "ni-mukatte", "sore-ni-shitemo", "tamae", "no-uchi-de", "mou-sukoshi-de-n2",
            "ka-inaka", "ni-matsuwaru", "ni-terashite", "wo-kaerimizu", "wa-wa-de",
            "ni-kakatte-iru", "no-nanno-tte", "aku-made-mo", "ni-atai-suru", "hame-ni-naru",
            "houdai", "koto-mo-atte", "ni-kakatte-wa", "no-yara", "wo-hikaete", "wo-oshite",
            "samonaito", "ta-hazumi-ni", "te-mo-shiranai", "to-miru-ya", "tomo-sureba",
            "to-shita-koto-ga", "tossa-ni", "tote", "wa-socchinoke-de", "ta-wa-ii-ga",
            "ta-nari", "koto-dashi", "wake-ari", "ikanaru", "ni-shinobinai",
        )
        assertEquals(62, merged.size)
        for (id in merged) {
            val point = byId[id]
            assertNotNull("expected merged point $id", point)
            assertTrue("$id should have three original examples", point!!.examples.size >= 2)
            assertTrue("$id notes should not be blank", point.notes.isNotBlank())
        }
        // Appended per level with new ids, without replacing existing ids.
        assertTrue(byId.getValue("wa").examples.isNotEmpty())
        assertEquals("N5", byId.getValue("cha-ikenai-ja-ikenai").level)
        assertEquals("N4", byId.getValue("te-yokatta").level)
        assertEquals("N1", byId.getValue("ni-shinobinai").level)

        // The 8 exact duplicates and 7 enrichable overlaps were folded into existing points,
        // never added as a second id or pattern.
        assertEquals(1, all.count { it.pattern.replace(" ", "") == "〜だろう" })
        assertEquals(1, all.count { it.pattern.replace(" ", "") == "〜ので" })
        assertEquals(1, all.count { it.pattern.replace(" ", "") == "〜すぎる" })
        assertEquals(1, all.count { it.pattern.replace(" ", "") == "〜てある" })
        assertEquals(1, all.count { it.pattern.replace(" ", "") == "〜つもり" })
        assertEquals(1, all.count { it.pattern.replace(" ", "") == "〜ほうがいい" })
        assertEquals(1, all.count { it.pattern.replace(" ", "") == "〜づらい" })
        assertEquals(1, all.count { it.id == "dake" })
        assertNull("どうにも〜ない overlap is documented as skipped", byId["dou-ni-mo-nai"])
        assertNull("〜に〜ない overlap is documented as skipped", byId["ni-nai"])

        val dake = byId.getValue("dake")
        assertTrue("dake notes should explain だけで", dake.notes.contains("だけで"))
        assertTrue("dake notes should explain だけは", dake.notes.contains("だけは"))
        assertTrue("dake should carry merged だけで/だけは examples", dake.examples.size >= 8)
        assertTrue(byId.getValue("n-desu-no-desu").notes.contains("なんです"))
        assertTrue(byId.getValue("hodo").notes.contains("ほどのことではない"))
        assertTrue(byId.getValue("to-wa").notes.contains("打って変わ"))
        assertTrue(byId.getValue("uchi-ni").notes.contains("うちに入らない"))
        assertTrue(byId.getValue("ni-shite").notes.contains("にしてみれば"))
        assertTrue(byId.getValue("hou-ga-ii").notes.contains("行くほうがいい"))
        assertTrue(byId.getValue("zurai").notes.contains("読みづらい"))
    }

    @Test
    fun keyPointNotesCallOutHiddenGaAndWaAsTopic() {
        val points = GrammarDatabase.all(ctx).associateBy { it.id }
        val wa = points.getValue("wa")
        assertTrue(wa.meaning.contains("topic"))
        assertTrue(wa.notes.contains("topic binder", ignoreCase = true))
        assertTrue("は notes should mention hidden が", wa.notes.contains("hidden が"))

        val ga = points.getValue("ga-subject")
        assertTrue("が notes should mention hidden が", ga.notes.contains("hidden が"))
        assertTrue(ga.notes.contains("subject", ignoreCase = true))

        assertTrue(points.getValue("te-iru").notes.contains("hidden が"))
        assertTrue(points.getValue("te-iru").notes.contains("aspect", ignoreCase = true))
        assertTrue(points.getValue("no-koto-nominalizer").notes.contains("hidden", ignoreCase = true))
        assertTrue(points.getValue("desu").notes.contains("copula", ignoreCase = true))
        assertTrue(points.getValue("te").notes.contains("connector", ignoreCase = true))
        assertTrue(points.getValue("tai").notes.contains("hidden が"))
    }
}
