package com.huabi.lens.capture

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import com.huabi.lens.Prefs
import org.junit.After
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/** The Translation Log's collapsed state is a persisted pref so the overlay
 *  reopens as the compact header strip the user left it in. */
@RunWith(RobolectricTestRunner::class)
class TranslationLogPrefsTest {

    private val ctx: Context = ApplicationProvider.getApplicationContext()

    private fun clearPrefs() {
        ctx.getSharedPreferences("huabi_prefs", Context.MODE_PRIVATE).edit().clear().commit()
    }

    @Before fun setUp() = clearPrefs()
    @After fun tearDown() = clearPrefs()

    @Test fun `collapsed pref defaults off and round-trips through prefs`() {
        val prefs = Prefs(ctx)
        assertFalse("expanded on a fresh install", prefs.translationLogCollapsed)
        prefs.translationLogCollapsed = true
        assertTrue("saved collapsed state is read by a fresh Prefs", Prefs(ctx).translationLogCollapsed)
        prefs.translationLogCollapsed = false
        assertFalse(Prefs(ctx).translationLogCollapsed)
    }
}
