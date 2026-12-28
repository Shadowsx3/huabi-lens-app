package com.huabi.lens.language

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.text.Normalizer
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit

/**
 * Pure-JVM real-world robustness pins for [MaximalMatchThaiSegmenter] /
 * [ThaiWordTrie]: combining marks, ๆ, ฯ, Thai digits, mixed Latin/ASCII
 * digits, NFKC-decomposed SARA AM, blank input, long lines, concurrent use and
 * the degraded empty-trie behavior when the pack's wordlist is absent.
 */
class ThaiSegmenterRobustnessTest {

    private val words = listOf(
        "สวัสดี", "ครับ", "ผม", "ชื่อ", "สมชาย",
        "วันนี้", "อากาศ", "ดี", "มาก", "ดีมาก",
        "ฉัน", "รัก", "เธอ", "กิน", "ข้าว", "ไป", "มา", "คน", "ที่", "ไม่",
        "ราคา", "บาท", "เท่านั้น", "ร้าน", "เปิด", "เวลา", "โมง", "เช้า",
        "น้ำ", "แม่น้ำ", "ความสุข", "กรุงเทพ", "กรุงเทพฯ", "มหานคร",
        "บันทึก", "เกม", "ใหม่",
    )
    private val seg = MaximalMatchThaiSegmenter(ThaiWordTrie.of(words))

    @Test fun `realistic greeting sentence segments into dictionary words`() {
        assertEquals(
            listOf("สวัสดี", "ครับ", "ผม", "ชื่อ", "สมชาย"),
            seg.segment("สวัสดีครับผมชื่อสมชาย"),
        )
        assertEquals(
            listOf("ฉัน", "รัก", "เธอ"),
            seg.segment("ฉันรักเธอ"),
        )
    }

    @Test fun `repetition mark mai yamok is never dropped or fused wrongly`() {
        val out = seg.segment("ฉันรักเธอมากๆ")
        assertEquals(listOf("ฉัน", "รัก", "เธอ", "มาก", "ๆ"), out)
        assertEquals("ฉันรักเธอมากๆ", out.joinToString(""))
        // ๆ is not a lookup token; มาก still is.
        assertEquals(listOf("ฉัน", "รัก", "เธอ", "มาก"), out.filter(::isThaiLookupWorthy))

        // Alone, ๆ and a run of only ๆ still reconstruct and yield no lookup token.
        val onlyMark = seg.segment("ๆๆ")
        assertEquals("ๆๆ", onlyMark.joinToString(""))
        assertTrue(onlyMark.none(::isThaiLookupWorthy))
    }

    @Test fun `paiyannoi is kept with its word when known and split off when not`() {
        assertEquals(listOf("กรุงเทพฯ"), seg.segment("กรุงเทพฯ"))
        val withoutCompound = MaximalMatchThaiSegmenter(ThaiWordTrie.of(listOf("กรุงเทพ")))
        val out = withoutCompound.segment("กรุงเทพฯ")
        assertEquals(listOf("กรุงเทพ", "ฯ"), out)
        assertEquals("กรุงเทพฯ", out.joinToString(""))
        assertEquals(listOf("กรุงเทพ"), out.filter(::isThaiLookupWorthy))

        // ฯลฯ (etc.) contains a consonant so it stays a single lookup token, not a crash.
        val etCetera = withoutCompound.segment("ฯลฯ")
        assertEquals("ฯลฯ", etCetera.joinToString(""))
    }

    @Test fun `thai digits are separated from surrounding words and dropped from lookups`() {
        val out = seg.segment("ราคา๒๕๐บาท")
        assertEquals(listOf("ราคา", "๒๕๐", "บาท"), out)
        assertEquals("ราคา๒๕๐บาท", out.joinToString(""))
        assertEquals(listOf("ราคา", "บาท"), out.filter(::isThaiLookupWorthy))

        // Thai digits alone carry no lookup token.
        val digitsOnly = seg.segment("๑๒๓")
        assertEquals("๑๒๓", digitsOnly.joinToString(""))
        assertTrue(digitsOnly.none(::isThaiLookupWorthy))
    }

    @Test fun `mixed english numbers and punctuation reconstruct verbatim`() {
        val text = "ฉันรักabc123! ราคา1,250บาท"
        val out = seg.segment(text)
        assertEquals("ฉันรักabc123! ราคา1,250บาท", out.joinToString(""))
        assertEquals(listOf("ฉัน", "รัก", "ราคา", "บาท"), out.filter(::isThaiLookupWorthy))
        // ASCII digits and punctuation stay grouped as non-Thai runs.
        assertTrue("123" in out)
        assertTrue("1,250" in out)
        assertTrue("abc" in out)
    }

