package com.huabi.lens.ui

import android.app.Activity
import android.app.Application
import android.content.Context
import android.content.Intent
import android.content.pm.ActivityInfo
import android.content.pm.ResolveInfo
import android.net.Uri
import android.os.Looper
import android.os.PowerManager
import android.provider.Settings
import androidx.core.content.FileProvider
import androidx.core.content.IntentCompat
import androidx.test.core.app.ApplicationProvider
import com.huabi.lens.HuabiAccessibilityService
import com.huabi.lens.Prefs
import com.huabi.lens.R
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Before
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.android.controller.ActivityController
import org.robolectric.shadows.ShadowToast

/**
 * The Fix disappearing icon page around its rows: the list of recommended
 * settings (now rendered by Compose from [KeepRunningActivity.renderedCards]),
 * its empty state once every setting is made, and the Report a bug row
 * beneath, which always shows and keeps the Settings row's two gestures
 * (tap emails the logs, hold shares them).
 */
@RunWith(RobolectricTestRunner::class)
class KeepRunningPageTest {

    private val ctx = ApplicationProvider.getApplicationContext<Context>()

    /** FileProvider keeps its path strategy in a static map keyed by
     *  authority, built from the first context that asks; Robolectric
     *  gives every test a fresh data directory, so a strategy left by an
     *  earlier test (this class's or another's in the same sandbox) makes
     *  the attachment URI throw "Failed to find configured root", and in
     *  the coroutine that only surfaces as nothing being sent. Cleared so
     *  each test builds its own. */
    @Before
    fun resetFileProviderCache() {
        val cache = FileProvider::class.java.getDeclaredField("sCache").apply { isAccessible = true }
        (cache.get(null) as MutableMap<*, *>).clear()
    }

    @After
    fun tearDown() {
        HuabiAccessibilityService.instance = null
        ctx.getSharedPreferences("huabi_prefs", Context.MODE_PRIVATE)
            .edit().clear().commit()
    }

    /** Every card's condition met: battery unrestricted, the accessibility
     *  service enabled and bound, the tile added. Robolectric's build is
     *  ROM OTHER, so these three are the whole list. */
    private fun settleEverySetting() {
        shadowOf(ctx.getSystemService(PowerManager::class.java))
            .setIgnoringBatteryOptimizations(ctx.packageName, true)
        HuabiAccessibilityService.instance = HuabiAccessibilityService()
        Prefs(ctx).quickTileAdded = true
    }

    private fun launch(): ActivityController<KeepRunningActivity> =
        Robolectric.buildActivity(KeepRunningActivity::class.java).setup()

    private fun KeepRunningActivity.cards() = renderedCards

    @Test
    fun `with settings left the cards show`() {
        val activity = launch().get()
        val cards = activity.cards()
        assertEquals(
            listOf(
                KeepRunningItems.Id.BATTERY,
                KeepRunningItems.Id.ACCESSIBILITY,
                KeepRunningItems.Id.QUICK_TILE,
            ),
            cards.map { it.id },
        )
        assertTrue(cards.all { it.title.isNotBlank() && it.line.isNotBlank() })
        assertTrue(cards.all { it.hasAction && it.onAction != null })
    }

    @Test
    fun `once every setting is made the list is empty and the bug report stays`() {
        val controller = launch()
        settleEverySetting()
        // The page rebuilds on every return, the same way a card drops
        // after the user changes its setting.
        controller.pause().resume()
        val activity = controller.get()
        assertEquals(0, activity.cards().size)
        // The Report a bug action is independent of the card list and stays callable.
        activity.startBugReportEmail()
        val chooser = awaitStartedActivity(activity)
        assertEquals(Intent.ACTION_CHOOSER, chooser.action)
    }

    @Test
    fun `tapping Report a bug sends the logs`() {
        val activity = launch().get()
        activity.startBugReportEmail()
        val chooser = awaitStartedActivity(activity)
        assertEquals(Intent.ACTION_CHOOSER, chooser.action)
        val send = IntentCompat.getParcelableExtra(chooser, Intent.EXTRA_INTENT, Intent::class.java)!!
        // The test package manager has no email app, so the email falls
        // back to the plain share sheet with the one logcat file.
        assertEquals(Intent.ACTION_SEND, send.action)
        assertTrue(send.hasExtra(Intent.EXTRA_STREAM))
    }

    @Test
    fun `holding Report a bug shares the logs`() {
        val activity = launch().get()
        activity.startBugReportShare()
        val chooser = awaitStartedActivity(activity)
        assertEquals(Intent.ACTION_CHOOSER, chooser.action)
        val send = IntentCompat.getParcelableExtra(chooser, Intent.EXTRA_INTENT, Intent::class.java)!!
        assertEquals(Intent.ACTION_SEND, send.action)
        assertEquals(ctx.getString(R.string.settings_debug_export_logs_subject), send.getStringExtra(Intent.EXTRA_SUBJECT))
    }

    /** robolectric.properties pins SDK 34, so the Android 13+ step applies. */
    @Test
    fun `the accessibility card carries the restricted-settings step on Android 13 and later`() {
        val activity = launch().get()
        // ROM OTHER: battery, accessibility, tile.
        val line = activity.cards().first { it.id == KeepRunningItems.Id.ACCESSIBILITY }.line
        assertTrue(line.startsWith(ctx.getString(R.string.keep_running_accessibility_line)))
        assertTrue(line.endsWith(ctx.getString(R.string.a11y_restricted_settings_addendum)))
    }

    /** With activity resolution enforced, the battery card's system dialog
     *  has no handler here, so the row falls back to App info and says so. */
    @Test
    fun `a card whose screen cannot open says so and opens App info`() {
        val activity = launch().get()
        shadowOf(ctx as Application).checkActivities(true)
        shadowOf(ctx.packageManager).addResolveInfoForIntent(
            Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.parse("package:${ctx.packageName}")),
            ResolveInfo().apply {
                activityInfo = ActivityInfo().apply {
                    packageName = "com.android.settings"
                    name = "AppInfo"
                }
            },
        )
        activity.cards().first { it.id == KeepRunningItems.Id.BATTERY }.onAction!!.invoke()
        assertEquals(ctx.getString(R.string.keep_running_screen_unavailable), ShadowToast.getTextOfLatestToast())
        assertEquals(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, shadowOf(activity).nextStartedActivity.action)
    }

    /** The logs are gathered on the IO dispatcher and the chooser launched
     *  back on main, so the main looper is idled until it arrives. */
    private fun awaitStartedActivity(activity: Activity): Intent {
        val deadline = System.currentTimeMillis() + 10_000
        while (System.currentTimeMillis() < deadline) {
            shadowOf(Looper.getMainLooper()).idle()
            shadowOf(activity).nextStartedActivity?.let { return it }
            Thread.sleep(20)
        }
        throw AssertionError("no activity started within 10 s")
    }
}
