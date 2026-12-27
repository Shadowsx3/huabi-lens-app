package com.huabi.lens.language

import com.huabi.lens.language.NumericCounterLookup.Kind
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Pins the built-in Japanese number / counter helper: number parsing
 * (ASCII, full-width, kanji), counter readings (regular and irregular),
 * standalone number readings/glosses, English/Spanish definitions and the
 * context-aware lookup merge used when a tokenizer/OCR split a number from
 * its counter or `第` prefix.
 */
class NumericCounterLookupTest {

    private fun counter(surface: String): NumericCounterLookup.Match =
        NumericCounterLookup.matchExact(surface)
            ?: error("expected a numeric match for $surface")

    private fun enDefs(surface: String): List<String> =
        NumericCounterLookup.definitions(counter(surface), "en")

    private fun esDefs(surface: String): List<String> =
        NumericCounterLookup.definitions(counter(surface), "es")

    // ── Number parsing ─────────────────────────────────────────────────────

    @Test fun `parses ascii full-width and kanji numerals`() {
        assertEquals(3L, NumericCounterLookup.parseNumber("3"))
        assertEquals(47L, NumericCounterLookup.parseNumber("47"))
        assertEquals(3L, NumericCounterLookup.parseNumber("３"))
        assertEquals(47L, NumericCounterLookup.parseNumber("４７"))
        assertEquals(0L, NumericCounterLookup.parseNumber("0"))
        assertEquals(0L, NumericCounterLookup.parseNumber("０"))
        assertEquals(3L, NumericCounterLookup.parseNumber("三"))
        assertEquals(10L, NumericCounterLookup.parseNumber("十"))
        assertEquals(11L, NumericCounterLookup.parseNumber("十一"))
        assertEquals(23L, NumericCounterLookup.parseNumber("二十三"))
        assertEquals(100L, NumericCounterLookup.parseNumber("百"))
        assertEquals(123L, NumericCounterLookup.parseNumber("百二十三"))
        assertEquals(1000L, NumericCounterLookup.parseNumber("千"))
        assertEquals(2024L, NumericCounterLookup.parseNumber("二千二十四"))
        assertEquals(10000L, NumericCounterLookup.parseNumber("一万"))
        assertEquals(100000L, NumericCounterLookup.parseNumber("十万"))
        assertEquals(10_000_000L, NumericCounterLookup.parseNumber("一千万"))
        assertEquals(0L, NumericCounterLookup.parseNumber("零"))
    }

    @Test fun `rejects non-numeric and malformed numerals`() {
        assertNull(NumericCounterLookup.parseNumber(""))
        assertNull(NumericCounterLookup.parseNumber("3日"))
        assertNull(NumericCounterLookup.parseNumber("十十"))
        assertNull(NumericCounterLookup.parseNumber("百百"))
        assertNull(NumericCounterLookup.parseNumber("万万"))
        assertNull(NumericCounterLookup.parseNumber("abc"))
        assertNull(NumericCounterLookup.parseNumber("三3"))
    }

    @Test fun `on-yomi readings cover values across the scale`() {
        assertEquals("ゼロ", NumericCounterLookup.onReading(0))
        assertEquals("さん", NumericCounterLookup.onReading(3))
        assertEquals("じゅう", NumericCounterLookup.onReading(10))
        assertEquals("よんじゅうなな", NumericCounterLookup.onReading(47))
        assertEquals("ひゃく", NumericCounterLookup.onReading(100))
        assertEquals("さんびゃく", NumericCounterLookup.onReading(300))
        assertEquals("ろっぴゃく", NumericCounterLookup.onReading(600))
        assertEquals("せん", NumericCounterLookup.onReading(1000))
        assertEquals("にせんにじゅうよん", NumericCounterLookup.onReading(2024))
        assertEquals("いちまん", NumericCounterLookup.onReading(10000))
        assertEquals("いちおく", NumericCounterLookup.onReading(100_000_000))
    }

    // ── Counter readings ───────────────────────────────────────────────────

