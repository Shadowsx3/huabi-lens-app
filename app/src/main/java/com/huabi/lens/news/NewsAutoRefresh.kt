package com.huabi.lens.news

import android.content.Context
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch

/**
 * Optional app-start auto-refresh for the daily news section.
 *
 * Wiring: the main agent calls `NewsAutoRefresh.onAppStart(applicationContext)`
 * from `HuabiApplication.onCreate()` (or `MainActivity.onCreate`). It never
 * runs a periodic job, never starts a foreground service and never shows a
 * notification: at most once per [DEFAULT_MIN_INTERVAL_MS] per app start it
 * refreshes feeds whose list cache is stale, but only after the learner has
 * opened News and accepted the first-use network notice in
 * [NewsRepository.setNoticeAcknowledged]. Opening the News screen itself
 * always refreshes immediately (stale-while-revalidate), so this hook only
 * makes the feed ready a little earlier.
 */
object NewsAutoRefresh {

    private const val PREFS_NAME = "news_auto_refresh"
    private const val KEY_LAST_ATTEMPT = "last_attempt_ms"
    const val DEFAULT_MIN_INTERVAL_MS: Long = 30L * 60L * 1000L

    @Volatile
    private var running = false

    fun onAppStart(context: Context, minIntervalMs: Long = DEFAULT_MIN_INTERVAL_MS) {
        val app = context.applicationContext
        val prefs = app.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        val now = System.currentTimeMillis()
        val last = prefs.getLong(KEY_LAST_ATTEMPT, 0L)
        if (now >= last && now - last < minIntervalMs) return
        if (running) return
        running = true
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
        scope.launch {
            try {
                val repo = NewsRepository.open(app)
                val snapshot = repo.snapshot()
                // Do not burn the 30-minute window before the learner has
                // accepted the first-use network notice: opening News right
                // after accepting should still get the app-start refresh.
                if (!snapshot.noticeAcknowledged) return@launch
                prefs.edit().putLong(KEY_LAST_ATTEMPT, now).apply()
                for (source in repo.sources()) {
                    val cached = repo.loadCachedFeed(source)
                    if (cached.fetchedAt == null || cached.stale) {
                        try {
                            repo.refreshFeed(source, force = false)
                        } catch (e: CancellationException) {
                            throw e
                        } catch (_: Exception) {
                            // Silent: the News screen shows its own error notice.
                        }
                    }
                }
            } catch (e: CancellationException) {
                // Scope cancelled by the process going away; nothing to clean up.
            } catch (_: Exception) {
                // Auto refresh is best-effort and must never affect app start.
            } finally {
                running = false
            }
        }
    }
}
