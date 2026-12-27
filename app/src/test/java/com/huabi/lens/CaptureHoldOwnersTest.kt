package com.huabi.lens

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import org.junit.After
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.android.controller.ServiceController

/**
 * Live capture's pause is held per surface ([CaptureService.HoldOwner]):
 * a menu closing, an editor finishing or a hold lifting only ends its own
 * pause, never another surface's.
 */
@RunWith(RobolectricTestRunner::class)
class CaptureHoldOwnersTest {

    private val ctx: Context = ApplicationProvider.getApplicationContext()
    private var service: ServiceController<CaptureService>? = null
    private fun svc(): CaptureService = service!!.get()

    @Before fun setUp() {
        ctx.getSharedPreferences("huabi_prefs", Context.MODE_PRIVATE).edit().clear().commit()
        service = Robolectric.buildService(CaptureService::class.java).create()
    }

    @After fun tearDown() {
        service?.destroy()
        service = null
        ctx.getSharedPreferences("huabi_prefs", Context.MODE_PRIVATE).edit().clear().commit()
    }

    @Test fun `a pause held by two surfaces outlives the first one ending`() {
        svc().acquireHold(CaptureService.HoldOwner.QUICK_MENU)
        svc().acquireHold(CaptureService.HoldOwner.REGION_EDITOR)
        assertTrue(svc().holdActive)

        svc().releaseHold(CaptureService.HoldOwner.REGION_EDITOR)
        assertTrue("the menu still holds it", svc().holdActive)

        svc().releaseHold(CaptureService.HoldOwner.QUICK_MENU)
        assertFalse("the last holder ended it", svc().holdActive)
    }

    @Test fun `releasing a surface that took no hold leaves the others alone`() {
        svc().acquireHold(CaptureService.HoldOwner.GESTURE_HOLD)
        svc().releaseHold(CaptureService.HoldOwner.HOTKEY_HOLD)
        svc().releaseHold(CaptureService.HoldOwner.REGION_EDITOR)
        assertTrue(svc().holdActive)
        svc().releaseHold(CaptureService.HoldOwner.GESTURE_HOLD)
        assertFalse(svc().holdActive)
    }
}
