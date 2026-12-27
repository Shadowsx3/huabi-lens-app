package com.huabi.lens.ui.recap

import android.app.Activity
import android.content.Context
import android.content.Intent
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import com.huabi.lens.applyEdgeToEdge
import com.huabi.lens.applyTheme
import com.huabi.lens.ui.HuabiHomeTheme

/**
 * Compose host for the session recap (roadmap F4): header stats for the
 * active or last game session, "Words to keep" with one-tap local grading,
 * and Done which marks the recap seen.
 *
 * Launched from the word log's "Last session" card, the quick menu (later
 * slice) or directly with [intent]; an optional [EXTRA_SESSION_ID] selects a
 * specific stored session, otherwise the active or most recent one is shown.
 * With no session at all the screen shows an honest empty state.
 */
class SessionRecapActivity : ComponentActivity() {

    override fun onCreate(savedInstanceState: Bundle?) {
        applyTheme(this)
        applyEdgeToEdge(this)
        super.onCreate(savedInstanceState)
        val sessionId = intent?.getStringExtra(EXTRA_SESSION_ID)?.takeIf { it.isNotBlank() }
        setContent {
            HuabiHomeTheme {
                SessionRecapRoute(
                    sessionId = sessionId,
                    onDone = { finish() },
                    onBack = { finish() },
                )
            }
        }
    }

    companion object {
        const val EXTRA_SESSION_ID = "recap_session_id"

        /** Intent for the recap of [sessionId], or the active/last session when null. */
        fun intent(context: Context, sessionId: String? = null): Intent =
            Intent(context, SessionRecapActivity::class.java).apply {
                if (!sessionId.isNullOrBlank()) putExtra(EXTRA_SESSION_ID, sessionId)
                if (context !is Activity) addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            }
    }
}