    @Test fun `days use native readings for dates and durations`() {
        assertEquals("ついたち", counter("1日").reading)
        assertEquals(listOf("ついたち", "いちにち"), counter("1日").allReadings)
        assertEquals("ふつか", counter("2日").reading)
        assertEquals("みっか", counter("3日").reading)
        assertEquals("よっか", counter("4日").reading)
        assertEquals("いつか", counter("5日").reading)
        assertEquals("むいか", counter("6日").reading)
        assertEquals("なのか", counter("7日").reading)
        assertEquals("ようか", counter("8日").reading)
        assertEquals("ここのか", counter("9日").reading)
        assertEquals("とおか", counter("10日").reading)
        assertEquals("じゅうよっか", counter("14日").reading)
        assertEquals(listOf("じゅうよっか", "じゅうよんにち"), counter("14日").allReadings)
        assertEquals("はつか", counter("20日").reading)
        assertEquals("にじゅうよっか", counter("24日").reading)
        assertEquals("じゅうごにち", counter("15日").reading)
        assertEquals("さんじゅういちにち", counter("31日").reading)
        assertEquals(3L, counter("3日").value)
        assertEquals(Kind.COUNTER, counter("3日").kind)
        assertEquals("日", counter("3日").counter)
    }

    @Test fun `months hours minutes floors and people readings`() {
        assertEquals("いちがつ", counter("1月").reading)
        assertEquals("しがつ", counter("4月").reading)
        assertEquals("しちがつ", counter("7月").reading)
        assertEquals("はちがつ", counter("8月").reading)
        assertEquals("くがつ", counter("9月").reading)
        assertEquals("じゅうにがつ", counter("12月").reading)

        assertEquals("いちじ", counter("1時").reading)
        assertEquals("よじ", counter("4時").reading)
        assertEquals("しちじ", counter("7時").reading)
        assertEquals("くじ", counter("9時").reading)
        assertEquals(listOf("くじ", "きゅうじ"), counter("9時").allReadings)
        assertEquals("にじゅうよじ", counter("24時").reading)

        assertEquals("いっぷん", counter("1分").reading)
        assertEquals("にふん", counter("2分").reading)
        assertEquals("さんぷん", counter("3分").reading)
        assertEquals("よんぷん", counter("4分").reading)
        assertEquals("ろっぷん", counter("6分").reading)
        assertEquals("はっぷん", counter("8分").reading)
        assertEquals("じゅっぷん", counter("10分").reading)
        assertEquals(listOf("じゅっぷん", "じっぷん"), counter("10分").allReadings)
        assertEquals("にじゅっぷん", counter("20分").reading)
        assertEquals("さんじゅっぷん", counter("30分").reading)
        assertEquals("よんじゅうななふん", counter("47分").reading)

        assertEquals("いっかい", counter("1階").reading)
        assertEquals("にかい", counter("2階").reading)
        assertEquals("さんがい", counter("3階").reading)
        assertEquals(listOf("さんがい", "さんかい"), counter("3階").allReadings)
        assertEquals("じゅっかい", counter("10階").reading)

        assertEquals("ひとり", counter("1人").reading)
        assertEquals("ふたり", counter("2人").reading)
        assertEquals("さんにん", counter("3人").reading)
        assertEquals("よにん", counter("4人").reading)
        assertEquals("じゅうよにん", counter("14人").reading)
        assertEquals("にじゅうにん", counter("20人").reading)
    }

