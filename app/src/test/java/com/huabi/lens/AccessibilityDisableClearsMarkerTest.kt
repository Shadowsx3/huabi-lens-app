package com.huabi.lens

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import com.huabi.lens.capture.SessionMarker
import org.junit.Assert.assertEquals
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/** Every accessibility Turn Off path ends in [HuabiAccessibilityService.disable],
 *  which must clear the persisted session record (Codex finding 2026-10-06). */
@RunWith(RobolectricTestRunner::class)
class AccessibilityDisableClearsMarkerTest {

    private val ctx: Context = ApplicationProvider.getApplicationContext()

    @Test fun `disable clears the session record`() {
        val prefs = Prefs(ctx)
        prefs.sessionOnBoot = 57
        prefs.sessionOnProcessStart = 10L
        prefs.sessionOnPid = 4660

        HuabiAccessibilityService.disable(ctx, "test")

        assertEquals(-1, prefs.sessionOnBoot)
        assertEquals(0L, prefs.sessionOnProcessStart)
        assertEquals(0, prefs.sessionOnPid)
        SessionMarker.markOff(ctx)
    }
}
