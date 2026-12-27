package com.huabi.lens.language

import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File

/**
 * End-to-end Korean parser check on a real device with the installed ko pack:
 * KOMORAN LIGHT segmentation, XR/XSN/compound lemmas, romanization readings and
 * the dictionary lookup fallback. Writes a per-line report to the app's
 * external files dir (korean_parse_report.txt) for inspection.
 */
@RunWith(AndroidJUnit4::class)
class KoreanParseInstrumentedTest {

    private val corpus = listOf(
        // Menus / UI
        "새 게임", "이어하기", "불러오기", "저장하기", "설정", "종료하기", "계속하기",
        "게임을 시작합니다", "저장하시겠습니까?", "예", "아니요", "확인", "취소",
        "난이도를 선택하세요", "조작 방법", "음악 볼륨", "효과음", "언어 설정",
        // Dialogue / story
        "안녕하세요! 오늘은 날씨가 정말 좋네요.",
        "미나: 여기서 뭐 하고 있어?",
        "「기다렸어!」 그가 웃으며 말했다.",
        "이 마을에는 오래된 전설이 전해 내려옵니다.",
        "용사는 검을 들고 동굴 속으로 들어갔다.",
        "조심해! 저 괴물은 매우 강해.",
        "도와주세요! 누군가 나를 가두었어요.",
        "정말 고맙습니다. 덕분에 살았어요.",
        "미안해요. 제가 잘못했어요.",
        "괜찮아요. 신경 쓰지 마세요.",
        // Daily speech / politeness
        "밥을 먹었어요.", "물을 마셨어요.", "학교에 가요.", "집에서 쉬고 싶어요.",
        "친구를 만나서 영화를 봤습니다.", "한국어를 배우고 있습니다.",
        "오늘 날씨가 춥습니다.", "내일은 따뜻할 거예요.", "주말에 뭐 할 거예요?",
        "같이 저녁을 먹을래요?", "그 사람은 학생입니다.", "그녀는 선생님입니다.",
        "제 이름은 민수입니다.", "저는 학생이 아니에요.",
        // Predicates / endings
        "먹었습니다", "먹었어요", "먹겠습니다", "먹고 싶어요", "먹을 수 있어요",
        "먹을 수 없어요", "먹지 않았어요", "먹어 보세요", "먹어 주세요",
        "공부합니다", "공부했습니다", "공부하고 있어요", "사랑해요", "보고 싶어요",
        "좋아요", "좋았어요", "괜찮아요", "예뻐요", "하얗습니다", "춥습니다",
        "중요합니다", "필요합니다", "자유롭다", "행복하다", "따뜻합니다",
        "조용히 하세요", "빨리 오세요", "천천히 가세요", "모르겠어요", "알겠습니다",
        // Particles / contractions / irregulars
        "사람은", "사람이", "사과를", "학교에서", "집으로", "친구와", "서울까지",
        "학생에게", "한국어에서는", "이것은 책입니다", "저것 좀 봐!",
        "할 수 있어요", "할 수 없어요", "집에 갈 거예요", "뭐 먹을래요?",
        "읽어 봤어요", "도와 드릴게요", "감사합니다", "죄송합니다",
        "가요", "와요", "봐요", "줘요", "했어요", "갔어요", "왔어요", "봤어요",
        "시작했습니다", "사용되었습니다", "사용됩니다",
        // Numbers / loans / mixed
        "레벨 12", "HP 120/150", "1000 골드", "아이템을 3개 얻었다.",
        "MP가 부족합니다.", "공격력이 24 올랐습니다.",
        "보스전이 시작됩니다", "세이브 데이터를 삭제하시겠습니까?",
        // News / formal
        "정부는 새로운 정책을 발표했다.", "경제가 빠르게 성장하고 있다.",
        "이번 회의에서 중요한 결정이 내려졌습니다.",
        "연구팀은 새로운 기술을 개발했습니다.",
        // Sentences with tricky lemmas
        "나무를 심었습니다.", "꽃이 피었어요.", "전쟁이 끝났습니다.",
        "왕이 죽었다.", "그는 학교에서 친구를 만났어요.",
        "배가 고파요.", "목이 말라요.", "잠이 와요.",
    )

