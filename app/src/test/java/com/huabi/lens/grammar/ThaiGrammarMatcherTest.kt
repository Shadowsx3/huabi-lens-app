package com.huabi.lens.grammar

import com.huabi.lens.language.SourceLangId
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test

/**
 * Pure-JVM tests for Thai sentence analysis. Thai has no inter-word spaces, so
 * these tests pin the tokenizer/rule contract: realistic sentences match the
 * right construction, anchors are exact slices of the reader's text, particles
 * inside unrelated words do not fire, and nothing touches Android or a Context.
 */
class ThaiGrammarMatcherTest {

    private fun match(sentence: String, max: Int = 8): List<GrammarPoint> =
        ThaiGrammarDatabase.matchSentence(sentence, max)

    private fun ids(sentence: String, max: Int = 8): List<String> =
        match(sentence, max).map { it.id }

    private fun assertFinds(sentence: String, id: String, anchor: String? = null) {
        val found = match(sentence).firstOrNull { it.id == id }
        assertTrue("'$sentence' should match $id, got ${ids(sentence)}", found != null)
        if (anchor != null) {
            assertEquals("anchor for $id in '$sentence'", anchor, found!!.anchor)
            assertTrue("anchor must be an exact substring", sentence.contains(found.anchor))
        }
    }

    private fun assertAvoids(sentence: String, id: String) {
        assertFalse("'$sentence' should not match $id, got ${ids(sentence)}", ids(sentence).contains(id))
    }

    @Test
    fun matchesCoreA1ConstructionsWithExactAnchors() {
        val table = listOf(
            Triple("ฉันกินข้าวที่ร้าน", "th-word-order-svo", "ฉันกินข้าว"),
            Triple("ผมเป็นนักเรียน", "th-copula-pen", "เป็น"),
            Triple("นี่คือหนังสือของฉัน", "th-copula-khue", "คือ"),
            Triple("กรุงเทพคือเมืองหลวงของไทย", "th-copula-khue", "คือ"),
            Triple("ฉันอยู่ที่บ้าน", "th-location-yuu", "อยู่"),
            Triple("แมวอยู่ใต้โต๊ะ", "th-location-yuu", "อยู่"),
            Triple("ฉันมีรถหนึ่งคัน", "th-possession-mii", "มี"),
            Triple("ในห้องมีคนสามคน", "th-possession-mii", "มี"),
            Triple("ฉันไม่ชอบกาแฟ", "th-negation-mai", "ไม่"),
            Triple("วันนี้เขาไม่มา", "th-negation-mai", "ไม่"),
            Triple("ฉันไปไม่ได้", "th-negation-mai-dai", "ไม่ได้"),
            Triple("ขอบคุณครับ", "th-polite-khrap", "ครับ"),
            Triple("สวัสดีค่ะ", "th-polite-kha", "ค่ะ"),
            Triple("คุณชื่ออะไรคะ", "th-polite-kha", "คะ"),
            Triple("อันนี้อร่อยนะ", "th-polite-na", "นะ"),
            Triple("คุณสบายดีไหม", "th-question-mai", "ไหม"),
            Triple("อาหารอร่อยไหมครับ", "th-question-mai", "ไหม"),
            Triple("คุณจะไปหรือเปล่า", "th-question-rue-plao", "หรือเปล่า"),
            Triple("นี่ของคุณรึเปล่า", "th-question-rue-plao", "รึเปล่า"),
            Triple("คุณอยากกินข้าวหรือกินก๋วยเตี๋ยว", "th-question-or", "หรือ"),
            Triple("นี่ใคร", "th-question-khrai", "ใคร"),
            Triple("คุณชื่ออะไร", "th-question-arai", "อะไร"),
            Triple("คุณอยู่ไหน", "th-question-nai", "ไหน"),
            Triple("คุณจะกลับเมื่อไร", "th-question-muearai", "เมื่อไร"),
            Triple("ทำไมคุณไม่มา", "th-question-thammai", "ทำไม"),
            Triple("คุณทำอาหารอย่างไร", "th-question-yangrai", "อย่างไร"),
            Triple("ไปยังไง", "th-question-yangrai", "ยังไง"),
            Triple("หนังสือเล่มนี้ราคาเท่าไร", "th-question-thaorai", "เท่าไร"),
            Triple("คุณมีพี่น้องกี่คน", "th-question-thaorai", "กี่"),
            Triple("ฉันซื้อหนังสือสองเล่ม", "th-classifier", "สองเล่ม"),
            Triple("แมวสามตัวนอนอยู่บนโซฟา", "th-classifier", "สามตัว"),
            Triple("เขาพูดภาษาไทยได้", "th-language-phasa", "ภาษาไทย"),
            Triple("ฉันเรียนภาษาอังกฤษ", "th-language-phasa", "ภาษาอังกฤษ"),
        )
        for ((sentence, id, anchor) in table) assertFinds(sentence, id, anchor)
    }