    @Test fun `age year yen book hon hiki and other counters`() {
        assertEquals("いっさい", counter("1歳").reading)
        assertEquals("はっさい", counter("8歳").reading)
        assertEquals("じゅっさい", counter("10歳").reading)
        assertEquals("はたち", counter("20歳").reading)
        assertEquals(listOf("はたち", "にじゅっさい", "にじっさい"), counter("20歳").allReadings)
        assertEquals("はたち", counter("二十歳").reading)

        assertEquals("ごこ", counter("5個").reading)
        assertEquals("いっこ", counter("1個").reading)
        assertEquals("じゅっこ", counter("10個").reading)
        assertEquals("にかい", counter("2回").reading)
        assertEquals("さんかい", counter("3回").reading)
        assertEquals("いちねん", counter("1年").reading)
        assertEquals("よねん", counter("4年").reading)
        assertEquals("よえん", counter("4円").reading)
        assertEquals("じゅうえん", counter("10円").reading)
        assertEquals("よんまい", counter("4枚").reading)
        assertEquals("にだい", counter("2台").reading)
        assertEquals("さんけん", counter("3件").reading)
        assertEquals("いっぽん", counter("1本").reading)
        assertEquals("さんぼん", counter("3本").reading)
        assertEquals("ろっぽん", counter("6本").reading)
        assertEquals("はっぽん", counter("8本").reading)
        assertEquals("じゅっぽん", counter("10本").reading)
        assertEquals("いっさつ", counter("1冊").reading)
        assertEquals("さんびき", counter("3匹").reading)
        assertEquals("いちばん", counter("1番").reading)
        assertEquals("みっつ", counter("3つ").reading)
        assertEquals("さんじかん", counter("3時間").reading)
        assertEquals("ふつかかん", counter("2日間").reading)
        assertEquals("さんしゅうかん", counter("3週間").reading)
        assertEquals("さんかげつ", counter("3か月").reading)
        assertEquals("さんかげつ", counter("3ヶ月").reading)
        assertEquals("さんねんかん", counter("3年間").reading)
    }

    @Test fun `full-width digits and kanji counter expressions parse`() {
        val fullWidth = counter("３日")
        assertEquals("３日", fullWidth.surface)
        assertEquals(3L, fullWidth.value)
        assertEquals("みっか", fullWidth.reading)
        assertEquals("the 3rd day of the month / three days", NumericCounterLookup.definitions(fullWidth, "en").first())

        assertEquals("みっか", counter("三日").reading)
        assertEquals("じゅうえん", counter("十円").reading)
        assertEquals("いっぽん", counter("一本").reading)
    }

    // ── Definitions ────────────────────────────────────────────────────────

    @Test fun `counter definitions in English and Spanish`() {
        assertEquals(listOf("the 3rd day of the month / three days"), enDefs("3日"))
        assertEquals(listOf("el día 3 del mes / 3 días"), esDefs("3日"))

        assertEquals(listOf("August"), enDefs("8月"))
        assertEquals(listOf("agosto"), esDefs("8月"))

        assertEquals("9 o'clock", enDefs("9時").first())
        assertEquals("las 9 en punto", esDefs("9時").first())

        assertEquals(listOf("47 minutes"), enDefs("47分"))
        assertEquals(listOf("47 minutos"), esDefs("47分"))

        assertEquals(listOf("second / number 2"), enDefs("第2"))
        assertEquals(listOf("segundo / número 2"), esDefs("第2"))

        assertEquals(listOf("2nd floor"), enDefs("2階"))
        assertEquals(listOf("segundo piso"), esDefs("2階"))
        assertEquals(listOf("primer piso"), esDefs("1階"))

        assertEquals(listOf("3 people"), enDefs("3人"))
        assertEquals(listOf("3 personas"), esDefs("3人"))
        assertEquals(listOf("1 person"), enDefs("1人"))
        assertEquals(listOf("5 items"), enDefs("5個"))
        assertEquals(listOf("2 times"), enDefs("2回"))
        assertEquals(listOf("1 year"), enDefs("1年"))
        assertEquals("20 years old", enDefs("20歳").first())
        assertEquals(listOf("4 years old"), enDefs("4歳"))
        assertEquals(listOf("4 flat objects (sheets, plates, etc.)"), enDefs("4枚"))
        assertEquals(listOf("2 long objects (bottles, pencils, etc.)"), enDefs("2本"))
        assertEquals(listOf("1 book / volume"), enDefs("1冊"))
        assertEquals(listOf("3 small animals"), enDefs("3匹"))
        assertEquals(listOf("10 yen"), enDefs("10円"))
        assertEquals(listOf("10 yenes"), esDefs("10円"))
        assertEquals(listOf("2 machines / vehicles"), enDefs("2台"))
        assertEquals(listOf("3 cases / matters"), enDefs("3件"))
        assertEquals(listOf("number 1 / first"), enDefs("1番"))
        assertEquals(listOf("number 2 / second"), enDefs("2番"))
    }

