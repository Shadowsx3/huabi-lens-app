package com.huabi.lens.chinese

import android.app.Activity
import android.content.Context
import android.os.Bundle
import android.os.Looper
import android.text.Spanned
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.TextView
import androidx.test.core.app.ApplicationProvider
import com.huabi.lens.Prefs
import com.huabi.lens.R
import com.huabi.lens.language.PreloadResult
import com.huabi.lens.language.SourceLangId
import com.huabi.lens.language.SourceLanguageEngine
import com.huabi.lens.language.SourceLanguageEngines
import com.huabi.lens.language.SourceLanguageProfiles
import com.huabi.lens.language.TokenSpan
import com.huabi.lens.model.CharacterDetail
import com.huabi.lens.model.DictionaryEntry
import com.huabi.lens.model.DictionaryResponse
import com.huabi.lens.model.HanziDetail
import com.huabi.lens.model.HanziEntry
import com.huabi.lens.model.Headword
import com.huabi.lens.model.Sense
import com.huabi.lens.ui.AnkiSendResult
import com.huabi.lens.ui.CardMode
import com.huabi.lens.ui.FuriganaSpan
import com.huabi.lens.ui.OverlayAlert
import com.huabi.lens.ui.SentenceContext
import com.huabi.lens.ui.WordDetailBinder
import com.huabi.lens.ui.WordLensHost
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.android.controller.ActivityController
import org.robolectric.util.ReflectionHelpers
import java.util.concurrent.ConcurrentHashMap

/**
 * The native word detail page for Traditional Chinese: with the pinyin
 * preference on, the header carries one ruby span per hanzi and the Hanzi
 * breakdown keeps each entry's own pinyin. Uses a fake engine and the real
 * [WordDetailBinder] in a Robolectric activity.
 */
@RunWith(RobolectricTestRunner::class)
class ChineseWordCardDetailPinyinTest {

    class Host : Activity() {
        override fun onCreate(savedInstanceState: Bundle?) {
            setTheme(R.style.Theme_Huabi)
            super.onCreate(savedInstanceState)
        }
    }

    private companion object {
        val ENTRY = DictionaryEntry(
            slug = "銀行",
            packId = 1L,
            isCommon = true,
            tags = emptyList(),
            jlpt = emptyList(),
            headwords = listOf(Headword("銀行", "yín háng")),
            senses = listOf(
                Sense(
                    targetDefinitions = listOf("bank"),
                    partsOfSpeech = listOf("noun"),
                    tags = emptyList(),
                    restrictions = emptyList(),
                    info = emptyList(),
                ),
            ),
            freqScore = 100,
        )
        val YIN = HanziDetail(
            literal = '銀',
            entries = listOf(HanziEntry(listOf("yín"), listOf("silver", "money"))),
            isCommon = true, freqScore = 3,
        )
        val HANG = HanziDetail(
            literal = '行',
            entries = listOf(
                HanziEntry(listOf("háng"), listOf("row", "profession")),
                HanziEntry(listOf("xíng"), listOf("to walk", "to go")),
            ),
            isCommon = false, freqScore = 4,
        )
    }

    private class FakeEngine : SourceLanguageEngine {
        override val profile = SourceLanguageProfiles[SourceLangId.ZH_HANT]
        val breakdowns = mutableListOf<Triple<String, String?, String>>()
        override suspend fun preload(): PreloadResult = PreloadResult.Success
        override suspend fun tokenize(text: String): List<TokenSpan> = listOf(TokenSpan(text, text))
        override suspend fun lookup(word: String, reading: String?): DictionaryResponse? =
            if (word == "銀行") DictionaryResponse(listOf(ENTRY)) else null
        override suspend fun characterBreakdown(
            written: String,
            reading: String?,
            targetLang: String,
        ): List<CharacterDetail> {
            breakdowns += Triple(written, reading, targetLang)
            return if (written == "銀行") listOf(YIN, HANG) else emptyList()
        }
        override fun close() {}
    }

