package com.huabi.lens.ui

import android.app.Activity
import android.os.Bundle
import android.view.View
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import com.huabi.lens.R
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner

/**
 * The retro quick-settings rows keep the ids, tags, value-update behaviour
 * and 52dp touch height the floating menu's expanded panel and the existing
 * quick-settings tests rely on.
 */
@RunWith(RobolectricTestRunner::class)
class QuickSettingsRowsRetroTest {

    class Host : Activity() {
        override fun onCreate(savedInstanceState: Bundle?) {
            setTheme(R.style.Theme_Huabi)
            super.onCreate(savedInstanceState)
        }
    }

    private val activity: Host = Robolectric.buildActivity(Host::class.java).setup().get()
    private val container = LinearLayout(activity).apply { orientation = LinearLayout.VERTICAL }
    private val dp = activity.resources.displayMetrics.density

    @Test fun `rows keep ids, tags, styling and the 52dp touch height`() {
        val overlays = QuickSetting(QuickSetting.Id.OVERLAYS, "Overlays", "Translation") {}
        val open = QuickSetting(
            QuickSetting.Id.OPEN_APP, "Open Huabi Lens", icon = R.drawable.ic_open_in_new,
        ) {}
        QuickSettingsRows.populate(container, listOf(overlays, open), iconTint = 0xFF112233.toInt())
        assertEquals(2, container.childCount)

        val rowHeight = (QuickSettingsRows.CELL_HEIGHT_DP * dp).toInt()
        val valueRow = container.getChildAt(0)
        val linkRow = container.getChildAt(1)
        assertEquals(QuickSetting.Id.OVERLAYS, valueRow.getTag(R.id.quickSettingRow))
        assertEquals(QuickSetting.Id.OPEN_APP, linkRow.getTag(R.id.quickSettingRow))
        assertEquals("value row is CELL_HEIGHT_DP tall", rowHeight, valueRow.layoutParams.height)
        assertEquals("link row is CELL_HEIGHT_DP tall", rowHeight, linkRow.layoutParams.height)
        assertNotNull("value row has a retro background", valueRow.background)
        assertNotNull("link row has a retro background", linkRow.background)

        val title = valueRow.findViewById<TextView>(R.id.tvRowTitle)
        val value = valueRow.findViewById<TextView>(R.id.tvRowValue)
        val chevron = valueRow.findViewById<View>(R.id.ivRowChevron)
        assertEquals("Overlays", title.text.toString())
        assertEquals("Translation", value.text.toString())
        assertEquals(View.GONE, chevron.visibility)
        assertNotNull("value chip has a background", value.background)
        val outlineColor = title.currentTextColor
        assertEquals("link title shares the ink colour", outlineColor, linkRow.findViewById<TextView>(R.id.tvRowTitle).currentTextColor)

        assertNull("a link row has no value", linkRow.findViewById<TextView?>(R.id.tvRowValue))
        val icon = linkRow.findViewById<ImageView>(R.id.ivRowIcon)
        assertNotNull(icon.drawable)
        assertEquals(0xFF112233.toInt(), icon.imageTintList!!.defaultColor)
    }

    @Test fun `setting a value updates the shown value chip`() {
        val overlays = QuickSetting(QuickSetting.Id.OVERLAYS, "Overlays", "Translation") {}
        QuickSettingsRows.populate(container, listOf(overlays), iconTint = 0)
        overlays.value = "Furigana"
        assertEquals("Furigana", container.getChildAt(0).findViewById<TextView>(R.id.tvRowValue).text.toString())
    }
}
