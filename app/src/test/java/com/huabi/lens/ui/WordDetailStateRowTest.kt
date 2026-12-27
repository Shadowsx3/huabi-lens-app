package com.huabi.lens.ui

import android.app.Activity
import android.content.Context
import android.os.Bundle
import android.os.Looper
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.LinearLayout
import android.widget.ProgressBar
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
import com.huabi.lens.model.DictionaryEntry
import com.huabi.lens.model.DictionaryResponse
import com.huabi.lens.model.Headword
import com.huabi.lens.model.Sense
import com.huabi.lens.reader.study.KnowledgeStatus
import com.huabi.lens.reader.study.WordKnowledgeStore
import com.huabi.lens.sluka.SlukaStore
import com.huabi.lens.vocab.states.LocalWordStateSignals
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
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
 * The local word-knowledge row on a word's detail page, with no Sluka server
 * configured: New / Learning / Reviewing / Known / Ignored chips always
 * show, tapping a chip stores the local grade with its reading, and Undo
 * restores the state before the tap (or removes a newly created entry).
 */
@RunWith(RobolectricTestRunner::class)
class WordDetailStateRowTest {

    class Host : Activity() {
        override fun onCreate(savedInstanceState: Bundle?) {
            setTheme(R.style.Theme_Huabi)
            super.onCreate(savedInstanceState)
        }
    }

    private companion object {
        val TODAY = DictionaryEntry(
            slug = "今日", packId = 1L, isCommon = true, tags = emptyList(), jlpt = emptyList(),
            headwords = listOf(Headword("今日", "きょう", pitch = listOf(1))),
            senses = listOf(Sense(listOf("today"), listOf("noun"), emptyList(), emptyList(), emptyList())),
        )
    }

    private class FakeEngine : SourceLanguageEngine {
        override val profile = SourceLanguageProfiles[SourceLangId.JA]
        override suspend fun preload(): PreloadResult = PreloadResult.Success
        override suspend fun tokenize(text: String): List<TokenSpan> = listOf(TokenSpan(text, text))
        override suspend fun lookup(word: String, reading: String?): DictionaryResponse? {
            val found = if (word == "今日") TODAY else null
            return found?.let { DictionaryResponse(listOf(it)) }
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
        WordKnowledgeStore.resetForTest(app)
        LocalWordStateSignals.resetForTest()
        Prefs(app).sourceLang = "ja"
        Prefs(app).setTarget("en")
        engines[SourceLangId.JA] = engine
        controller = Robolectric.buildActivity(Host::class.java).setup()
        activity = controller.get()
    }

    @After fun tearDown() {
        ui.alive = false
        if (::binder.isInitialized) binder.release()
        scope.cancel()
        controller.pause().stop().destroy()
        shadowOf(Looper.getMainLooper()).idle()
        SourceLanguageEngines.release(SourceLangId.JA)
        WordKnowledgeStore.resetForTest(app)
        LocalWordStateSignals.resetForTest()
        sp().edit().clear().commit()
    }

    private fun idle() = shadowOf(Looper.getMainLooper()).idle()

    private val content: LinearLayout get() = root.findViewById(R.id.detailContent)

    private fun all(v: View): List<View> =
        listOf(v) + ((v as? ViewGroup)?.let { g -> (0 until g.childCount).flatMap { all(g.getChildAt(it)) } }.orEmpty())

    private fun texts(): List<TextView> = all(content).filterIsInstance<TextView>()

    private fun text(res: Int): TextView =
        texts().single { it.text.toString() == activity.getString(res) }

    private fun open(word: String) {
        root = LayoutInflater.from(activity).inflate(R.layout.bottom_sheet_word_detail, null)
        activity.setContentView(root)
        binder = WordDetailBinder(activity, scope, ui)
        binder.bind(root, WordDetailBinder.Args(word = word, reading = null, surface = null, screenshotPath = null))
        val deadline = System.currentTimeMillis() + 10_000
        while (true) {
            idle()
            if ((0 until content.childCount).none { content.getChildAt(it) is ProgressBar }) break
            check(System.currentTimeMillis() < deadline) { "never: the lookup of $word is answered" }
            Thread.sleep(5)
        }
    }

    @Test fun `the local grade row shows without Sluka and grades locally with undo`() {
        assertFalse("precondition: no Sluka server", SlukaStore.isConnected(app))
        open("今日")

        assertNotNull(text(R.string.word_state_title))
        assertNotNull(text(R.string.word_state_source_local))
        for (res in listOf(
            R.string.word_state_new,
            R.string.word_state_learning,
            R.string.word_state_reviewing,
            R.string.word_state_known,
            R.string.word_state_ignored,
        )) {
            assertNotNull(text(res))
        }

        val known = text(R.string.word_state_known)
        val undo = text(R.string.word_state_undo)
        assertEquals(View.GONE, undo.visibility)
        assertTrue(known.performClick())
        idle()

        val entry = WordKnowledgeStore.entry(app, "ja", "今日")
        assertNotNull(entry)
        assertEquals(KnowledgeStatus.KNOWN, entry!!.status)
        assertTrue("the reading is stored with the grade", entry.reading.isNotBlank())
        assertTrue(known.isSelected)
        assertFalse(text(R.string.word_state_learning).isSelected)
        assertEquals(View.VISIBLE, undo.visibility)

        assertTrue(undo.performClick())
        idle()

        assertNull("undo removes the entry the tap created", WordKnowledgeStore.entry(app, "ja", "今日"))
        assertEquals(View.GONE, undo.visibility)
        assertEquals(KnowledgeStatus.NEW, WordKnowledgeStore.status(app, "ja", "今日"))
        assertFalse(known.isSelected)
    }

    @Test fun `changing the grade updates the selected chip and undo restores the previous grade`() {
        open("今日")
        text(R.string.word_state_learning).performClick()
        idle()
        assertEquals(KnowledgeStatus.LEARNING, WordKnowledgeStore.status(app, "ja", "今日"))
        val learning = text(R.string.word_state_learning)
        assertTrue(learning.isSelected)

        text(R.string.word_state_known).performClick()
        idle()
        assertEquals(KnowledgeStatus.KNOWN, WordKnowledgeStore.status(app, "ja", "今日"))
        assertTrue(text(R.string.word_state_known).isSelected)

        text(R.string.word_state_undo).performClick()
        idle()
        assertEquals(KnowledgeStatus.LEARNING, WordKnowledgeStore.status(app, "ja", "今日"))
        assertTrue("the previous chip is selected again", text(R.string.word_state_learning).isSelected)
        assertFalse(text(R.string.word_state_known).isSelected)
    }
}