    private class QuietUi : WordDetailBinder.Ui {
        var alive = true
        override val isAlive: Boolean get() = alive
        override fun sentenceContext(): SentenceContext? = null
        override fun wordLens(): WordLensHost? = null
        override fun openDictionaryWord(word: String, reading: String?, surface: String?, lookupForm: String, lookupReading: String?) {}
        override fun openWordDetail(word: String, reading: String?, surface: String?, lookupForm: String, lookupReading: String?) {}
        override fun openAnkiReview(args: WordDetailBinder.WordAnkiArgs) {}
        override fun openFieldMapping(result: AnkiSendResult.NeedsMapping, mode: CardMode, fallback: WordDetailBinder.WordAnkiArgs) {}
        override fun present(builder: OverlayAlert.Builder) {}
        override fun launchOneTap(
            send: suspend () -> Pair<AnkiSendResult, CardMode>,
            presentResult: (Pair<AnkiSendResult, CardMode>) -> Unit,
        ) {}
        override fun onAskNeedsLlm() {}
    }

    private val app: Context = ApplicationProvider.getApplicationContext()
    private lateinit var controller: ActivityController<Host>
    private lateinit var activity: Host
    private lateinit var root: View
    private lateinit var binder: WordDetailBinder
    private val ui = QuietUi()
    private val engine = FakeEngine()
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)

    private fun sp() = app.getSharedPreferences("huabi_prefs", Context.MODE_PRIVATE)

    @Suppress("UNCHECKED_CAST")
    private val engines: ConcurrentHashMap<SourceLangId, SourceLanguageEngine>
        get() = ReflectionHelpers.getStaticField(SourceLanguageEngines::class.java, "cache")

    @Before fun setUp() {
        sp().edit().clear().commit()
        Prefs(app).sourceLang = "zh-Hant"
        Prefs(app).setTarget("en")
        Prefs(app).showPinyinInDefinitions = true
        engines[SourceLangId.ZH_HANT] = engine
        controller = Robolectric.buildActivity(Host::class.java).setup()
        activity = controller.get()
    }

    @After fun tearDown() {
        ui.alive = false
        if (::binder.isInitialized) binder.release()
        scope.cancel()
        controller.pause().stop().destroy()
        idle()
        SourceLanguageEngines.release(SourceLangId.ZH_HANT)
        sp().edit().clear().commit()
    }

    private fun idle() = shadowOf(Looper.getMainLooper()).idle()

    private fun awaitUntil(what: String, done: () -> Boolean) {
        val deadline = System.currentTimeMillis() + 10_000
        while (true) {
            idle()
            if (done()) return
            check(System.currentTimeMillis() < deadline) { "never: $what" }
            Thread.sleep(5)
        }
    }

    private fun all(v: View): List<View> =
        listOf(v) + ((v as? ViewGroup)?.let { g -> (0 until g.childCount).flatMap { all(g.getChildAt(it)) } }.orEmpty())

    private fun contentTexts(): List<String> =
        all(root.findViewById<ViewGroup>(R.id.detailContent)).filterIsInstance<TextView>().map { it.text.toString() }

    @Test fun `the Traditional word detail header gets per-hanzi pinyin ruby and keeps both hanzi readings`() {
        root = LayoutInflater.from(activity).inflate(R.layout.bottom_sheet_word_detail, null)
        activity.setContentView(root)
        binder = WordDetailBinder(activity, scope, ui)
        binder.bind(
            root,
            WordDetailBinder.Args(word = "銀行", reading = "yín háng", surface = null, screenshotPath = null),
        )

        val header = root.findViewById<TextView>(R.id.tvDetailHeadword)
        awaitUntil("the header draws two pinyin ruby spans over 銀行") {
            val text = header.text
            text.toString() == "銀行" && text is Spanned &&
                text.getSpans(0, text.length, FuriganaSpan::class.java).size == 2
        }
        val spanned = header.text as Spanned
        val spans = spanned.getSpans(0, spanned.length, FuriganaSpan::class.java)
            .sortedBy { spanned.getSpanStart(it) }
        assertEquals(
            listOf(0..0, 1..1),
            spans.map { spanned.getSpanStart(it)..(spanned.getSpanEnd(it) - 1) },
        )

        awaitUntil("the Hanzi breakdown draws each entry's pinyin") {
            val texts = contentTexts()
            "Hanzi" in texts && "PINYIN:" in texts && "yín" in texts && "háng" in texts && "xíng" in texts
        }
        val texts = contentTexts()
        assertTrue(texts.toString(), texts.containsAll(listOf("銀", "silver, money", "PINYIN:", "yín")))
        assertTrue(texts.toString(), texts.containsAll(listOf("行", "row, profession", "háng")))
        assertTrue(texts.toString(), texts.containsAll(listOf("to walk, to go", "xíng")))
        assertEquals(listOf(Triple("銀行", "yín háng", "en")), engine.breakdowns)
    }
}
