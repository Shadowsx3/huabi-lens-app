package com.huabi.lens.ui.emulator

import android.graphics.BitmapFactory
import android.os.SystemClock
import android.util.Log
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.huabi.lens.language.SourceLangId
import kotlinx.coroutines.runBlocking
import org.json.JSONObject
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File

/**
 * Runs the real on-device game OCR pipeline over generated Japanese, Simplified
 * Chinese and Traditional Chinese GBA-style screens (pixel fonts, menus,
 * dialogue boxes, status grids, lists, yes/no prompts, mixed Latin/numbers,
 * scanlines). The screens are original synthetic test fixtures under
 * androidTest/assets/gba_ocr_synthetic.
 *
 * Writes a full per-sample report to the app's external files directory as
 * gba_ocr_report.txt and logs a compact table, so quality can be inspected
 * without re-running the device test.
 */
@RunWith(AndroidJUnit4::class)
class GbaSyntheticOcrTest {

    @Test
    fun syntheticGameScreensAreReadSplitAndTokenized() {
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        val appCtx = instrumentation.targetContext
        val testAssets = instrumentation.context.assets
        val manifest = JSONObject(
            testAssets.open("gba_ocr_synthetic/manifest.json").bufferedReader().use { it.readText() },
        )
        val samples = manifest.getJSONArray("samples")
        val report = StringBuilder()
        val failures = ArrayList<String>()
        var total = 0
        var passed = 0

        report.appendLine("GBA synthetic OCR suite (${samples.length()} samples)")
        report.appendLine("id | lang | ms | items | coverage | found/expected | readings | grammar")

        for (i in 0 until samples.length()) {
            val sample = samples.getJSONObject(i)
            val id = sample.getString("id")
            val file = sample.getString("file")
            val lang = SourceLangId.fromCode(sample.getString("lang")) ?: continue
            val expected = buildList {
                val arr = sample.getJSONArray("expected")
                for (j in 0 until arr.length()) add(arr.getString(j))
            }
            val minItems = sample.optInt("minItems", 2)
            val bmp = testAssets.open("gba_ocr_synthetic/$file").use { BitmapFactory.decodeStream(it) }
            val started = SystemClock.elapsedRealtime()
            val screen = runBlocking {
                GbaTextAnalyzer.recognizeScreen(
                    ctx = appCtx,
                    bitmap = bmp,
                    forcedLanguage = lang,
                    cachedDetected = lang,
                    headerHint = lang,
                    appLanguage = lang,
                )
            }
            val elapsed = SystemClock.elapsedRealtime() - started
            bmp.recycle()
            total++
            val items = screen?.items.orEmpty()
            val normalized = (screen?.text ?: "").replace(Regex("\\s+"), "")
            val found = expected.count { keyword ->
                normalized.contains(keyword.replace(Regex("\\s+"), ""))
            }
            val coverage = if (expected.isEmpty()) 0f else found.toFloat() / expected.size
            val tokens = if (screen != null) {
                runBlocking { GbaTextAnalyzer.tokenize(appCtx, screen.text, lang) }
            } else {
                emptyList()
            }
            val readingCount = tokens.count { it.reading.isNotBlank() }
            val grammar = if (screen != null) {
                runBlocking { GbaTextAnalyzer.grammarNotes(appCtx, screen.text, lang) }
            } else {
                emptyList()
            }
            val ok = screen != null && coverage >= 0.6f && items.size >= minItems
            if (ok) passed++
            val line = buildString {
                append(id).append(" | ").append(lang.code).append(" | ").append(elapsed).append("ms")
                append(" | items=").append(items.size).append("(min ").append(minItems).append(")")
                append(" | cov=").append(String.format("%.0f%%", coverage * 100f))
                append(" | ").append(found).append("/").append(expected.size)
                append(" | readings=").append(readingCount).append("/").append(tokens.size)
                append(" | grammar=").append(grammar.joinToString(",") { it.pattern })
                append(if (ok) " | PASS" else " | CHECK")
            }
            report.appendLine(line)
            report.appendLine("  text: " + (screen?.text ?: "<none>").replace("\n", " ⏎ "))
            if (screen != null && items.size > 1) {
                report.appendLine("  items: " + items.joinToString(" ⏎ "))
            }
            val missing = expected.filterNot { normalized.contains(it.replace(Regex("\\s+"), "")) }
            if (missing.isNotEmpty()) {
                report.appendLine("  missing: " + missing.joinToString(", "))
            }
            if (!ok) {
                failures += "$id (cov=${"%.0f".format(coverage * 100)}%, items=${items.size}, missing=$missing)"
            }
            Log.i("GbaSynthOcr", line)
        }

        val summary = "passed $passed/$total (threshold: 80% of screens with >=60% keywords and item split)"
        report.insert(0, summary + "\n")
        val outFile = File(appCtx.getExternalFilesDir(null), "gba_ocr_report.txt")
        outFile.writeText(report.toString())
        Log.i("GbaSynthOcr", "report written to ${outFile.absolutePath}")
        Log.i("GbaSynthOcr", summary)
        Log.i("GbaSynthOcr", "failed/check samples: " + failures.joinToString(" ; "))
        assertTrue(
            "$summary\n" + failures.joinToString("\n") + "\n" + outFile.absolutePath,
            total > 0 && passed.toFloat() / total >= 0.8f,
        )
    }
}
