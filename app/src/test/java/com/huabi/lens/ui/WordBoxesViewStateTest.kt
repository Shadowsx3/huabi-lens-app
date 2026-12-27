package com.huabi.lens.ui

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.RectF
import android.view.View
import androidx.test.core.app.ApplicationProvider
import com.huabi.lens.overlayThemedContext
import com.huabi.lens.reader.study.KnowledgeStatus
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.GraphicsMode

/**
 * Local word knowledge on the word boxes: each box's outline tone comes from
 * the local state first (known green, learning amber, reviewing blue, ignored
 * dim grey, new the accent) with Sluka only as a fallback, and the existing
 * highlight/emphasis behaviour is unchanged.
 */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class WordBoxesViewStateTest {

    private val ctx: Context = overlayThemedContext(ApplicationProvider.getApplicationContext())
    private val view = WordBoxesView(ctx)

    private fun word(left: Float, surface: String) =
        TapLookupGeometry.WordBox(0, 0, 0, surface, RectF(left, 100f, left + 100f, 160f))

    private fun draw() {
        view.measure(
            View.MeasureSpec.makeMeasureSpec(1000, View.MeasureSpec.EXACTLY),
            View.MeasureSpec.makeMeasureSpec(600, View.MeasureSpec.EXACTLY),
        )
        view.layout(0, 0, 1000, 600)
        val bmp = Bitmap.createBitmap(1000, 600, Bitmap.Config.ARGB_8888)
        view.draw(Canvas(bmp))
        lastBitmap = bmp
    }

    private var lastBitmap: Bitmap? = null

    private fun edgeColor(left: Int): Int {
        draw()
        val bmp = requireNotNull(lastBitmap)
        // Scan a thin column at the top edge's middle for the strongest stroke pixel.
        var best = 0
        for (y in 98..103) {
            val px = bmp.getPixel(left + 50, y)
            if (Color.alpha(px) > Color.alpha(best)) best = px
        }
        return best
    }

    @Test fun `tones follow local states and fall back to Sluka only for new`() {
        view.setBoxes(
            listOf(
                word(100f, "a"),
                word(220f, "b"),
                word(340f, "c"),
                word(460f, "d"),
                word(580f, "e"),
            ),
            listOf(0, 0, 0, 0, 0),
            listOf(
                KnowledgeStatus.NEW,
                KnowledgeStatus.LEARNING,
                KnowledgeStatus.REVIEWING,
                KnowledgeStatus.KNOWN,
                KnowledgeStatus.IGNORED,
            ),
        )
        assertEquals(
            listOf(
                com.huabi.lens.vocab.states.LocalWordStates.WordBoxTone.ACCENT,
                com.huabi.lens.vocab.states.LocalWordStates.WordBoxTone.LEARNING,
                com.huabi.lens.vocab.states.LocalWordStates.WordBoxTone.REVIEWING,
                com.huabi.lens.vocab.states.LocalWordStates.WordBoxTone.KNOWN,
                com.huabi.lens.vocab.states.LocalWordStates.WordBoxTone.IGNORED,
            ),
            view.tonesForTest(),
        )
    }

    @Test fun `local state wins over a Sluka status, and still-new boxes use the Sluka colour`() {
        view.setBoxes(
            listOf(word(100f, "a"), word(220f, "b"), word(340f, "c"), word(460f, "d")),
            listOf(1, 5, 6, 0),
            listOf(KnowledgeStatus.NEW, KnowledgeStatus.NEW, KnowledgeStatus.LEARNING, KnowledgeStatus.KNOWN),
        )
        assertEquals(
            listOf(
                com.huabi.lens.vocab.states.LocalWordStates.WordBoxTone.LEARNING,
                com.huabi.lens.vocab.states.LocalWordStates.WordBoxTone.KNOWN,
                com.huabi.lens.vocab.states.LocalWordStates.WordBoxTone.LEARNING,
                com.huabi.lens.vocab.states.LocalWordStates.WordBoxTone.KNOWN,
            ),
            view.tonesForTest(),
        )
    }

    @Test fun `known is green, learning amber, reviewing blue and ignored dim grey`() {
        view.setBoxes(
            listOf(word(100f, "known")),
            emptyList(),
            listOf(KnowledgeStatus.KNOWN),
        )
        val known = edgeColor(100)
        assertTrue("known green: $known", Color.green(known) > Color.red(known))

        view.setBoxes(
            listOf(word(100f, "learning")),
            emptyList(),
            listOf(KnowledgeStatus.LEARNING),
        )
        val learning = edgeColor(100)
        assertTrue("learning amber: $learning", Color.red(learning) > Color.blue(learning))

        view.setBoxes(
            listOf(word(100f, "reviewing")),
            emptyList(),
            listOf(KnowledgeStatus.REVIEWING),
        )
        val reviewing = edgeColor(100)
        assertTrue("reviewing blue: $reviewing", Color.blue(reviewing) > Color.red(reviewing))

        view.setBoxes(
            listOf(word(100f, "ignored")),
            emptyList(),
            listOf(KnowledgeStatus.IGNORED),
        )
        val ignored = edgeColor(100)
        assertTrue("ignored is dimmed", Color.alpha(ignored) in 1 until 255)
        assertTrue(
            "ignored is grey: $ignored",
            kotlin.math.abs(Color.red(ignored) - Color.green(ignored)) < 12,
        )
    }

    @Test fun `emphasis still dims the other boxes with local states present`() {
        view.setBoxes(
            listOf(word(100f, "hello"), word(400f, "world")),
            emptyList(),
            listOf(KnowledgeStatus.LEARNING, KnowledgeStatus.KNOWN),
        )
        val beforeA = Color.alpha(edgeColor(100))
        val beforeB = Color.alpha(edgeColor(400))
        assertTrue(beforeA > 1 && beforeB > 1)

        view.setEmphasis(1)
        val dim = Color.alpha(edgeColor(100))
        val full = Color.alpha(edgeColor(400))
        assertTrue("the other box is dimmed but visible: $dim", dim in 1 until beforeA)
        assertEquals(full, Color.alpha(edgeColor(400)))

        view.setEmphasis(null)
        assertEquals(beforeA, Color.alpha(edgeColor(100)))
    }
}
