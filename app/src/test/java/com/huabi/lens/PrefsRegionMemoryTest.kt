package com.huabi.lens

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/**
 * Remembered OCR/capture region: drawn or picked regions are saved to the
 * region list and selected for the display, displays without their own entry
 * follow the last region chosen, the picker's display persists, and deleting
 * a region drops stale selected ids.
 */
@RunWith(RobolectricTestRunner::class)
class PrefsRegionMemoryTest {

    private val ctx: Context = ApplicationProvider.getApplicationContext()

    private fun sp() = ctx.getSharedPreferences("huabi_prefs", Context.MODE_PRIVATE)

    @Before fun clearPrefs() { sp().edit().clear().commit() }
    @After fun tearDown() { sp().edit().clear().commit() }

    @Test
    fun `remembering a drawn region adds it once and selects it`() {
        val prefs = Prefs(ctx)
        prefs.setRegionList(emptyList())
        val saved = prefs.rememberRegionSelection(0, RegionEntry("", 0.1f, 0.4f, 0.2f, 0.8f))
        assertTrue(saved.id.isNotEmpty())
        assertTrue(prefs.getRegionList().any { it.id == saved.id })
        assertEquals(saved.id, prefs.selectedRegionIdForDisplay(0))

        // Drawing the same bounds again (fresh random id) matches the stored one.
        val again = prefs.rememberRegionSelection(0, RegionEntry("", 0.1f, 0.4f, 0.2f, 0.8f))
        assertEquals(saved.id, again.id)
        assertEquals(1, prefs.getRegionList().size)
    }

    @Test
    fun `another display follows the last chosen region across instances`() {
        val prefs = Prefs(ctx)
        prefs.setRegionList(emptyList())
        val saved = prefs.rememberRegionSelection(3, RegionEntry("Game", 0.2f, 0.5f, 0.1f, 0.9f))
        assertEquals(saved.id, prefs.selectedRegionIdForDisplay(7))
        // A fresh Prefs (runs legacy migration) must not lose the fallback.
        assertEquals(saved.id, Prefs(ctx).selectedRegionIdForDisplay(9))
    }

    @Test
    fun `picker remembers its active display`() {
        val prefs = Prefs(ctx)
        prefs.regionPickerDisplayId = 5
        assertEquals(5, Prefs(ctx).regionPickerDisplayId)
    }

    @Test
    fun `pruning drops selections whose region no longer exists`() {
        val prefs = Prefs(ctx)
        prefs.setRegionList(emptyList())
        prefs.rememberRegionSelection(0, RegionEntry("Old", 0.2f, 0.5f, 0.1f, 0.9f))
        prefs.setRegionList(listOf(RegionEntry("Kept", 0f, 1f, 0f, 1f, id = "kept")))
        prefs.pruneSelectedRegionIds()
        assertEquals("", prefs.selectedRegionIdForDisplay(0))
        assertEquals("", prefs.selectedRegionIdForDisplay(4))

        prefs.setSelectedRegionIdForDisplay(0, "kept")
        prefs.pruneSelectedRegionIds()
        assertEquals("kept", prefs.selectedRegionIdForDisplay(0))
        assertEquals("kept", Prefs(ctx).selectedRegionIdForDisplay(4))
    }
}