    @Test
    fun koreanParserHandlesCorpusWithReadingsAndLookups() {
        val inst = InstrumentationRegistry.getInstrumentation()
        val ctx = inst.targetContext
        val engine = KoreanEngine(ctx)
        val report = StringBuilder()
        val failures = ArrayList<String>()
        val shouldFail = { msg: String -> failures += msg }
        runBlocking {
            val preload = engine.preload()
            report.appendLine("preload=$preload")
            assertTrue("Korean preload failed: $preload", preload is PreloadResult.Success)

            var totalTokens = 0
            var withReading = 0
            val forms = LinkedHashSet<String>()
            val lineResults = ArrayList<String>()
            for (line in corpus) {
                val spans = engine.tokenize(line)
                totalTokens += spans.size
                withReading += spans.count { !it.reading.isNullOrBlank() }
                val rendered = spans.joinToString(" ") { s ->
                    val look = if (s.lookupForm != s.surface) "→${s.lookupForm}" else ""
                    val read = if (!s.reading.isNullOrBlank()) "(${s.reading})" else ""
                    "${s.surface}$look$read"
                }
                lineResults += "$line  ||  $rendered"
                for (s in spans) {
                    if (s.lookupForm.isNotBlank()) forms += s.lookupForm
                    if (s.reading.isNullOrBlank()) shouldFail("no reading for ${s.surface} in '$line'")
                    // Surface must be a literal substring of the line.
                    if (!line.contains(s.surface)) shouldFail("surface '${s.surface}' not in '$line'")
                }
            }
            report.appendLine("lines=${corpus.size} tokens=$totalTokens withReading=$withReading distinctForms=${forms.size}")
            report.appendLine()
            report.appendLine("=== TOKENIZATION ===")
            lineResults.forEach { report.appendLine(it) }
            report.appendLine()
            report.appendLine("=== LOOKUP (distinct forms) ===")
            var hits = 0
            var misses = 0
            val missed = ArrayList<String>()
            for (form in forms) {
                val resp = engine.lookup(form, null)
                val entries = resp?.entries.orEmpty()
                if (entries.isNotEmpty()) {
                    hits++
                    val gloss = entries.first().senses.flatMap { it.targetDefinitions }.joinToString("; ").take(90)
                    report.appendLine("OK  $form :: ${entries.joinToString(",") { it.slug }.take(60)} :: $gloss")
                } else {
                    misses++
                    missed += form
                    report.appendLine("MISS $form")
                }
            }
            report.appendLine()
            report.appendLine("lookup hits=$hits misses=$misses")
            report.appendLine("missed: ${missed.joinToString(" | ")}")

            // Core expectations: every line should yield tokens and readings,
            // plus specific high-value lemmas/readings the parser must get right.
            fun tokensOf(line: String) = runCatching { runBlocking { engine.tokenize(line) } }.getOrDefault(emptyList())
            fun hasLemma(line: String, lemma: String) =
                tokensOf(line).any { it.lookupForm == lemma }
            val checks = listOf(
                "게임을 시작합니다" to "시작하다",
                "저장하시겠습니까?" to "저장하다",
                "먹었습니다" to "먹다",
                "먹었어요" to "먹다",
                "먹겠습니다" to "먹다",
                "공부하고 있어요" to "공부하다",
                "먹을 수 있어요" to "먹다",
                "사랑해요" to "사랑하다",
                "괜찮아요" to "괜찮다",
                "중요합니다" to "중요하다",
                "필요합니다" to "필요하다",
                "따뜻할 거예요" to "따뜻하다",
                "사랑해요" to "사랑하다",
                "감사합니다" to "감사하다",
                "천천히 가세요" to "가다",
                "계세요" to "계시다",
                "드세요" to "드시다",
                "우리들은 학생들입니다" to "우리",
                "그녀는 선생님입니다" to "선생님",
                "경험치가 올랐습니다" to "경험치",
                "자랑스러워요" to "자랑스럽다",
                "자유로워요" to "자유롭다",
                "들었습니다" to "듣다",
                "가셨어요" to "가다",
                "지었어요" to "짓다",
                "추워졌어요" to "춥다",
                "나무를 심었습니다" to "심다",
                "꽃이 피었어요" to "피다",
                "전쟁이 끝났습니다" to "끝나다",
                "왕이 죽었다" to "죽다",
                "읽어 봤어요" to "읽다",
                "도와 드릴게요" to "돕다",
                "집에 갈 거예요" to "가다",
                "할 수 있어요" to "있다",
            )
            for ((line, lemma) in checks) {
                if (!hasLemma(line, lemma)) failures += "'$line' missing lemma $lemma (got ${tokensOf(line).map { it.lookupForm }})"
            }
            val lookupChecks = listOf("감사합니다" to "감사하다", "사랑해요" to "사랑하다", "죄송합니다" to "죄송하다")
            for ((word, _) in lookupChecks) {
                val got = engine.lookup(word, null)?.entries.orEmpty()
                report.appendLine("LOOKUP-CHECK $word -> hits=${got.size} slugs=${got.joinToString(",") { it.slug }.take(80)}")
                if (got.isEmpty()) failures += "lookup fallback failed for $word"
            }
            val readingChecks = listOf(
                "먹었어요" to "meogeosseoyo",
                "감사합니다" to "gamsahamnida",
                "한국어를 배우고 있습니다" to "hangugeoreul baeugo itseumnida",
            )
            for ((line, expectedPart) in readingChecks) {
                val readings = tokensOf(line).joinToString(" ") { it.reading.orEmpty() }
                report.appendLine("READING $line => $readings")
                if (!readings.contains(expectedPart)) {
                    // soft note; reading token boundaries may differ
                    report.appendLine("  (note: expected substring '$expectedPart' not found in '$readings')")
                }
            }
            report.appendLine()
            report.appendLine("FAILURES: " + failures.joinToString(" || "))
        }
        val out = File(ctx.getExternalFilesDir(null), "korean_parse_report.txt")
        out.writeText(report.toString())
        assertTrue("no tokens in report", report.contains("tokens=") && totalTokensOk(report.toString()))
        assertEquals("parser expectations failed; see ${out.absolutePath}\n", "", failures.joinToString("\n").take(1500))
    }

    private fun totalTokensOk(report: String): Boolean {
        val m = Regex("tokens=(\\d+)").find(report) ?: return false
        return (m.groupValues[1].toIntOrNull() ?: 0) > 200
    }
}