    @Test fun `blank and whitespace-only input produce no lookup tokens`() {
        assertEquals(emptyList<String>(), seg.segment(""))
        val spaces = seg.segment("   ")
        assertEquals("   ", spaces.joinToString(""))
        assertTrue(spaces.none(::isThaiLookupWorthy))

        val mixed = seg.segment(" \n\t ")
        assertEquals(" \n\t ", mixed.joinToString(""))
        assertTrue(mixed.none(::isThaiLookupWorthy))
    }

    @Test fun `decomposed sara am from NFKC still matches the composed word`() {
        val decomposed = Normalizer.normalize("น้ำ", Normalizer.Form.NFKC)
        assertTrue(decomposed != "น้ำ")
        assertEquals(listOf(decomposed), seg.segment(decomposed))
        assertEquals(listOf("น้ำ"), seg.segment("น้ำ"))
        // And the decomposed surface is a verbatim substring of the input.
        assertTrue(decomposed.contains(seg.segment(decomposed).single()))

        val sentence = "แม่น้ำ" + "ไหล" // unknown run after a known word
        val out = seg.segment(sentence)
        assertEquals(sentence, out.joinToString(""))
        assertEquals("แม่น้ำ", out.first())
    }

    @Test fun `unknown words stay whole runs under an empty trie`() {
        // Missing / unreadable words.txt degrades to an empty trie: the engine
        // should emit whole non-dictionary runs, never crash or lose text.
        val degraded = MaximalMatchThaiSegmenter(ThaiWordTrie.of(emptyList()))
        val text = "สวัสดีครับผมชื่อสมชาย"
        val out = degraded.segment(text)
        assertEquals(listOf(text), out)
        assertTrue(out.first().let(::isThaiLookupWorthy))

        val mixed = degraded.segment("ฉันabc123")
        assertEquals("ฉันabc123", mixed.joinToString(""))
        assertEquals(listOf("ฉัน"), mixed.filter(::isThaiLookupWorthy))
    }

    @Test fun `corrupt wordlist lines are ignored`() {
        // Whitespace-containing headword phrases, BOM/comment lines, controls,
        // and zero-width junk must not create cross-space or invisible tokens.
        val trie = ThaiWordTrie.of(
            listOf(
                "",
                "  ",
                "\uFEFFน้ำ",
                "# comment",
                "ข้าว ปลา",
                "กิ\u200Bน",
                "กิน\n",
                "เกม",
                "กิน",
            ),
        )
        val s = MaximalMatchThaiSegmenter(trie)
        assertEquals(listOf("น้ำ"), s.segment("น้ำ"))
        assertEquals(listOf("กิน"), s.segment("กิน"))
        // "ข้าว ปลา" was skipped as a phrase, so space splits the words.
        val spaced = s.segment("ข้าว ปลา")
        assertEquals("ข้าว ปลา", spaced.joinToString(""))
        assertFalse(spaced.any { it.contains(' ') && isThaiLookupWorthy(it) })
    }

    @Test fun `very long unspaced line segments without stack or time blowup`() {
        val unit = "ฉันรักเธอ"
        val text = unit.repeat(500)
        val out = seg.segment(text)
        assertEquals(text, out.joinToString(""))
        assertEquals(unit.repeat(500).length, text.length)
        assertEquals(1500, out.size) // 3 dictionary words x 500
        assertTrue(out.all { it in listOf("ฉัน", "รัก", "เธอ") })
    }

    @Test fun `shared segmenter and trie are thread-safe`() {
        val inputs = listOf(
            "สวัสดีครับผมชื่อสมชาย" to listOf("สวัสดี", "ครับ", "ผม", "ชื่อ", "สมชาย"),
            "ฉันรักabc123! ราคา1,250บาท" to seg.segment("ฉันรักabc123! ราคา1,250บาท"),
            "ราคา๒๕๐บาท" to listOf("ราคา", "๒๕๐", "บาท"),
            "ฉันรักเธอมากๆ" to listOf("ฉัน", "รัก", "เธอ", "มาก", "ๆ"),
        )
        val pool = Executors.newFixedThreadPool(4)
        try {
            val futures = (0 until 8).map {
                pool.submit(Runnable {
                    repeat(200) {
                        for ((input, expected) in inputs) {
                            assertEquals(expected, seg.segment(input))
                        }
                    }
                })
            }
            for (f in futures) f.get(30, TimeUnit.SECONDS)
        } finally {
            pool.shutdownNow()
        }
    }
}
