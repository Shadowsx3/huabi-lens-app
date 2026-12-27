package com.huabi.lens.ui

import android.content.Context
import android.graphics.Rect
import android.os.Looper
import android.view.Display
import android.view.WindowManager
import androidx.test.core.app.ApplicationProvider
import com.huabi.lens.OcrManager
import com.huabi.lens.Prefs
import com.huabi.lens.language.TokenSpan
import com.huabi.lens.overlay.OverlayHost
import com.huabi.lens.overlay.OwnWindows
import com.huabi.lens.overlayThemedContext
import com.huabi.lens.reader.study.KnowledgeStatus
import com.huabi.lens.reader.study.WordKnowledgeStore
import com.huabi.lens.vocab.states.LocalWordStateSignals
import com.huabi.lens.vocab.states.LocalWordStates
import com.huabi.lens.vocab.states.WordStateActions
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import java.time.Duration

/**
 * Local word knowledge in the tap-to-lookup boxes: states stored on device
 * colour boxes without Sluka, a tap counts an encounter, a grade refreshes
 * the boxes live through the state signal, and the hide-known filter drops
 * local known and ignored boxes (and closes a card whose word becomes
 * hidden).
 */
@RunWith(RobolectricTestRunner::class)
class WordLookupSessionStateTest {

    private val ctx: Context = ApplicationProvider.getApplicationContext()
    private val host = OverlayHost(ctx, WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY)
    private val wm = OwnWindows.manager(ctx)!!
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main)
    private val view = WordBoxesView(overlayThemedContext(ctx))
    private var ended = 0
    private val tokenizer: suspend (String) -> List<TokenSpan> = { text ->
        text.split(' ').filter { it.isNotEmpty() }.map { TokenSpan(it, it) }
    }

    private val session by lazy {
        WordLookupSession(
            kit = LookupLensKit.overGame(
                context = ctx,
                displayCtx = ctx,
                wm = wm,
                overlayHost = host,
                displayId = Display.DEFAULT_DISPLAY,
            ),
            density = ctx.resources.displayMetrics.density,
            view = view,
            scope = scope,
            tokenize = { tokenizer(it) },
            onEnded = { ended++ },
            onBoxesSettled = {},
        )
    }

    private val helloWorld = line("hello world", 300, (0 until 11).map { 100 + it * 20 })

    private fun line(text: String, top: Int, lefts: List<Int>) = OcrManager.OcrLine(
        text = text,
        bounds = Rect(lefts.first(), top, lefts.last() + 20, top + 30),
        symbols = text.mapIndexedNotNull { i, ch ->
            if (ch == ' ') null
            else OcrManager.SymbolBox(ch.toString(), Rect(lefts[i], top, lefts[i] + 20, top + 30), i)
        },
    )

    @Before fun setUp() {
        Prefs(ctx).slukaHideKnownBoxes = false
        WordKnowledgeStore.resetForTest(ctx)
        LocalWordStateSignals.resetForTest()
    }

    @After fun tearDown() {
        session.release()
        scope.cancel()
        host.removeAll()
        com.huabi.lens.idleMainFor(Duration.ofSeconds(5))
        Prefs(ctx).slukaHideKnownBoxes = false
        WordKnowledgeStore.resetForTest(ctx)
        LocalWordStateSignals.resetForTest()
    }

    private fun settle() {
        val deadline = System.currentTimeMillis() + 3000
        while (session.pending && System.currentTimeMillis() < deadline) {
            shadowOf(Looper.getMainLooper()).idle()
            Thread.sleep(5)
        }
        shadowOf(Looper.getMainLooper()).idle()
    }

    private fun load(vararg lines: OcrManager.OcrLine) {
        session.load(lines.toList(), null, 0L)
        settle()
    }

    @Test fun `boxes take their tones from local states with no Sluka`() {
        WordStateActions.grade(ctx, "ja", "hello", KnowledgeStatus.LEARNING, reading = "hello")
        load(helloWorld)

        assertEquals(
            listOf(KnowledgeStatus.LEARNING, KnowledgeStatus.NEW),
            session.localBoxStatusesForTest(),
        )
        assertEquals(
            listOf(
                LocalWordStates.WordBoxTone.LEARNING,
                LocalWordStates.WordBoxTone.ACCENT,
            ),
            view.tonesForTest(),
        )
    }

    @Test fun `tapping a box records one local encounter`() {
        load(helloWorld)
        assertTrue(session.onTapAt(150f, 315f))

        val entry = WordKnowledgeStore.entry(ctx, "ja", "hello")
        assertNotNull(entry)
        assertEquals(1, entry!!.encounters)
        assertEquals(WordKnowledgeStore.SOURCE_ENCOUNTER, entry.source)
        assertEquals(KnowledgeStatus.NEW, entry.status)
    }

    @Test fun `a local grade refreshes the boxes live without reloading the lines`() {
        load(helloWorld)
        assertTrue(session.onTapAt(260f, 315f))
        assertTrue(session.hasCard)

        WordStateActions.grade(ctx, "ja", "world", KnowledgeStatus.REVIEWING)

        assertEquals(
            listOf(KnowledgeStatus.NEW, KnowledgeStatus.REVIEWING),
            session.localBoxStatusesForTest(),
        )
        assertEquals(
            listOf(
                LocalWordStates.WordBoxTone.ACCENT,
                LocalWordStates.WordBoxTone.REVIEWING,
            ),
            view.tonesForTest(),
        )
        assertTrue("the surviving card stays on its word", session.hasCard)
        assertEquals(0, ended)
    }

    @Test fun `hide known drops local known boxes offline and closes a card whose word becomes hidden`() {
        WordStateActions.grade(ctx, "ja", "hello", KnowledgeStatus.KNOWN)
        Prefs(ctx).slukaHideKnownBoxes = true
        load(helloWorld)

        assertEquals(listOf("world"), view.shownBoxes.map { it.surface })
        assertEquals(listOf(KnowledgeStatus.NEW), session.localBoxStatusesForTest())
        assertFalse("the hidden word takes no tap", session.onTapAt(150f, 315f))
        assertTrue("the remaining word still takes a tap", session.onTapAt(260f, 315f))
        assertTrue(session.hasCard)

        WordStateActions.grade(ctx, "ja", "world", KnowledgeStatus.KNOWN)

        assertTrue("every box is hidden now", view.shownBoxes.isEmpty())
        assertFalse("the card on the hidden word closed", session.hasCard)
        assertEquals("the presentation itself does not end", 0, ended)
    }

    @Test fun `local reviewing and learning boxes stay visible under hide known`() {
        WordStateActions.grade(ctx, "ja", "hello", KnowledgeStatus.REVIEWING)
        Prefs(ctx).slukaHideKnownBoxes = true
        load(helloWorld)

        assertEquals(listOf("hello", "world"), view.shownBoxes.map { it.surface })
        assertEquals(
            listOf(KnowledgeStatus.REVIEWING, KnowledgeStatus.NEW),
            session.localBoxStatusesForTest(),
        )
    }
}
