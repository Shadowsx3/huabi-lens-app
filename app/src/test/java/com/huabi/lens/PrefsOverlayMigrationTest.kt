package com.huabi.lens

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/**
 * The capture's overlay mode ([Prefs.captureOverlayMode]): it inherits
 * auto-translate's until set, its legacy boxes switch migrates once
 * (off = None, on = inherit), a read coerces to what the source language
 * offers without rewriting, and auto-translate's own pref never reads a
 * mode live cannot paint. The capture's, the camera's and the import tool's
 * own properties read the coerced value too.
 */
@RunWith(RobolectricTestRunner::class)
class PrefsOverlayMigrationTest {

    private val ctx: Context = ApplicationProvider.getApplicationContext()

    private fun sp() =
        ctx.getSharedPreferences("huabi_prefs", Context.MODE_PRIVATE)

    @Before fun clearPrefs() { sp().edit().clear().commit() }
    @After fun tearDown() { sp().edit().clear().commit() }

    private fun rawCapture(): String? = sp().getString(Prefs.KEY_CAPTURE_OVERLAY_MODE, null)

    @Test fun `the capture inherits auto-translate's mode until set, then pins`() {
        val prefs = Prefs(ctx)
        assertEquals(OverlayMode.DEFINITIONS, prefs.captureOverlayMode)
        prefs.overlayMode = OverlayMode.FURIGANA
        assertEquals("unset: follows live", OverlayMode.FURIGANA, prefs.captureOverlayMode)
        assertNull(rawCapture())

        prefs.captureOverlayMode = OverlayMode.TRANSLATION
        prefs.overlayMode = OverlayMode.FURIGANA
        assertEquals("pinned: live moves alone", OverlayMode.TRANSLATION, prefs.captureOverlayMode)
        assertEquals(OverlayMode.FURIGANA, prefs.overlayMode)
    }

    @Test fun `a legacy boxes switch left off migrates to None and the key goes`() {
        sp().edit().putBoolean("capture_boxes_enabled", false).commit()

        val prefs = Prefs(ctx)

        assertEquals(OverlayMode.NONE, prefs.captureOverlayMode)
        assertFalse(sp().contains("capture_boxes_enabled"))
    }

    @Test fun `a legacy boxes switch left on migrates to inherit and the key goes`() {
        sp().edit().putBoolean("capture_boxes_enabled", true).commit()

        val prefs = Prefs(ctx)

        assertNull("nothing pinned", rawCapture())
        assertEquals(prefs.overlayMode, prefs.captureOverlayMode)
        assertFalse(sp().contains("capture_boxes_enabled"))
    }

    @Test fun `the migration runs once, so a later pick survives the next construction`() {
        sp().edit().putBoolean("capture_boxes_enabled", false).commit()
        Prefs(ctx).captureOverlayMode = OverlayMode.DEFINITIONS

        assertEquals(OverlayMode.DEFINITIONS, Prefs(ctx).captureOverlayMode)
    }

    @Test fun `auto-translate defaults to definitions before one is stored`() {
        assertEquals(OverlayMode.DEFINITIONS, Prefs(ctx).overlayMode)
        assertNull("nothing written by a read", sp().getString(Prefs.KEY_OVERLAY_MODE, null))
    }

    @Test fun `auto-translate reads only the modes it paints`() {
        val prefs = Prefs(ctx)
        for ((stored, read) in mapOf(
            "TRANSLATION" to OverlayMode.TRANSLATION,
            "FURIGANA" to OverlayMode.FURIGANA,
            "DEFINITIONS" to OverlayMode.DEFINITIONS,
            "NONE" to OverlayMode.DEFINITIONS,
        )) {
            sp().edit().putString(Prefs.KEY_OVERLAY_MODE, stored).commit()
            assertEquals(stored, read, prefs.overlayMode)
        }
    }

    @Test fun `a capture read coerces the hint mode to definitions on a language without a hint, without rewriting`() {
        val prefs = Prefs(ctx)
        prefs.sourceLang = "en"
        prefs.captureOverlayMode = OverlayMode.FURIGANA

        assertEquals(OverlayMode.DEFINITIONS, prefs.overlayModeFor(OverlaySurface.CAPTURE))
        assertEquals("raw value kept", "FURIGANA", rawCapture())

        prefs.sourceLang = "ja"
        assertEquals(OverlayMode.FURIGANA, prefs.overlayModeFor(OverlaySurface.CAPTURE))
    }