    @Test fun `alternate readings produce a readings line`() {
        assertEquals(
            listOf("the 1st day of the month / one day", "readings: ついたち, いちにち"),
            enDefs("1日"),
        )
        assertEquals(
            listOf("9 o'clock", "readings: くじ, きゅうじ"),
            enDefs("9時"),
        )
        assertEquals(
            listOf("20 years old", "readings: はたち, にじゅっさい, にじっさい"),
            enDefs("20歳"),
        )
    }

    @Test fun `ordinals with a following counter`() {
        val secondTime = counter("第2回")
        assertEquals(Kind.ORDINAL, secondTime.kind)
        assertEquals("回", secondTime.counter)
        assertEquals("だいにかい", secondTime.reading)
        assertEquals(listOf("second (2 times) / number 2"), NumericCounterLookup.definitions(secondTime, "en"))
        assertEquals(listOf("segundo (2 veces) / número 2"), NumericCounterLookup.definitions(secondTime, "es"))
        assertEquals("だいいち", counter("第1").reading)
        assertEquals("だいよん", counter("第4").reading)
        assertEquals(listOf("だいよん", "だいし"), counter("第4").allReadings)
    }

    // ── Standalone numbers ─────────────────────────────────────────────────

    @Test fun `standalone number definitions include reading native count and numeral note`() {
        val three = counter("3")
        assertEquals(Kind.NUMBER, three.kind)
        assertEquals(3L, three.value)
        assertEquals("さん", three.reading)
        assertEquals(listOf("さん", "みっつ", "み"), three.allReadings)
        assertEquals(
            listOf(
                "three (3); number / numeral",
                "readings: さん (on), みっつ (native count), み (on)",
            ),
            NumericCounterLookup.definitions(three, "en"),
        )
        assertEquals(
            listOf(
                "tres (3); número / numeral",
                "lecturas: さん (on), みっつ (conteo nativo), み (on)",
            ),
            NumericCounterLookup.definitions(three, "es"),
        )
    }

    @Test fun `standalone numbers from zero to ten thousand`() {
        assertEquals("ゼロ", counter("0").reading)
        assertEquals("zero (0); number / numeral", enDefs("0").first())
        assertEquals("cero (0); número / numeral", esDefs("0").first())

        assertEquals("いち", counter("1").reading)
        assertEquals(listOf("いち", "ひとつ"), counter("1").allReadings)
        assertEquals("ten (10); number / numeral", enDefs("10").first())
        assertEquals("じゅう", counter("10").reading)
        assertEquals(listOf("じゅう", "とお"), counter("10").allReadings)
        assertEquals("one hundred (100); number / numeral", enDefs("100").first())
        assertEquals("ひゃく", counter("100").reading)
        assertEquals("one thousand (1000); number / numeral", enDefs("1000").first())
        assertEquals("せん", counter("1000").reading)
        assertEquals("ten thousand (10000); number / numeral", enDefs("10000").first())
        assertEquals("いちまん", counter("10000").reading)
        assertEquals(listOf("いちまん", "まん"), counter("10000").allReadings)

        // Full-width and kanji numerals get the same standalone treatment.
        assertEquals(3L, counter("３").value)
        assertEquals("さん", counter("３").reading)
        assertEquals(3L, counter("三").value)
        assertEquals("さん", counter("三").reading)
        assertEquals("ひゃく", counter("百").reading)
        assertEquals("ten thousand (10000); number / numeral", enDefs("一万").first())
    }

    // ── Scanning and context merging ───────────────────────────────────────

