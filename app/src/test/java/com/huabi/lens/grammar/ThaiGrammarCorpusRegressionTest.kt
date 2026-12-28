package com.huabi.lens.grammar

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Regression pins from the open-corpus Thai audit (Wikisource literature +
 * legal prose + Thai Wikipedia, ~728k chars). Each case is a sentence pattern
 * that actually occurs in the corpus and previously produced a wrong grammar
 * match (or a missed one) with the old lexicon/rules. Pure JVM.
 */
class ThaiGrammarCorpusRegressionTest {

    private fun match(sentence: String, max: Int = 12): List<GrammarPoint> =
        ThaiGrammarDatabase.matchSentence(sentence, max)

    private fun ids(sentence: String, max: Int = 12): List<String> =
        match(sentence, max).map { it.id }

    private fun assertFinds(sentence: String, id: String, anchor: String? = null) {
        val found = match(sentence, 20).firstOrNull { it.id == id }
        assertTrue("'$sentence' should match $id, got ${ids(sentence, 20)}", found != null)
        if (anchor != null) {
            assertEquals("anchor for $id in '$sentence'", anchor, found!!.anchor)
            assertTrue("anchor must be an exact substring", sentence.contains(found.anchor))
        }
    }

    private fun assertAvoids(sentence: String, id: String) {
        assertFalse("'$sentence' should not match $id, got ${ids(sentence, 20)}", ids(sentence, 20).contains(id))
    }

    @Test
    fun `particles inside lexical words never fire`() {
        // สิ / ซิ inside รัตนโกสินทร์, สิทธิ, สิริ, ซิซิลี, แปซิฟิก, สิงหาคม, ทรัพย์สิน.
        assertAvoids("การลงคะแนนเสียงของผู้มีสิทธิเลือกตั้ง", "th-imperative-si")
        assertAvoids("ศูนย์การประชุมแห่งชาติสิริกิติ์", "th-imperative-si")
        assertAvoids("สนามกีฬาเอเชียแปซิฟิก", "th-imperative-si")
        assertAvoids("เกาะซิซิลีของสัมพันธมิตร", "th-imperative-si")
        assertAvoids("การเดินทางในเดือนสิงหาคม", "th-imperative-si")
        assertAvoids("เขามีทรัพย์สินจำนวนมาก", "th-imperative-si")
        assertAvoids("ออกซิเจนและกระซิบ", "th-imperative-si")

        // นะ inside สถานะ, ฐานะ, สมรรถนะ, ชะนะ.
        assertAvoids("กรุงเทพมหานครมีสถานะเป็นมหานคร", "th-polite-na")
        assertAvoids("เขามีฐานะในการปกครอง", "th-polite-na")
        assertAvoids("รักษามาตรฐานสมรรถนะรถ", "th-polite-na")
        assertAvoids("วิสัยของคนชะนะ", "th-polite-na")

        // คะ inside คะน้า / คะนอง / คะเน / คะแนล.
        assertAvoids("ผัดคะน้าใส่ไข่", "th-polite-kha")
        assertAvoids("ฝนฟ้าคะนองในช่วงบ่าย", "th-polite-kha")
        assertAvoids("ฝ่ายสัมพันธมิตรบุกเกาะกัวดัลคะแนล", "th-polite-kha")

        // ไหม inside ไหม้ / สายไหม.
        assertAvoids("เพลิงไหม้บ้านเรือน", "th-question-mai")
        assertAvoids("เขตสายไหม", "th-question-mai")

        // กัน inside กันชน.
        assertAvoids("สยามเป็นรัฐกันชนระหว่างเจ้าอาณานิคม", "th-reciprocal-kan")
    }