    @Test
    fun matchesA2NegationAspectModalAndParticles() {
        val table = listOf(
            Triple("นี่ไม่ใช่กระเป๋าของฉัน", "th-negation-mai-chai", "ไม่ใช่"),
            Triple("ห้องน้ำไม่มีกระดาษ", "th-negation-mai-mii", "ไม่มี"),
            Triple("ฉันยังไม่กินข้าว", "th-negation-yang-mai", "ยังไม่"),
            Triple("ฉันไม่เคยไปญี่ปุ่น", "th-never-mai-khoei", "ไม่เคย"),
            Triple("พรุ่งนี้ฉันจะไปเชียงใหม่", "th-future-cha", "จะ"),
            Triple("ตอนนี้เขากำลังอ่านหนังสือ", "th-progressive-kamlang", "กำลัง"),
            Triple("ฉันกินข้าวแล้ว", "th-completed-laew", "แล้ว"),
            Triple("ฉันเคยไปภูเก็ต", "th-experience-khoei", "เคย"),
            Triple("เขาเพิ่งกลับบ้าน", "th-just-poeng", "เพิ่ง"),
            Triple("ห้องนี้ใช้ได้ไหม", "th-request-dai-mai", "ได้ไหม"),
            Triple("คุณเป็นคนไทยใช่ไหม", "th-tag-chai-mai", "ใช่ไหม"),
            Triple("ช่วยพูดช้าๆหน่อย", "th-please-chuai-noi", "ช่วยพูดช้าๆหน่อย"),
            Triple("ช่วยเปิดประตูหน่อยครับ", "th-please-chuai-noi", "ช่วยเปิดประตูหน่อย"),
            Triple("รอหน่อยนะ", "th-softener-noi", "หน่อย"),
            Triple("กินข้าวก่อนสิ", "th-imperative-si", "สิ"),
            Triple("อย่าไปสาย", "th-prohibition-ya", "อย่า"),
            Triple("ฉันว่ายน้ำได้", "th-ability-dai", "ได้"),
            Triple("ฉันอยากไปเที่ยวญี่ปุ่น", "th-desire-yaak", "อยาก"),
            Triple("นักเรียนต้องทำการบ้าน", "th-obligation-tong", "ต้อง"),
            Triple("คุณควรพักผ่อนบ้าง", "th-should-khuan", "ควร"),
            Triple("เขาสามารถพูดภาษาอังกฤษได้", "th-ability-samart", "สามารถ"),
            Triple("ฉันไปกับเพื่อน", "th-conjunction-lae-kap", "กับ"),
            Triple("ฉันชอบอ่านหนังสือและฟังเพลง", "th-conjunction-lae-kap", "และ"),
            Triple("อาหารอร่อยแต่ราคาแพง", "th-but-dtae", "แต่"),
            Triple("ฉันไม่ไปเพราะฝนตก", "th-because-phro", "เพราะ"),
            Triple("เพราะว่าเขาป่วยเขาจึงไม่มา", "th-because-phro", "เพราะว่า"),
            Triple("ถ้าฝนตกฉันจะอยู่บ้าน", "th-if-tha", "ถ้า"),
            Triple("ฝนตกฉันเลยไม่ไป", "th-so-doi", "เลย"),
            Triple("ก่อนนอนฉันดื่มนม", "th-before-korn", "ก่อน"),
            Triple("หลังอาหารฉันกินยา", "th-after-lang", "หลัง"),
            Triple("เขาสูงกว่าฉัน", "th-comparative-kwa", "กว่า"),
            Triple("รถคันนี้เร็วที่สุด", "th-superlative-thi-sut", "ที่สุด"),
            Triple("ฉันก็ชอบอาหารไทยเหมือนกัน", "th-particle-ko", "ก็"),
        )
        for ((sentence, id, anchor) in table) assertFinds(sentence, id, anchor)
    }