    @Test fun `finds each numeral-counter expression in a date and time line`() {
        val expressions = NumericCounterLookup.findExpressions("8月3日 午前9時47分")
        assertEquals(listOf("8月", "3日", "9時", "47分"), expressions.map { it.surface })
        assertEquals(
            listOf("はちがつ", "みっか", "くじ", "よんじゅうななふん"),
            expressions.map { it.reading },
        )
    }

    @Test fun `line-context lookups match drag and news token positions`() {
        val line = "8月3日 午前9時47分"
        fun contextFor(token: String): Pair<String, String> {
            val at = line.indexOf(token)
            return line.substring(0, at) to line.substring(at + token.length)
        }
        val month = contextFor("8")
        val day = contextFor("3")
        val hour = contextFor("9")
        val minute = contextFor("47")

        val monthMatch = NumericCounterLookup.lookup("8", month.first, month.second)
        assertEquals("8月", monthMatch?.surface)
        assertEquals("はちがつ", monthMatch?.reading)

        val dayMatch = NumericCounterLookup.lookup("3", day.first, day.second)
        assertEquals("3日", dayMatch?.surface)
        assertEquals("みっか", dayMatch?.reading)
        assertEquals("the 3rd day of the month / three days", NumericCounterLookup.definitions(dayMatch!!, "en").first())

        val hourMatch = NumericCounterLookup.lookup("9", hour.first, hour.second)
        assertEquals("9時", hourMatch?.surface)
        assertEquals("くじ", hourMatch?.reading)

        val minuteMatch = NumericCounterLookup.lookup("47", minute.first, minute.second)
        assertEquals("47分", minuteMatch?.surface)
        assertEquals("よんじゅうななふん", minuteMatch?.reading)
    }

    @Test fun `lookup merges a following counter`() {
        assertEquals("3日", NumericCounterLookup.lookup("3", contextAfter = "日")?.surface)
        assertEquals("みっか", NumericCounterLookup.lookup("3", contextAfter = "日")?.reading)
        assertEquals("3日", NumericCounterLookup.lookup("3", contextAfter = "日は晴れ")?.surface)
        assertEquals("3日間", NumericCounterLookup.lookup("3", contextAfter = "日間")?.surface)
        assertEquals("みっかかん", NumericCounterLookup.lookup("3", contextAfter = "日間")?.reading)
        assertEquals("8月", NumericCounterLookup.lookup("8", contextAfter = "月3日")?.surface)
        assertEquals("はちがつ", NumericCounterLookup.lookup("8", contextAfter = "月3日")?.reading)
        assertEquals("9時", NumericCounterLookup.lookup("9", contextAfter = "時47分")?.surface)
        assertEquals("くじ", NumericCounterLookup.lookup("9", contextAfter = "時47分")?.reading)
        assertEquals("47分", NumericCounterLookup.lookup("47", contextAfter = "分")?.surface)
        assertEquals("よんじゅうななふん", NumericCounterLookup.lookup("47", contextAfter = "分")?.reading)
        assertEquals("2階", NumericCounterLookup.lookup("2", contextAfter = "階")?.surface)
        assertEquals("にかい", NumericCounterLookup.lookup("2", contextAfter = "階")?.reading)
        assertEquals("3人", NumericCounterLookup.lookup("3", contextAfter = "人")?.surface)
        assertEquals("さんにん", NumericCounterLookup.lookup("3", contextAfter = "人")?.reading)
        assertEquals("1本", NumericCounterLookup.lookup("1", contextAfter = "本")?.surface)
        assertEquals("いっぽん", NumericCounterLookup.lookup("1", contextAfter = "本")?.reading)
        assertEquals("７月", NumericCounterLookup.lookup("７", contextAfter = "月")?.surface)
        assertEquals("しちがつ", NumericCounterLookup.lookup("７", contextAfter = "月")?.reading)
    }