    @Test
    fun `lexical compounds containing markers stay whole`() {
        // ได้ / ว่า / ที่ / สามารถ / อยาก / อย่างไร / ทำไม.
        assertAvoids("รายได้จากการท่องเที่ยวเพิ่มขึ้น", "th-ability-dai")
        assertAvoids("เขาได้รับรางวัลที่หนึ่ง", "th-ability-dai")
        assertAvoids("สัตว์หลายชนิด ได้แก่ แมวและสุนัข", "th-ability-dai")
        assertAvoids("เขาทำหน้าที่ควบคุมดูแล", "th-relative-thi")
        assertAvoids("รถเคลื่อนที่เร็วมาก", "th-relative-thi")
        assertAvoids("ถิ่นที่อยู่ของแมวคือบ้าน", "th-relative-thi")
        assertAvoids("ศาลาว่าการกรุงเทพมหานคร", "th-complement-wa")
        assertAvoids("ผู้ว่าราชการกรุงเทพมหานคร", "th-complement-wa")
        assertAvoids("เขามีความสามารถสูง", "th-ability-samart")
        assertAvoids("ความอยากรู้อยากเห็นของเด็ก", "th-desire-yaak")
        assertAvoids("ขอทำไมตรีกับสยาม", "th-question-thammai")
        assertAvoids("เขาอยู่ได้อย่างไร้ขอบเขต", "th-question-yangrai")
        assertAvoids("รัฐบาลเรียกว่ามาตรการนี้ว่าการปฏิรูป", "th-complement-wa")
    }

    @Test
    fun `formal predicate verbs give tight passive anchors`() {
        assertFinds("แรงงานเหล่านี้ถูกยกเป็นข้อสนับสนุน", "th-passive-thuuk", "ถูกยก")
        assertFinds("ทหารอังกฤษถูกบีบให้ล่าถอย", "th-passive-thuuk", "ถูกบีบ")
        assertFinds("พื้นที่ถูกยึดเป็นของแผ่นดิน", "th-passive-thuuk", "ถูกยึด")
    }

    @Test
    fun `negated obligation and result linker guards`() {
        // ไม่ต้อง = do not have to, the opposite of obligation.
        assertAvoids("บุคคลไม่ต้องเสียภาษีอากร", "th-obligation-tong")
        assertAvoids("วันนี้ฉันไม่ต้องไปทำงาน", "th-obligation-tong")
        assertFinds("บุคคลไม่ต้องเสียภาษีอากร", "th-negation-mai", "ไม่")
        assertFinds("นักเรียนต้องทำการบ้าน", "th-obligation-tong", "ต้อง")

        // เลย as "at all" after negation, or "pass beyond".
        assertAvoids("ฉันไม่เห็นเลย", "th-so-doi")
        assertAvoids("อย่าห่วงเลย", "th-so-doi")
        assertAvoids("เขาไม่ได้ไปเลย", "th-so-doi")
        assertAvoids("จำเลยไม่มีความผิด", "th-so-doi")
        assertAvoids("ถนนเลยจุดข้ามทางแยกไป", "th-so-doi")
        assertAvoids("ยานเดินทางเลยดาวเนปจูนออกไป", "th-so-doi")
        assertAvoids("ทำได้เลยทีเดียว", "th-so-doi")
        // Genuine result เลย / จึง still fire.
        assertFinds("ฝนตกฉันเลยไม่ไป", "th-so-doi", "เลย")
        assertFinds("เขาป่วยจึงไม่มา", "th-so-doi", "จึง")
    }

    @Test
    fun `temporal after and classifier numeral guards`() {
        // หลัง as back/behind is not "after".
        assertAvoids("ข้างหลังบ้านมีต้นไม้", "th-after-lang")
        assertAvoids("เขาเจ็บปวดหลัง", "th-after-lang")
        assertFinds("หลังอาหารฉันกินยา", "th-after-lang", "หลัง")

        // Thai digits and grouped/decimal numbers now count as numerals.
        assertFinds("ชาวนาหว่านข้าวถึง ๓ ครั้ง", "th-classifier", "๓ ครั้ง")
        assertFinds("มีประชากร 1,996,669 คน", "th-classifier", "1,996,669 คน")
        assertFinds("มีประชากร 32.4 ล้านคน", "th-classifier", "ล้านคน")

        // Years, section numbers and ครึ่งหลัง are not classifier counts.
        assertAvoids("ในปี พ.ศ. 2310 หลังการกอบกู้เอกราช", "th-classifier")
        assertAvoids("ฝนตกน้อยครึ่งหลังของเดือนกุมภาพันธ์", "th-classifier")
        assertAvoids("ในปี ค.ศ. 1941 อันทำให้ปฏิบัติการเปลี่ยนไป", "th-classifier")
        assertAvoids("มาตรา ๖ องค์พระมหากษัตริย์ทรงดำรงตำแหน่ง", "th-classifier")
    }