    @Test
    fun matchesB1AndB2StructuresWithExactAnchors() {
        val table = listOf(
            Triple("หนังสือที่ฉันอ่านสนุกมาก", "th-relative-thi", "ที่"),
            Triple("คนที่ยืนหน้าประตูคือครูของฉัน", "th-relative-thi", "ที่"),
            Triple("หนังสือที่นักเรียนอ่านสนุกมาก", "th-relative-thi", "ที่"),
            Triple("คนที่ใจดีช่วยเหลือผู้อื่นเสมอ", "th-relative-thi", "ที่"),
            Triple("กระเป๋าของฉันถูกขโมยเมื่อวานนี้", "th-passive-thuuk", "ถูกขโมย"),
            Triple("เขาถูกครูดุหน้าชั้นเรียน", "th-passive-thuuk", "ถูกครูดุ"),
            Triple("เขาสองคนรักกันมาก", "th-reciprocal-kan", "กัน"),
            Triple("เราช่วยกันทำงาน", "th-reciprocal-kan", "กัน"),
            Triple("ฉันไปกินข้าวกับเพื่อน", "th-serial-verb", "ไปกิน"),
            Triple("เขาเดินมาจากบ้าน", "th-serial-verb", "เดินมา"),
            Triple("เมื่อวานเขาบอกว่าพรุ่งนี้จะมา", "th-complement-wa", "ว่า"),
            Triple("ฉันคิดว่าอาหารร้านนี้อร่อย", "th-complement-wa", "ว่า"),
            Triple("แม่ให้ฉันซื้อนม", "th-complement-hai", "ให้ฉันซื้อ"),
            Triple("ครูสั่งให้นักเรียนทำการบ้าน", "th-complement-hai", "สั่งให้"),
            Triple("เรื่องนี้ทำให้ฉันดีใจ", "th-causative-thamhai", "ทำให้"),
            Triple("ถ้าคุณมีเวลาเราก็ไปด้วยกัน", "th-if-then-ko", "ถ้าคุณมีเวลาเราก็"),
            Triple("แม้ว่าฝนจะตกเราก็ไป", "th-concessive-mae", "แม้ว่า"),
            Triple("ถึงแม้ว่ารถติดเขาก็มาทันเวลา", "th-concessive-mae", "ถึงแม้ว่า"),
            Triple("ฉันมาเพื่อเรียนภาษาไทย", "th-purpose-phuea", "เพื่อ"),
            Triple("ฉันมีเงินห้าสิบบาทเท่านั้น", "th-only-thaonan", "เท่านั้น"),
            Triple("ฉันอยู่ที่นี่ตั้งแต่ปีที่แล้ว", "th-since-tang-tae", "ตั้งแต่"),
            Triple("เขาอาจจะไม่มา", "th-maybe-at", "อาจจะ"),
            Triple("อาจมีฝนตกตอนบ่าย", "th-maybe-at", "อาจ"),
            Triple("เขาน่าจะถึงแล้ว", "th-probably-na-cha", "น่าจะ"),
            Triple("เขาซึ่งเป็นเพื่อนสนิทของฉันจะไปต่างประเทศ", "th-which-sung", "ซึ่ง"),
            Triple(
                "เขาไม่เพียงแต่พูดภาษาอังกฤษได้ยังพูดภาษาจีนได้ด้วย",
                "th-not-only-mai-thiang",
                "ไม่เพียงแต่พูดภาษาอังกฤษได้ยัง",
            ),
            Triple("เขาตื่นทันทีที่ได้ยินเสียงปลุก", "th-as-soon-thanthi", "ทันทีที่"),
            Triple("ดูเหมือนเขาจะไม่สบาย", "th-seem-du-muean", "ดูเหมือน"),
            Triple("ดูเหมือนว่าฝนจะตกตอนเย็น", "th-seem-du-muean", "ดูเหมือนว่า"),
        )
        for ((sentence, id, anchor) in table) assertFinds(sentence, id, anchor)
    }

