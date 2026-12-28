package com.huabi.lens.ui

import android.app.Application
import android.content.Context
import android.os.Looper
import android.view.View
import android.view.ViewGroup
import android.widget.TextView
import androidx.test.core.app.ApplicationProvider
import com.huabi.lens.R
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf

/**
 * The Anki settings page gains an "Export to Anki deck (.apkg)" entry that
 * is offered regardless of the chosen Anki app's install state and opens
 * [AnkiDeckExportActivity].
 */
@RunWith(RobolectricTestRunner::class)
class AnkiDeckExportSettingsRowTest {

    private val app: Application = ApplicationProvider.getApplicationContext()

    private fun idle() = shadowOf(Looper.getMainLooper()).idle()

    private fun clearPrefs() {
        app.getSharedPreferences("huabi_prefs", Context.MODE_PRIVATE).edit().clear().commit()
    }

    @Before
    fun setUp() = clearPrefs()

    @After
    fun tearDown() = clearPrefs()

    private fun allViews(root: View): List<View> =
        if (root is ViewGroup) listOf(root) + (0 until root.childCount).flatMap { allViews(root.getChildAt(it)) }
        else listOf(root)

    @Test
    fun `export row is shown before the Anki app is ready and opens the export screen`() {
        val controller = Robolectric.buildActivity(AnkiSettingsActivity::class.java).setup()
        idle()
        val activity = controller.get()
        val root = activity.findViewById<View>(R.id.ankiSettingsContent)
        val rowTitle = activity.getString(R.string.anki_export_row_label)
        val hint = activity.getString(R.string.anki_export_section_hint)

        val text = allViews(root).filterIsInstance<TextView>().firstOrNull { it.text.toString() == rowTitle }
        assertNotNull("export row title is present", text)
        assertTrue(
            "section hint is present",
            allViews(root).filterIsInstance<TextView>().any { it.text.toString() == hint },
        )

        var clickable: View = text!!
        while (!clickable.isClickable && clickable.parent is View) clickable = clickable.parent as View
        assertTrue("row is clickable", clickable.isClickable)
        clickable.performClick()
        idle()

        val started = shadowOf(activity).nextStartedActivity
        assertNotNull("export screen was started", started)
        assertEquals(AnkiDeckExportActivity::class.java.name, started!!.component?.className)
        controller.pause().stop().destroy()
    }

    @Test
    fun `export screen intent targets the export activity`() {
        val intent = AnkiDeckExportActivity.intent(app)
        assertEquals(AnkiDeckExportActivity::class.java.name, intent.component?.className)
        assertEquals(app.packageName, intent.component?.packageName)
    }
}
