package com.huabi.lens.ui.emulator

import com.huabi.lens.language.SourceLangId
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class GbaTextAnalyzerTest {

    @Test fun `ocr language resolution uses kana hanzi script and header hints`() {
        assertEquals(
            SourceLangId.JA,
            GbaTextAnalyzer.resolveOcrLanguage("はじめから", SourceLangId.JA, SourceLangId.JA, SourceLangId.EN),
        )
        assertEquals(
            SourceLangId.JA,
            GbaTextAnalyzer.resolveOcrLanguage("開始", SourceLangId.JA, SourceLangId.JA, SourceLangId.JA),
        )
        assertEquals(
            SourceLangId.ZH,
            GbaTextAnalyzer.resolveOcrLanguage("开始游戏 复制 删除 退出", SourceLangId.ZH, SourceLangId.ZH, SourceLangId.JA),
        )
        assertEquals(
            SourceLangId.ZH_HANT,
            GbaTextAnalyzer.resolveOcrLanguage("開始遊戲 複製 刪除 退出", SourceLangId.ZH, SourceLangId.ZH_HANT, SourceLangId.EN),
        )
        assertEquals(
            SourceLangId.EN,
            GbaTextAnalyzer.resolveOcrLanguage("New Game Continue", SourceLangId.EN, SourceLangId.EN, SourceLangId.JA),
        )
        assertEquals(
            SourceLangId.KO,
            GbaTextAnalyzer.resolveOcrLanguage("저장하시겠습니까?", SourceLangId.KO, SourceLangId.KO, SourceLangId.EN),
        )
        assertEquals(
            SourceLangId.KO,
            GbaTextAnalyzer.resolveOcrLanguage("게임을 시작합니다", SourceLangId.KO, null, SourceLangId.JA),
        )
        assertNull(GbaTextAnalyzer.resolveOcrLanguage("  ... 123", SourceLangId.JA, SourceLangId.JA, SourceLangId.JA))
    }

    @Test fun `latin copyright footer does not hide a Japanese title screen`() {
        assertEquals(
            SourceLangId.JA,
            GbaTextAnalyzer.resolveOcrLanguage(
                "はじめから\nCAPCOM CO.,LTD.2001 ALL RIGHTS RESERVED.",
                SourceLangId.JA,
                SourceLangId.JA,
                SourceLangId.EN,
            ),
        )
        assertEquals(
            SourceLangId.JA,
            GbaTextAnalyzer.resolveOcrLanguage(
                "つづきから\n©CAPCOM CO., LTD. 2004 ALL RIGHTS RESERVED.",
                SourceLangId.JA,
                SourceLangId.JA,
                SourceLangId.EN,
            ),
        )
        // Pixel-font OCR noise in the copyright footer still gets ignored.
        assertEquals(
            SourceLangId.JA,
            GbaTextAnalyzer.resolveOcrLanguage(
                "はじめから\nヒ心APGロMC口.LTD.2001ALLRIGHTSRE3EFvED,",
                SourceLangId.JA,
                SourceLangId.JA,
                SourceLangId.EN,
            ),
        )
        // A screen that is only legal Latin text stays English.
        assertEquals(
            SourceLangId.EN,
            GbaTextAnalyzer.resolveOcrLanguage(
                "©CAPCOM CO.,LTD.2001 ALL RIGHTS RESERVED.",
                SourceLangId.JA,
                SourceLangId.JA,
                SourceLangId.EN,
            ),
        )
    }

    @Test fun `latin majority beats a stray CJK glyph and full width latin counts`() {
        assertEquals(
            SourceLangId.EN,
            GbaTextAnalyzer.resolveOcrLanguage("Save セーブ", SourceLangId.ZH, null, SourceLangId.EN),
        )
        assertEquals(
            SourceLangId.EN,
            GbaTextAnalyzer.resolveOcrLanguage("ＳＡＶＥ", SourceLangId.JA, null, SourceLangId.JA),
        )
        assertEquals(
            SourceLangId.EN,
            GbaTextAnalyzer.resolveOcrLanguage("HP 250/250", SourceLangId.JA, null, SourceLangId.EN),
        )
        assertEquals(
            SourceLangId.JA,
            GbaTextAnalyzer.resolveOcrLanguage("ゲームをセーブ", SourceLangId.JA, null, SourceLangId.EN),
        )
        assertEquals(
            SourceLangId.KO,
            GbaTextAnalyzer.resolveOcrLanguage("MP가 부족합니다", SourceLangId.KO, null, SourceLangId.EN),
        )
        for (line in listOf("HP 회복", "Lv.5 레벨", "Exp 50 획득", "Save 저장", "Gold 500 골드")) {
            assertEquals(
                line,
                SourceLangId.KO,
                GbaTextAnalyzer.resolveOcrLanguage(line, SourceLangId.KO, null, SourceLangId.EN),
            )
        }
    }

    @Test fun `ocr numeric parser repairs only date and time slots`() {
        assertEquals(
            "8月3日午前9時47分",
            GbaTextAnalyzer.repairOcrNumericContext("日月3日午前9時47分"),
        )
        assertEquals(
            "8月3日 午前9時47分",
            GbaTextAnalyzer.repairOcrNumericContext("日 月 3 日 午前 9 時 47 分"),
        )
        assertEquals(
            "午前9時41分",
            GbaTextAnalyzer.repairOcrNumericContext("午前g時4l分"),
        )
        // Ordinary prose with the same glyphs stays untouched.
        assertEquals("日月", GbaTextAnalyzer.repairOcrNumericContext("日月"))
        assertEquals("午前9時47分", GbaTextAnalyzer.repairOcrNumericContext("午前9時47分"))
        assertEquals("八月三日", GbaTextAnalyzer.repairOcrNumericContext("八月三日"))
        assertEquals("B S 時", GbaTextAnalyzer.repairOcrNumericContext("B S 時"))
    }

    @Test fun `english fallback tokens normalize curly apostrophes and drop edge apostrophes`() {
        val tokens = GbaTextAnalyzer.fallbackTokensForTest("'em don’t stop, it’s fine.")
        assertEquals(listOf("em", "don’t", "stop", "it’s", "fine"), tokens.map { it.surface })
        assertEquals(listOf("em", "don't", "stop", "it's", "fine"), tokens.map { it.lookupForm })
    }

    @Test fun `hangul text resolves to Korean in the shared language detector`() {
        assertEquals(
            SourceLangId.KO,
            com.huabi.lens.emulator.GbaLanguageDetector.detectFromText("계속하기", SourceLangId.EN),
        )
        assertEquals(
            SourceLangId.KO,
            com.huabi.lens.emulator.GbaLanguageDetector.detectFromText("한국어", SourceLangId.JA),
        )
    }

    @Test fun `hangul fallback tokens carry romanization`() {
        val tokens = GbaTextAnalyzer.fallbackTokensForTest("안녕하세요 게임")
        assertEquals(listOf("안녕하세요", "게임"), tokens.map { it.surface })
        assertEquals("annyeonghaseyo", tokens[0].reading)
        assertEquals("geim", tokens[1].reading)
    }

    @Test fun `ocr cleanup joins split CJK and keeps lines and English spacing`() {
        assertEquals("今天天气很好\nNext level", GbaTextAnalyzer.cleanOcrText(" 今 天 天 气 很 好 \n\n Next  level  "))
        assertEquals("我开始游戏", GbaTextAnalyzer.cleanOcrText("我 开 始\n游 戏").replace("\n", ""))
        assertEquals("", GbaTextAnalyzer.cleanOcrText("   \n  "))
        assertEquals("Hello world", GbaTextAnalyzer.cleanOcrText("Hello   world"))
    }

    @Test fun `language label is non blank for supported gba languages`() {
        for (lang in listOf(SourceLangId.JA, SourceLangId.ZH, SourceLangId.ZH_HANT, SourceLangId.KO, SourceLangId.EN)) {
            assertTrue(lang.code, GbaTextAnalyzer.languageLabel(lang).isNotBlank())
        }
    }

    @Test
    fun `game frame is scaled to an OCR working resolution`() {
        // A 900x600 screen capture becomes 1800x1200 for OCR.
        val short = GbaTextAnalyzer.ocrFrameScale(900, 600)
        assertEquals(1200f, 600 * short, 0.5f)
        assertEquals(1800, (900 * short).toInt())
        // Already large enough: no upscale and no shrink.
        assertEquals(1f, GbaTextAnalyzer.ocrFrameScale(2000, 1200), 0f)
        assertEquals(1f, GbaTextAnalyzer.ocrFrameScale(2400, 1600), 0f)
        // Small native-ish frame scales up exactly to the working size.
        val tiny = GbaTextAnalyzer.ocrFrameScale(240, 160)
        assertEquals(1800, (240 * tiny).toInt())
        assertEquals(1200, (160 * tiny).toInt())
        // A wide frame stops at the long-side cap instead of exploding.
        val wide = GbaTextAnalyzer.ocrFrameScale(2000, 1000)
        assertEquals(2200, (2000 * wide).toInt())
        assertEquals(1100, (1000 * wide).toInt())
        // Invalid dimensions stay neutral.
        assertEquals(1f, GbaTextAnalyzer.ocrFrameScale(0, 100), 0f)
    }

    @Test
    fun `clean OCR keeps line breaks while joining spaced CJK on one line`() {
        assertEquals(
            "按 START 键\n退出\n萨姆斯 数据",
            GbaTextAnalyzer.cleanOcrText("  按 START 键 \n\n退 出\r\n萨姆斯   数据 "),
        )
        // OCR glyph spacing between single CJK characters is repaired, while
        // meaningful spaces between word runs and menu columns survive.
        assertEquals(
            "世界が 平和に なりますように\nセーブ\nやめる",
            GbaTextAnalyzer.cleanOcrText("世 界 が  平和に なりますように\nセーブ\nやめる"),
        )
        assertEquals(
            "안녕하세요\n게임을 시작합니다",
            GbaTextAnalyzer.cleanOcrText("안 녕 하 세 요\n게임을 시작합니다"),
        )
    }

    @Test
    fun `unknown Chinese singleton runs merge into name chips`() {
        fun tok(surface: String, reading: String = "") =
            GbaTextAnalyzer.Token(0, surface, surface, reading)
        val merged = GbaTextAnalyzer.mergeChineseSingletons(
            listOf(
                tok("萨", "sà"), tok("姆", "mǔ"), tok("斯", "sī"),
                tok("数据", "shù jù"), tok("能量", "néng liàng"),
                tok("我", "wǒ"), tok("的", "de"),
                tok("密", "mì"), tok("特", "tè"), tok("罗", "luó"), tok("德", "dé"),
            ),
            com.huabi.lens.language.SourceLangId.ZH,
        )
        assertEquals(
            listOf("萨姆斯", "数据", "能量", "我", "的", "密特罗德"),
            merged.map { it.surface },
        )
        assertEquals("sà mǔ sī", merged.first().reading)
        assertEquals("mì tè luó dé", merged.last().reading)
        // Japanese tokenization is left alone.
        val ja = listOf(tok("サ", "サ"), tok("ム", "ム"), tok("ス", "ス"))
        assertEquals(
            listOf("サ", "ム", "ス"),
            GbaTextAnalyzer.mergeChineseSingletons(ja, com.huabi.lens.language.SourceLangId.JA)
                .map { it.surface },
        )
        // A lone unknown character is not merged with nothing.
        assertEquals(
            listOf("斯"),
            GbaTextAnalyzer.mergeChineseSingletons(
                listOf(tok("斯", "sī")),
                com.huabi.lens.language.SourceLangId.ZH,
            ).map { it.surface },
        )
    }

    @Test
    fun `grammar notes keep pinyin and furigana readings`() {
        val ja = com.huabi.lens.grammar.GrammarPoint(
            id = "teiru",
            pattern = "〜ている",
            reading = "",
            romaji = "te iru",
            level = "N5",
            meaning = "is doing",
            formation = "Verb-て + いる",
            notes = "Shows an action in progress.",
            examples = listOf(
                com.huabi.lens.grammar.GrammarExample(
                    ja = "私は本を読んでいます。",
                    furigana = "{私|わたし}は{本|ほん}を{読|よ}んでいます。",
                    en = "I am reading a book.",
                ),
            ),
            tags = emptyList(),
        )
        val jaNote = GbaTextAnalyzer.grammarNoteFrom(ja)
        assertEquals("te iru", jaNote.reading)
        assertEquals(1, jaNote.examples.size)
        assertEquals("私(わたし)は本(ほん)を読(よ)んでいます。", jaNote.examples[0].reading)
        assertEquals("I am reading a book.", jaNote.examples[0].translation)

        val zh = com.huabi.lens.grammar.GrammarPoint(
            id = "neng",
            pattern = "能 + 动词",
            reading = "",
            romaji = "néng + dòngcí",
            level = "HSK1",
            meaning = "can; be able to",
            formation = "能 + 动词",
            notes = "",
            examples = listOf(
                com.huabi.lens.grammar.GrammarExample(
                    ja = "我能说中文。",
                    furigana = "",
                    en = "I can speak Chinese.",
                    pinyin = "wǒ néng shuō zhōngwén",
                ),
            ),
            tags = emptyList(),
            language = "zh",
            langTag = "zh-Hans",
        )
        val zhNote = GbaTextAnalyzer.grammarNoteFrom(zh)
        assertEquals("néng + dòngcí", zhNote.reading)
        assertEquals("wǒ néng shuō zhōngwén", zhNote.examples[0].reading)

        assertEquals(
            "今日(きょう)は天気(てんき)がいいです。",
            GbaTextAnalyzer.furiganaMarkupToReading("{今日|きょう}は{天気|てんき}がいいです。"),
        )
        assertEquals("", GbaTextAnalyzer.furiganaMarkupToReading(""))
    }

    @Test
    fun `menu cursor arrows and D misreads are stripped without touching English words`() {
        assertEquals("はじめから", GbaTextAnalyzer.cleanGameItemForTest("》はじめから"))
        assertEquals("おとこのこ！", GbaTextAnalyzer.cleanGameItemForTest("▶ おとこのこ！"))
        assertEquals("はじめから", GbaTextAnalyzer.cleanGameItemForTest("D はじめから"))
        assertEquals("はじめから", GbaTextAnalyzer.cleanGameItemForTest("Dはじめから"))
        assertEquals("セーブ", GbaTextAnalyzer.cleanGameItemForTest("□ セーブ"))
        assertEquals("Do it", GbaTextAnalyzer.cleanGameItemForTest("Do it"))
        assertEquals("Dr. Mario", GbaTextAnalyzer.cleanGameItemForTest("Dr. Mario"))
        assertEquals("Dボタン", GbaTextAnalyzer.cleanGameItemForTest("Dボタン"))
        assertEquals("おとこのこ！", GbaTextAnalyzer.cleanGameItemForTest("レおとこのこ！"))
        assertEquals("レアアイテム", GbaTextAnalyzer.cleanGameItemForTest("レアアイテム"))
        assertEquals("おとこのこ!", GbaTextAnalyzer.cleanGameItemForTest("じおとごのこ!"))
        assertEquals("おんなのこ!", GbaTextAnalyzer.cleanGameItemForTest("おんなのご!"))
        assertEquals("ホームページごっこ", GbaTextAnalyzer.cleanGameItemForTest("ホームページだっこ"))
        assertEquals("はじめから", GbaTextAnalyzer.cleanGameItemForTest("トはじめから"))
        assertEquals("はじめから", GbaTextAnalyzer.cleanGameItemForTest("じはじめから"))
        assertEquals("おなまえをどうぞ!", GbaTextAnalyzer.cleanGameItemForTest("おなまえをどうそ!"))
        assertEquals("おとこのこ!", GbaTextAnalyzer.cleanGameItemForTest("ひおとこのこ!"))
        assertEquals("おとこのこ!", GbaTextAnalyzer.cleanGameItemForTest("ひ おとこのこ!"))
        assertEquals("おんなのこ!", GbaTextAnalyzer.cleanGameItemForTest("ひおんなのこ!"))
    }

    @Test
    fun `decorative frame OCR noise is dropped while real dialogue survives`() {
        assertTrue(GbaTextAnalyzer.isDecorativeOcrNoiseForTest("いきき記き記き記"))
        assertTrue(GbaTextAnalyzer.isDecorativeOcrNoiseForTest("フわセフルまキたをまセナルまたをまをまたな"))
        assertTrue(GbaTextAnalyzer.isDecorativeOcrNoiseForTest("学学恋"))
        assertTrue(GbaTextAnalyzer.isDecorativeOcrNoiseForTest("店学学"))
        assertFalse(GbaTextAnalyzer.isDecorativeOcrNoiseForTest("はじめまして！あなたは…？"))
        assertFalse(GbaTextAnalyzer.isDecorativeOcrNoiseForTest("おんなのこ！"))
        assertFalse(GbaTextAnalyzer.isDecorativeOcrNoiseForTest("ホームページごっこ"))
        assertFalse(GbaTextAnalyzer.isDecorativeOcrNoiseForTest("わくわくどきどき"))
        assertFalse(GbaTextAnalyzer.isDecorativeOcrNoiseForTest("ありがとうございます"))
        assertFalse(GbaTextAnalyzer.isDecorativeOcrNoiseForTest("セーブ"))
        assertTrue(GbaTextAnalyzer.isDecorativeOcrNoiseForTest("r"))
        assertTrue(GbaTextAnalyzer.isDecorativeOcrNoiseForTest("アたセまルをキわをすたままルキわをまたままたな"))
        assertFalse(GbaTextAnalyzer.isDecorativeOcrNoiseForTest("コンピューターをつかってゲームをする"))
        assertFalse(GbaTextAnalyzer.isDecorativeOcrNoiseForTest("わくわくどきどきする"))
        assertFalse(GbaTextAnalyzer.isDecorativeOcrNoiseForTest("A"))
    }

    @Test
    fun `tiny kana fragments on screen edges are dropped but real labels survive`() {
        assertTrue(
            GbaTextAnalyzer.isTinyEdgeFragmentForTest(
                text = "ア", height = 20, dominantLineHeight = 77, centerY = 100, frameHeight = 1200,
            ),
        )
        assertTrue(
            GbaTextAnalyzer.isTinyEdgeFragmentForTest(
                text = "セま", height = 18, dominantLineHeight = 80, centerY = 300, frameHeight = 1200,
            ),
        )
        assertFalse(
            GbaTextAnalyzer.isTinyEdgeFragmentForTest(
                text = "はい", height = 40, dominantLineHeight = 77, centerY = 600, frameHeight = 1200,
            ),
        )
        assertFalse(
            GbaTextAnalyzer.isTinyEdgeFragmentForTest(
                text = "Lv 5", height = 20, dominantLineHeight = 77, centerY = 100, frameHeight = 1200,
            ),
        )
        assertFalse(
            GbaTextAnalyzer.isTinyEdgeFragmentForTest(
                text = "はじめまして！", height = 20, dominantLineHeight = 77, centerY = 100, frameHeight = 1200,
            ),
        )
    }

    @Test
    fun `wrapped dialogue lines merge but stacked menu choices do not`() {
        assertTrue(
            GbaTextAnalyzer.shouldMergeWrappedTextsForTest(
                listOf("誰か……誰かが", "「やったことにするんだ"),
            ),
        )
        assertTrue(
            GbaTextAnalyzer.shouldMergeWrappedTextsForTest(
                listOf("今日はいい天気", "ですね。"),
            ),
        )
        assertFalse(
            GbaTextAnalyzer.shouldMergeWrappedTextsForTest(
                listOf("おとこのこ!", "おんなのこ!"),
            ),
        )
        assertFalse(
            GbaTextAnalyzer.shouldMergeWrappedTextsForTest(
                listOf("はじめから", "ホームページごっこ"),
            ),
        )
    }

    @Test
    fun `prose line breaks split a new sentence but keep wrapped lines and ellipses together`() {
        assertTrue(GbaTextAnalyzer.endsSentenceLine("これは長い文章の終わりです。"))
        assertTrue(GbaTextAnalyzer.endsSentenceLine("Wait, really?!"))
        assertTrue(GbaTextAnalyzer.endsSentenceLine("「行きましょう。」"))
        assertTrue(GbaTextAnalyzer.endsSentenceLine("She said \"stop.\""))
        assertFalse(GbaTextAnalyzer.endsSentenceLine("これは文の途中で改行された"))
        assertFalse(GbaTextAnalyzer.endsSentenceLine("ちょっと待って…"))
        assertFalse(GbaTextAnalyzer.endsSentenceLine("and then..."))
        assertFalse(GbaTextAnalyzer.endsSentenceLine(""))
    }

    @Test
    fun `thai text survives OCR cleanup noise checks and fallback tokenization`() {
        val thai = "สวัสดีครับ"
        assertEquals(thai, GbaTextAnalyzer.cleanOcrText("  $thai  "))
        assertEquals(thai, GbaTextAnalyzer.cleanGameItemForTest(thai))
        assertFalse(GbaTextAnalyzer.isDecorativeOcrNoiseForTest(thai))
        assertFalse(GbaTextAnalyzer.isDecorativeOcrNoiseForTest("ฉันกินข้าวกับเพื่อนที่ร้าน"))

        val tokens = GbaTextAnalyzer.fallbackTokensForTest("สวัสดีครับ ยินดีต้อนรับ")
        assertEquals(listOf("สวัสดีครับ", "ยินดีต้อนรับ"), tokens.map { it.surface })
        assertEquals(listOf("สวัสดีครับ", "ยินดีต้อนรับ"), tokens.map { it.lookupForm })
        assertEquals(listOf("", ""), tokens.map { it.reading })
        assertTrue(GbaTextAnalyzer.languageLabel(SourceLangId.TH).isNotBlank())
    }
}