    @Test
    fun returnsMultiplePointsPerSentenceDedupedAndPrioritised() {
        // Conditional + possession + reciprocal + basic order all fire once.
        val conditional = match("ถ้าคุณมีเวลาเราก็ไปด้วยกัน")
        val conditionalIds = conditional.map { it.id }
        assertEquals("ถ้าคุณมีเวลาเราก็", conditional.first().anchor)
        assertEquals("th-if-then-ko", conditional.first().id)
        assertTrue(conditionalIds.containsAll(listOf("th-possession-mii", "th-reciprocal-kan", "th-word-order-svo")))
        assertEquals(conditionalIds.size, conditionalIds.distinct().size)
        // The paired conditional owns ถ้า...ก็; neither ถ้า nor ก็ fires separately.
        assertFalse(conditionalIds.contains("th-if-tha"))
        assertFalse(conditionalIds.contains("th-particle-ko"))

        // Reason and negation are independent and both appear.
        val reason = ids("ฉันไม่ไปเพราะฝนตก")
        assertTrue(reason.containsAll(listOf("th-negation-mai", "th-because-phro")))

        // More specific entries outrank the bare particle / bare negator.
        assertEquals(listOf("th-negation-mai-dai"), ids("ฉันไปไม่ได้"))
        assertEquals(listOf("th-question-rue-plao", "th-future-cha"), ids("คุณจะไปหรือเปล่า"))
        assertEquals(
            listOf("th-tag-chai-mai", "th-copula-pen", "th-word-order-svo"),
            ids("คุณเป็นคนไทยใช่ไหม"),
        )
        assertEquals(listOf("th-request-dai-mai", "th-question-mai"), ids("ห้องนี้ใช้ได้ไหม"))
        assertEquals(listOf("th-tag-chai-mai", "th-polite-khrap"), ids("นี่ของคุณใช่ไหมครับ"))
        assertEquals(listOf("th-negation-mai-dai", "th-serial-verb"), ids("วันนี้ฉันไม่ได้ไปทำงาน"))

        // Continuous priority order: priorities never increase down the list.
        val multi = match("ถ้าคุณมีเวลาเราก็ไปด้วยกัน")
        val priorities = multi.mapNotNull { p -> rulePriorityProbe(p.id) }
        assertEquals(priorities.sortedDescending(), priorities)
    }

    /** Mirror of the documented priority bands for the entries used above. */
    private fun rulePriorityProbe(id: String): Int? = when (id) {
        "th-if-then-ko" -> 70
        "th-possession-mii" -> 52
        "th-reciprocal-kan" -> 46
        "th-word-order-svo" -> 30
        else -> null
    }

    @Test
    fun specialRulesSuppressLessSpecificNeighbours() {
        // ไม่ only: not inside ไม่ได้ / ไม่มี / ไม่ใช่ / ไม่เคย / ไม่เป็นไร / ไม่เพียงแต่.
        assertFalse(ids("ฉันไปไม่ได้").contains("th-negation-mai"))
        assertFalse(ids("ห้องน้ำไม่มีกระดาษ").contains("th-negation-mai"))
        assertFalse(ids("นี่ไม่ใช่กระเป๋าของฉัน").contains("th-negation-mai"))
        assertFalse(ids("ฉันไม่เคยไปญี่ปุ่น").contains("th-negation-mai"))
        assertFalse(ids("ฉันยังไม่กินข้าว").contains("th-negation-mai"))
        assertFalse(ids("ไม่เป็นไร").contains("th-negation-mai"))

        // ไม่เพียงแต่ ... ยัง is not plain negation + "but".
        val notOnly = "เขาไม่เพียงแต่พูดภาษาอังกฤษได้ยังพูดภาษาจีนได้ด้วย"
        assertFinds(notOnly, "th-not-only-mai-thiang")
        assertAvoids(notOnly, "th-negation-mai")
        assertAvoids(notOnly, "th-but-dtae")

        // ช่วย ... หน่อย owns หน่อย inside the request frame.
        assertAvoids("ช่วยเปิดประตูหน่อยครับ", "th-softener-noi")
        assertFinds("รอหน่อยนะ", "th-softener-noi", "หน่อย")

        // ไม่ได้ owns ได้ inside it; ได้ไหม (request) is not the ability ได้.
        assertAvoids("ฉันว่ายน้ำได้", "th-negation-mai-dai")
        assertAvoids("ห้องนี้ใช้ได้ไหม", "th-ability-dai")

        // หรือเปล่า / ใช่ไหม own their embedded หรือ / ไหม / ใช่.
        assertAvoids("คุณจะไปหรือเปล่า", "th-question-or")
        assertAvoids("คุณเป็นคนไทยใช่ไหม", "th-question-mai")

        // Modal + motion verb (อยากไป) is not a serial-verb chain.
        val desire = match("ฉันอยากไปเที่ยวญี่ปุ่น")
        assertTrue(desire.any { it.id == "th-desire-yaak" })
        val serial = desire.firstOrNull { it.id == "th-serial-verb" }
        assertTrue("Expected serial verb ไปเที่ยว, got ${serial?.anchor}", serial != null && serial.anchor == "ไปเที่ยว")
    }

