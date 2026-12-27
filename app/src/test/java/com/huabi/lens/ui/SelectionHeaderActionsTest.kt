package com.huabi.lens.ui

import android.app.Activity
import android.content.ClipboardManager
import android.content.Context
import android.os.Bundle
import android.os.Looper
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.view.View.MeasureSpec
import android.widget.FrameLayout
import android.widget.TextView
import androidx.test.core.app.ApplicationProvider
import com.huabi.lens.Prefs
import com.huabi.lens.R
import com.huabi.lens.model.TextSegments
import com.huabi.lens.model.TranslationResult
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
import org.robolectric.shadows.ShadowToast

/**
 * The first-class results header actions: Copy on the Translation header,
 * and the optional sentence Anki action a host can place there instead of a
 * floating pill (the selection panel).
 */
@RunWith(RobolectricTestRunner::class)
class SelectionHeaderActionsTest {

    class Host : Activity() {
        override fun onCreate(savedInstanceState: Bundle?) {
            setTheme(R.style.Theme_Huabi)
            super.onCreate(savedInstanceState)
        }
    }

    private val app: Context = ApplicationProvider.getApplicationContext()
    private lateinit var controller: ActivityController<Host>
    private lateinit var activity: Host
    private lateinit var root: View
    private lateinit var binder: TranslationSectionBinder
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)

    @Before
    fun setUp() {
        clearPrefs()
        controller = Robolectric.buildActivity(Host::class.java).setup()
        activity = controller.get()
        root = LayoutInflater.from(activity).inflate(R.layout.fragment_translation_result, null)
        binder = TranslationSectionBinder(
            root, activity, Prefs(activity), scope, TtsAlertTarget.InActivity(activity),
            PopoverHost(root as FrameLayout),
        )
        binder.setupSectionButtons({})
    }

    @After
    fun tearDown() {
        binder.release()
        scope.cancel()
        controller.pause().stop().destroy()
        shadowOf(Looper.getMainLooper()).idle()
        clearPrefs()
    }

    private fun clearPrefs() {
        app.getSharedPreferences("huabi_prefs", Context.MODE_PRIVATE).edit().clear().commit()
    }

    private fun result(translation: String = "The joke was too funny.") =
        TranslationResult(
            originalText = "その冗談は面白くなさすぎた。",
            segments = TextSegments.ofText("その冗談は面白くなさすぎた。"),
            translatedText = translation, timestamp = "",
            backendDisplayName = "Firefox Translations", langContext = Prefs(app).langContext(),
        )

    private fun layOutHeader(id: Int) {
        val width = (activity.resources.displayMetrics.density * 900).toInt()
        val header = root.findViewById<ViewGroup>(id)
        header.measure(
            MeasureSpec.makeMeasureSpec(width, MeasureSpec.EXACTLY),
            MeasureSpec.makeMeasureSpec(0, MeasureSpec.UNSPECIFIED),
        )
        header.layout(0, 0, header.measuredWidth, header.measuredHeight)
    }

    private fun shown(id: Int) = root.findViewById<View>(id).visibility == View.VISIBLE

    @Test
    fun `Copy on the Translation header copies the translation and shows Copied`() {
        binder.updateLabels()
        binder.applyOriginalVisibility()
        binder.applyTranslationVisibility()
        binder.bindTargetReady(result())
        layOutHeader(R.id.targetHeaderRow)

        assertTrue("the copy action is inline on the translation header", shown(R.id.btnCopyTranslation))
        root.findViewById<View>(R.id.btnCopyTranslation).performClick()

        val clip = activity.getSystemService(ClipboardManager::class.java)
            .primaryClip?.getItemAt(0)?.text?.toString()
        assertEquals("The joke was too funny.", clip)
        assertEquals(activity.getString(R.string.toast_copied), ShadowToast.getTextOfLatestToast())
    }

    @Test
    fun `a hidden Translation takes its Copy action with it`() {
        val prefs = Prefs(activity)
        binder.updateLabels()
        prefs.hideTranslationSection = true
        binder.applyOriginalVisibility()
        binder.applyTranslationVisibility()
        binder.bindTargetReady(result())
        layOutHeader(R.id.targetHeaderRow)

        assertEquals(View.GONE, root.findViewById<View>(R.id.btnCopyTranslation).visibility)
    }

    @Test
    fun `a locked selection card keeps both texts visible, hides the eyes, and offers its close action`() {
        val prefs = Prefs(activity)
        prefs.hideOriginalSection = true
        prefs.hideTranslationSection = true
        binder.lockSectionsVisible = true
        binder.updateLabels()
        binder.bindTargetReady(result())
        layOutHeader(R.id.sourceHeaderRow)
        layOutHeader(R.id.targetHeaderRow)

        assertEquals("Original stays visible", View.VISIBLE, root.findViewById<View>(R.id.cardOriginal).visibility)
        assertEquals("Translation stays visible", View.VISIBLE, root.findViewById<View>(R.id.cardTranslation).visibility)
        assertEquals("Original eye gone", View.GONE, root.findViewById<View>(R.id.btnToggleOriginal).visibility)
        assertEquals("Translation eye gone", View.GONE, root.findViewById<View>(R.id.btnToggleTranslation).visibility)

        var closed = 0
        binder.onClosePanel = { closed++ }
        layOutHeader(R.id.targetHeaderRow)
        assertTrue("the close action is inline", shown(R.id.btnClosePanel))
        root.findViewById<View>(R.id.btnClosePanel).performClick()
        assertEquals(1, closed)

        binder.toggleTranslationHidden()
        assertEquals("toggling is locked out", View.VISIBLE, root.findViewById<View>(R.id.cardTranslation).visibility)
    }

    @Test
    fun `sentence Anki appears in the Translation header only when the host offers it, and runs its review`() {
        var opened = 0
        binder.updateLabels()
        binder.applyOriginalVisibility()
        binder.applyTranslationVisibility()
        binder.bindTargetReady(result())
        layOutHeader(R.id.targetHeaderRow)

        assertEquals("not offered yet", View.GONE, root.findViewById<View>(R.id.btnAnkiTranslation).visibility)

        binder.onOpenSentenceAnki = { opened++ }
        layOutHeader(R.id.targetHeaderRow)
        assertTrue("offered action is inline", shown(R.id.btnAnkiTranslation))
        root.findViewById<View>(R.id.btnAnkiTranslation).performClick()
        assertEquals(1, opened)

        // A hidden Translation card hides the action with the rest of its card.
        val prefs = Prefs(activity)
        prefs.hideTranslationSection = true
        binder.applyTranslationVisibility()
        layOutHeader(R.id.targetHeaderRow)
        assertEquals(View.GONE, root.findViewById<View>(R.id.btnAnkiTranslation).visibility)

        // Withdrawn again: it leaves.
        prefs.hideTranslationSection = false
        binder.applyTranslationVisibility()
        binder.onOpenSentenceAnki = null
        layOutHeader(R.id.targetHeaderRow)
        assertEquals(View.GONE, root.findViewById<View>(R.id.btnAnkiTranslation).visibility)
    }
}