    @Test fun `lookup merges a preceding number or ordinal prefix`() {
        val day = NumericCounterLookup.lookup("日", contextBefore = "3")
        assertEquals("3日", day?.surface)
        assertEquals("みっか", day?.reading)
        assertEquals(3L, day?.value)

        val hour = NumericCounterLookup.lookup("時", contextBefore = "午前9")
        assertEquals("9時", hour?.surface)
        assertEquals("くじ", hour?.reading)

        val second = NumericCounterLookup.lookup("2", contextBefore = "第")
        assertEquals("第2", second?.surface)
        assertEquals(Kind.ORDINAL, second?.kind)
        assertEquals("だいに", second?.reading)

        val secondWithCounter = NumericCounterLookup.lookup("2", contextBefore = "第", contextAfter = "回")
        assertEquals("第2回", secondWithCounter?.surface)
        assertEquals("だいにかい", secondWithCounter?.reading)

        val secondCounterTapped = NumericCounterLookup.lookup("2回", contextBefore = "第")
        assertEquals("第2回", secondCounterTapped?.surface)
        assertEquals("だいにかい", secondCounterTapped?.reading)

        val ordinalFromTap = NumericCounterLookup.lookup("第", contextAfter = "2")
        assertEquals("第2", ordinalFromTap?.surface)
        assertEquals("だいに", ordinalFromTap?.reading)

        val ordinalWithCounter = NumericCounterLookup.lookup("第", contextAfter = "2回")
        assertEquals("第2回", ordinalWithCounter?.surface)
        assertEquals("だいにかい", ordinalWithCounter?.reading)

        val counterAfterOrdinal = NumericCounterLookup.lookup("回", contextBefore = "第2")
        assertEquals("第2回", counterAfterOrdinal?.surface)
        assertEquals("だいにかい", counterAfterOrdinal?.reading)
    }

    @Test fun `lookup handles split digit runs trailing punctuation and standalone digits`() {
        val splitNumber = NumericCounterLookup.lookup("7", contextBefore = "第4", contextAfter = "分")
        assertEquals("第47分", splitNumber?.surface)
        assertTrue(splitNumber!!.kind == Kind.ORDINAL)

        val splitWithoutOrdinal = NumericCounterLookup.lookup("7", contextBefore = "4", contextAfter = "分")
        assertEquals("47分", splitWithoutOrdinal?.surface)
        assertEquals("よんじゅうななふん", splitWithoutOrdinal?.reading)

        val standalone = NumericCounterLookup.lookup("3")
        assertEquals(Kind.NUMBER, standalone?.kind)
        assertEquals(3L, standalone?.value)
        assertEquals("three (3); number / numeral", NumericCounterLookup.definitions(standalone!!, "en").first())

        val punctuated = NumericCounterLookup.lookup("3日。")
        assertEquals("3日", punctuated?.surface)
        assertEquals("みっか", punctuated?.reading)
    }

    @Test fun `hundred and thousand minute readings use expected sound changes`() {
        assertEquals("ひゃっぷん", counter("100分").reading)
        assertEquals("にひゃっぷん", counter("200分").reading)
        assertEquals("さんびゃっぷん", counter("300分").reading)
        assertEquals("せんぷん", counter("1000分").reading)
        assertEquals("にせんぷん", counter("2000分").reading)
    }

    @Test fun `lookup does not over-merge ordinary kanji words or unrelated text`() {
        assertNull(NumericCounterLookup.matchExact("一日中"))
        assertNull(NumericCounterLookup.lookup("一日中"))
        assertNull(NumericCounterLookup.lookup("三日月"))
        assertNull(NumericCounterLookup.lookup("日"))
        assertNull(NumericCounterLookup.lookup("日", contextBefore = "こん"))
        assertNull(NumericCounterLookup.lookup("第"))
        assertNull(NumericCounterLookup.lookup("今日"))
        assertNull(NumericCounterLookup.lookup("3abc"))
        assertNull(NumericCounterLookup.lookup("abc"))
        assertNull(NumericCounterLookup.lookup(""))
        assertNotNull(NumericCounterLookup.lookup("3"))
    }
}