    @Test
    fun avoidsFalsePositivesInsideLexicalWords() {
        // ถูก as "cheap / correct / pleased" is not the passive marker.
        assertAvoids("ราคาถูกมาก", "th-passive-thuuk")
        assertAvoids("คำตอบนี้ถูกต้อง", "th-passive-thuuk")
        assertAvoids("เขาถูกใจของขวัญนี้", "th-passive-thuuk")
        assertTrue(ids("ราคาถูกมาก").isEmpty())

        // คะ inside คะแนน is not the polite particle; ไหม inside ผ้าไหม is not a question.
        assertAvoids("คะแนนของเขาดีมาก", "th-polite-kha")
        assertAvoids("ผ้าไหมไทยสวยมาก", "th-question-mai")
        assertTrue(ids("ผ้าไหมไทยสวยมาก").isEmpty())

        // กัน inside ป้องกัน is not the reciprocal particle.
        assertAvoids("เขาป้องกันบ้านของเขา", "th-reciprocal-kan")
        assertTrue(ids("เขาป้องกันบ้านของเขา").isEmpty())

        // ที่ as "at", "here" or superlative suffix is not a relative clause marker.
        assertAvoids("ฉันอยู่ที่บ้าน", "th-relative-thi")
        assertAvoids("เขาไปที่ตลาด", "th-relative-thi")
        assertAvoids("ฉันกินข้าวที่ร้าน", "th-relative-thi")
        assertAvoids("อาหารที่นี่อร่อยที่สุด", "th-relative-thi")
        assertFinds("อาหารที่นี่อร่อยที่สุด", "th-superlative-thi-sut", "ที่สุด")

        // Question word ไหน is not the object of an SVO sentence.
        assertAvoids("คุณอยู่ไหน", "th-word-order-svo")
        // A bare adjective after the verb is not an object.
        assertAvoids("เขาดูดีมาก", "th-word-order-svo")
        // ไม่เป็นไร is one lexicalised phrase.
        assertTrue(ids("ไม่เป็นไร").isEmpty())
    }

    @Test
    fun handlesPunctuationSpacesAndCaps() {
        assertFinds("คุณจะไปหรือเปล่า?", "th-question-rue-plao", "หรือเปล่า")
        assertFinds("คุณสบายดีไหมครับ!", "th-question-mai", "ไหม")
        assertFinds("ครับ ขอบคุณครับ", "th-polite-khrap", "ครับ")
        // Extra spaces between words must not stop whole-token matching.
        assertFinds("ฉัน  ไม่  ชอบ  กาแฟ", "th-negation-mai", "ไม่")
        assertFinds("เธอ  เป็น  คนไทย  ใช่ไหม", "th-tag-chai-mai", "ใช่ไหม")
        // Mixed Latin/digits are ignored; ถูก "cheap" next to a price is not passive.
        assertAvoids("ราคา 120 บาท ถูกมาก", "th-passive-thuuk")
        assertTrue(ids("ราคา 120 บาท ถูกมาก").isEmpty())
        // A Latin-inserted sentence still finds its Thai question particle.
        assertFinds("คุณชอบ Thai food ไหม", "th-question-mai", "ไหม")
    }

