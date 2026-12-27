package com.huabi.lens.ui.reading

import android.app.Activity
import android.content.Context
import android.content.Intent
import android.os.Bundle
import androidx.activity.compose.setContent
import androidx.appcompat.app.AppCompatActivity
import com.huabi.lens.OneShotOverlayData
import com.huabi.lens.applyEdgeToEdge
import com.huabi.lens.applyTheme
import com.huabi.lens.language.SourceLangId
import com.huabi.lens.ui.DictionaryLookupActivity
import com.huabi.lens.ui.HuabiHomeTheme

/**
 * Minimal full-screen host for [OcrLineReadingRoute]. The overlay/capture
 * surfaces call [open] with the capture they already hold; the payload rides
 * in a process-local handoff because [OneShotOverlayData] is not Parcelable.
 *
 * A tapped word opens the app's Dictionary screen seeded with the word's
 * dictionary form. A host that wants its own word card can replace the
 * [onWordTap] body with its existing lookup path (or host
 * [OcrLineReadingRoute] directly inside its own Activity).
 *
 * Requires one manifest entry:
 * `<activity android:name=".ui.reading.OcrLineReadingActivity"
 *           android:exported="false" android:theme="@style/Theme.Huabi" />`
 */
class OcrLineReadingActivity : AppCompatActivity() {

    private data class Payload(
        val data: OneShotOverlayData,
        val sourceLangId: SourceLangId,
    )

    override fun onCreate(savedInstanceState: Bundle?) {
        applyTheme(this)
        applyEdgeToEdge(this)
        super.onCreate(savedInstanceState)
        val payload = pending
        if (payload == null) {
            finish()
            return
        }
        setContent {
            HuabiHomeTheme {
                OcrLineReadingRoute(
                    data = payload.data,
                    sourceLangId = payload.sourceLangId,
                    onWordTap = { tap -> openWord(tap) },
                    onBack = { finish() },
                    onClose = { finish() },
                )
            }
        }
    }

    override fun onDestroy() {
        if (isFinishing) pending = null
        super.onDestroy()
    }

    private fun openWord(tap: OcrReadingWordTap) {
        val query = tap.lookupForm.ifBlank { tap.surface }
        startActivity(
            Intent(this, DictionaryLookupActivity::class.java)
                .putExtra(DictionaryLookupActivity.EXTRA_QUERY, query),
        )
    }

    companion object {
        private var pending: Payload? = null

        /** Opens the line reading mode over [data] read in [sourceLangId]. */
        fun open(context: Context, data: OneShotOverlayData, sourceLangId: SourceLangId) {
            pending = Payload(data, sourceLangId)
            val intent = Intent(context, OcrLineReadingActivity::class.java)
            if (context !is Activity) intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            context.startActivity(intent)
        }
    }
}