    @Test fun `live, camera and import read a stored None as definitions and leave it raw`() {
        val prefs = Prefs(ctx)
        sp().edit().putString(Prefs.KEY_OVERLAY_MODE, "NONE").commit()
        assertEquals("auto-translate defaults None to Definitions", OverlayMode.DEFINITIONS, prefs.overlayMode)
        assertEquals("raw value kept", "NONE", sp().getString(Prefs.KEY_OVERLAY_MODE, null))
        for (surface in listOf(OverlaySurface.LIVE, OverlaySurface.CAMERA, OverlaySurface.IMPORT)) {
            for (lang in listOf("en", "ja", "zh")) {
                prefs.sourceLang = lang
                assertEquals("$surface $lang", OverlayMode.DEFINITIONS, prefs.overlayModeFor(surface))
            }
        }
        prefs.cameraOverlayMode = OverlayMode.NONE
        prefs.importOverlayMode = OverlayMode.NONE
        assertEquals("NONE", sp().getString("camera_overlay_mode", null))
        assertEquals("NONE", sp().getString("import_overlay_mode", null))
        for (lang in listOf("en", "ja", "zh")) {
            prefs.sourceLang = lang
            assertEquals(lang, OverlayMode.DEFINITIONS, prefs.cameraOverlayMode)
            assertEquals(lang, OverlayMode.DEFINITIONS, prefs.importOverlayMode)
        }
    }

    @Test fun `a capture read returns definitions and none as stored on every language`() {
        val prefs = Prefs(ctx)
        for (lang in listOf("en", "ja", "zh")) {
            prefs.sourceLang = lang
            prefs.captureOverlayMode = OverlayMode.DEFINITIONS
            assertEquals(lang, OverlayMode.DEFINITIONS, prefs.overlayModeFor(OverlaySurface.CAPTURE))
            prefs.captureOverlayMode = OverlayMode.NONE
            assertEquals(lang, OverlayMode.NONE, prefs.overlayModeFor(OverlaySurface.CAPTURE))
        }
    }

    @Test fun `the camera and import reads inherit live and coerce the same way`() {
        val prefs = Prefs(ctx)
        prefs.sourceLang = "ja"
        prefs.overlayMode = OverlayMode.FURIGANA
        assertEquals(OverlayMode.FURIGANA, prefs.overlayModeFor(OverlaySurface.CAMERA))
        assertEquals(OverlayMode.FURIGANA, prefs.overlayModeFor(OverlaySurface.IMPORT))
        prefs.sourceLang = "en"
        assertEquals(OverlayMode.DEFINITIONS, prefs.overlayModeFor(OverlaySurface.CAMERA))
        assertEquals(OverlayMode.DEFINITIONS, prefs.overlayModeFor(OverlaySurface.IMPORT))
    }

    @Test fun `the tools' own properties read a pick the language does not offer as definitions, and keep it`() {
        // The camera's preview and review, the import review and both gear
        // menus read these properties, the reviews' mode control reads
        // overlayModeFor: they must give one answer.
        val prefs = Prefs(ctx)
        prefs.sourceLang = "ja"
        prefs.cameraOverlayMode = OverlayMode.FURIGANA
        prefs.importOverlayMode = OverlayMode.FURIGANA
        prefs.captureOverlayMode = OverlayMode.FURIGANA

        prefs.sourceLang = "en"

        assertEquals(OverlayMode.DEFINITIONS, prefs.cameraOverlayMode)
        assertEquals(OverlayMode.DEFINITIONS, prefs.importOverlayMode)
        assertEquals(OverlayMode.DEFINITIONS, prefs.captureOverlayMode)
        assertEquals("kept", "FURIGANA", sp().getString("camera_overlay_mode", null))
        assertEquals("kept", "FURIGANA", sp().getString("import_overlay_mode", null))
        assertEquals("kept", "FURIGANA", rawCapture())

        prefs.sourceLang = "ja"
        assertEquals(OverlayMode.FURIGANA, prefs.cameraOverlayMode)
        assertEquals(OverlayMode.FURIGANA, prefs.importOverlayMode)
        assertEquals(OverlayMode.FURIGANA, prefs.captureOverlayMode)
    }

    @Test fun `the mode pill opens expanded until the user collapses it`() {
        val prefs = Prefs(ctx)
        assertFalse(prefs.captureOverlayPillCollapsed)
        prefs.captureOverlayPillCollapsed = true
        assertTrue(Prefs(ctx).captureOverlayPillCollapsed)
    }
}