    @Test
    fun anchorsAreAlwaysExactNonEmptySubstrings() {
        val sentences = listOf(
            "ฉันกินข้าวที่ร้าน",
            "ถ้าคุณมีเวลาเราก็ไปด้วยกัน",
            "เขาไม่เพียงแต่พูดภาษาอังกฤษได้ยังพูดภาษาจีนได้ด้วย",
            "กระเป๋าของฉันถูกขโมยเมื่อวานนี้",
            "ช่วยพูดช้าๆหน่อยครับ",
            "หนังสือที่ฉันอ่านสนุกมาก",
            "ฉันอยากไปเที่ยวญี่ปุ่น",
            "เธอ  เป็น  คนไทย  ใช่ไหม",
        )
        for (sentence in sentences) {
            val points = match(sentence, 10)
            assertTrue("Expected matches for '$sentence'", points.isNotEmpty())
            assertEquals(points.size, points.map { it.id }.distinct().size)
            for (point in points) {
                assertTrue("${point.id}: blank anchor", point.anchor.isNotBlank())
                assertTrue("${point.id}: anchor '${point.anchor}' not in '$sentence'", sentence.contains(point.anchor))
                assertTrue(point.language == "th" && point.langTag == "th")
            }
        }
    }

    @Test
    fun maxLimitBlankAndNonThaiInput() {
        val full = match("ถ้าคุณมีเวลาเราก็ไปด้วยกัน", 10)
        assertTrue(full.size >= 4)
        assertEquals(2, match("ถ้าคุณมีเวลาเราก็ไปด้วยกัน", 2).size)
        assertEquals(full.take(2).map { it.id to it.anchor }, match("ถ้าคุณมีเวลาเราก็ไปด้วยกัน", 2).map { it.id to it.anchor })
        assertEquals(full.take(1).map { it.id to it.anchor }, match("ถ้าคุณมีเวลาเราก็ไปด้วยกัน", 1).map { it.id to it.anchor })
        assertTrue(match("ถ้าคุณมีเวลาเราก็ไปด้วยกัน", 0).isEmpty())
        assertTrue(match("ถ้าคุณมีเวลาเราก็ไปด้วยกัน", -3).isEmpty())
        assertTrue(match("").isEmpty())
        assertTrue(match("   \n\t ").isEmpty())
        assertTrue(match("Hello world! 12345").isEmpty())
        assertTrue(match("こんにちは世界").isEmpty())
    }

    @Test
    fun grammarDatabaseDispatchesThaiWithoutTouchingContext() {
        // Pure-JVM path: null Context is safe for Thai because the branch never
        // touches it (and for unsupported languages that return empty).
        val viaDb = GrammarDatabase.matchForLanguage(null, "ฉันไม่ชอบกาแฟ", 6, SourceLangId.TH)
        assertTrue(viaDb.isNotEmpty())
        assertTrue(viaDb.all { it.language == "th" && it.langTag == "th" })

        val direct = ThaiGrammarDatabase.matchSentence("ถ้าคุณมีเวลาเราก็ไปด้วยกัน", 6)
        val viaDb2 = GrammarDatabase.matchForLanguage(null, "ถ้าคุณมีเวลาเราก็ไปด้วยกัน", 6, SourceLangId.TH)
        assertEquals(direct.map { it.id to it.anchor }, viaDb2.map { it.id to it.anchor })
        assertEquals(direct.map { it.id }, viaDb2.map { it.id })

        val lines = GrammarDatabase.annotationsForLanguage(null, "ฉันไปไม่ได้", 4, SourceLangId.TH)
        assertEquals(1, lines.size)
        assertTrue(lines[0].contains("ไม่ได้"))
        assertTrue(lines[0].contains("(A1)"))
        assertTrue(lines[0].contains("·"))

        assertTrue(GrammarDatabase.matchForLanguage(null, "ฉันไปไม่ได้", 6, SourceLangId.FR).isEmpty())
        assertTrue(GrammarDatabase.matchForLanguage(null, "ฉันไปไม่ได้", 6, SourceLangId.KO).isEmpty())

        // Japanese still fails loudly when the Context is missing.
        try {
            GrammarDatabase.matchForLanguage(null, "私は学生です。", 4, SourceLangId.JA)
            fail("Japanese matching without a Context should throw")
        } catch (expected: IllegalArgumentException) {
            assertTrue(expected.message.orEmpty().contains("Context"))
        }
    }
}
