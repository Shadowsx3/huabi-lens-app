package com.huabi.lens.ui

import android.app.Activity
import android.os.Bundle
import android.os.Looper
import android.view.Display
import android.view.View
import com.huabi.lens.R
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.android.controller.ActivityController
import java.time.Duration

/**
 * The word card's close button and smart vertical placement: a word in the
 * upper display opens its card below the word, one near the bottom opens it
 * above, and definitions cards carry a small close button that dismisses
 * the lens on its own tap.
 */
@RunWith(RobolectricTestRunner::class)
class MagnifierLensCloseTest {

    class Host : Activity() {
        override fun onCreate(savedInstanceState: Bundle?) {
            setTheme(R.style.Theme_Huabi)
            super.onCreate(savedInstanceState)
        }
    }

    private lateinit var controller: ActivityController<Host>
    private lateinit var lens: MagnifierLens
    private var dismissals = 0

    private fun section(word: String, reading: String) = LensSection(
        WordDefinitionData(word, reading, emptyList(), freqScore = 0, isCommon = false),
        label = null, opens = true, anki = false,
    )

    @Before
    fun setUp() {
        DefinitionShells.reset()
        controller = Robolectric.buildActivity(Host::class.java).setup()
        val activity = controller.get()
        lens = MagnifierLens(activity, activity.windowManager, Display.DEFAULT_DISPLAY)
        lens.onDismiss = { dismissals++ }
    }

    @After
    fun tearDown() {
        lens.dismiss()
        controller.pause().stop().destroy()
        com.huabi.lens.idleMainFor(Duration.ofSeconds(5))
        DefinitionShells.reset()
    }

    private fun boolField(name: String): Boolean =
        MagnifierLens::class.java.getDeclaredField(name).apply { isAccessible = true }.getBoolean(lens)

    @Test
    fun `word in the upper part of the display opens its card below the word`() {
        // 720x1604 display; word at y=300 near the top has far more room below.
        lens.show(360, 300, 720, 1604, anchorHeight = 40)
        assertTrue("card is placed below the anchor (flipped)", boolField("lastFlipped"))
        assertTrue("the fixed edge is the card's top", (boolField("lastFlipped")))
    }

    @Test
    fun `word near the bottom opens its card above the word`() {
        lens.show(360, 1350, 720, 1604, anchorHeight = 40)
        assertFalse("card is placed above the anchor", boolField("lastFlipped"))
    }

    @Test
    fun `the close button is hidden in zoom and loading, shows on definitions, and dismisses on tap`() {
        lens.show(360, 300, 720, 1604, anchorHeight = 40)
        assertTrue(lens.makeInteractive())
        val close = lens.closeForTest()
        assertTrue("close exists", close != null)
        assertEquals("hidden in zoom mode", View.GONE, close!!.visibility)

        lens.setLoading("面白い", "おもしろい")
        shadowOf(Looper.getMainLooper()).idle()
        assertEquals("hidden while loading", View.GONE, close.visibility)

        lens.setDefinitions(section("面白い", "おもしろい"))
        shadowOf(Looper.getMainLooper()).idle()
        assertEquals("shown with definitions", View.VISIBLE, close.visibility)
        assertTrue("close button takes its own tap", close.performClick())
        assertEquals("the tap dismissed the lens", 1, dismissals)
    }

    @Test
    fun `with an onCloseTap owner the close button calls it and keeps the lens up`() {
        var closes = 0
        lens.onCloseTap = { closes++ }
        lens.show(360, 300, 720, 1604, anchorHeight = 40)
        assertTrue(lens.makeInteractive())
        lens.setDefinitions(section("面白い", "おもしろい"))
        shadowOf(Looper.getMainLooper()).idle()
        val close = requireNotNull(lens.closeForTest())
        assertEquals(View.VISIBLE, close.visibility)

        assertTrue(close.performClick())

        assertEquals(1, closes)
        assertEquals("the owner closes the card, not the lens", 0, dismissals)
        assertTrue("the lens stays", lens.isInteractive)
    }

}