    @Test
    fun `genuine particles and requests still match after finality guards`() {
        assertFinds("คุณชื่ออะไรคะ", "th-polite-kha", "คะ")
        assertFinds("สวัสดีค่ะ", "th-polite-kha", "ค่ะ")
        assertFinds("อันนี้อร่อยนะ", "th-polite-na", "นะ")
        assertFinds("ไปก่อนนะครับ", "th-polite-na", "นะ")
        assertFinds("ไปก่อนนะครับ", "th-polite-khrap", "ครับ")
        assertFinds("กินข้าวก่อนสิ", "th-imperative-si", "สิ")
        assertFinds("ลองดูสิ", "th-imperative-si", "สิ")
        assertFinds("คุณสบายดีไหม", "th-question-mai", "ไหม")
        assertFinds("อาหารอร่อยไหมครับ", "th-question-mai", "ไหม")
        assertFinds("พี่ขวัญมีไม้ขีดมั่งไหม?", "th-question-mai", "ไหม")
        assertFinds("ห้องนี้ใช้ได้ไหม", "th-request-dai-mai", "ได้ไหม")
        assertFinds("คุณเป็นคนไทยใช่ไหม", "th-tag-chai-mai", "ใช่ไหม")
        assertFinds("ช่วยเปิดประตูหน่อยครับ", "th-please-chuai-noi", "ช่วยเปิดประตูหน่อย")
        assertFinds("คุณจะไปหรือเปล่า", "th-question-rue-plao", "หรือเปล่า")
    }

    @Test
    fun `line breaks stop cross-sentence matches and offsets stay global`() {
        val text = "ถ้าฝนตก ฉันอยู่บ้าน\nเขามีเวลา เขาก็ไป"
        assertAvoids(text, "th-if-then-ko")
        assertFinds(text, "th-if-tha", "ถ้า")
        assertFinds(text, "th-particle-ko", "ก็")

        val two = "คุณชื่ออะไรคะ\nอันนี้อร่อยนะ"
        val found = ids(two, 12)
        assertTrue("expected question/kha/na, got $found", found.containsAll(listOf("th-question-arai", "th-polite-kha", "th-polite-na")))
        val detailed = ThaiGrammarDatabase.matchSentenceDetailed(two, 12)
        val na = detailed.first { it.point.id == "th-polite-na" }
        assertEquals("นะ", na.point.anchor)
        assertTrue(na.charStart > two.indexOf('\n'))
        assertEquals("นะ", two.substring(na.charStart, na.charEnd))
        // A period still blocks the ช่วย...หน่อย request frame from jumping over it.
        assertAvoids("ช่วยผม. หน่อยครับ", "th-please-chuai-noi")
    }

    @Test
    fun `detailed matcher exposes exact character spans`() {
        val sentence = "หนังสือที่ฉันอ่านสนุกมาก"
        val detailed = ThaiGrammarDatabase.matchSentenceDetailed(sentence, 10)
        val plain = ThaiGrammarDatabase.matchSentence(sentence, 10)
        assertEquals(plain.map { it.id to it.anchor }, detailed.map { it.point.id to it.point.anchor })
        assertTrue(detailed.isNotEmpty())
        for (m in detailed) {
            assertEquals(m.point.anchor, sentence.substring(m.charStart, m.charEnd))
            assertTrue(m.charStart <= m.charEnd)
            assertTrue(m.startToken <= m.endToken)
            assertTrue(m.priority > 0)
        }
        assertEquals(
            detailed.map { it.priority }.sortedDescending(),
            detailed.map { it.priority },
        )
    }
}
