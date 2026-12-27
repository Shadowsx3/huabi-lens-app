package com.huabi.lens.ui.reader

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.activity.compose.setContent
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import com.huabi.lens.applyEdgeToEdge
import com.huabi.lens.applyTheme
import com.huabi.lens.ui.HuabiHomeTheme

/**
 * Host activity for the offline reading library and reader.
 *
 * Launch without extras to show the library. Pass [EXTRA_BOOK_ID] to open a
 * book immediately (the library stays the back destination). Register in the
 * manifest with the app theme; [applyTheme] + [applyEdgeToEdge] are called
 * before super.onCreate like the other Compose/activity screens.
 */
class ReaderActivity : ComponentActivity() {

    companion object {
        const val EXTRA_BOOK_ID = "com.huabi.lens.reader.extra.BOOK_ID"
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        applyTheme(this)
        applyEdgeToEdge(this)
        super.onCreate(savedInstanceState)
        val initialBookId = intent?.getStringExtra(EXTRA_BOOK_ID)?.takeIf { it.isNotBlank() }
        setContent {
            HuabiHomeTheme {
                ReaderRootScreen(
                    initialBookId = initialBookId,
                    onExit = { finish() },
                )
            }
        }
    }

    override fun onStop() {
        super.onStop()
        ReaderStopSignal.trigger()
    }
}

/**
 * Internal navigation for the reader: Library <-> Reader. Back from the
 * reader returns to the library (refreshing progress); back from the library
 * calls [onExit]. [onOpenNews] is an optional host callback rendered as a
 * header chip when non-null.
 */
@Composable
fun ReaderRootScreen(
    initialBookId: String? = null,
    onOpenNews: (() -> Unit)? = null,
    onExit: () -> Unit = {},
    ocrHook: ReaderPageOcrHook = OcrManagerReaderOcrHook,
    sentenceHook: ReaderSentenceTranslationHook = OfflineReaderSentenceTranslationHook,
    ocrTextEngine: ReaderOcrTextEngine = OcrManagerTextEngine,
) {
    var openBookId by rememberSaveable { mutableStateOf(initialBookId.orEmpty()) }
    val currentBookId = openBookId.takeIf { it.isNotBlank() }
    if (currentBookId == null) {
        BackHandler(enabled = true) { onExit() }
        ReaderLibraryScreen(
            onOpenBook = { openBookId = it },
            onOpenNews = onOpenNews,
        )
    } else {
        BackHandler(enabled = true) { openBookId = "" }
        ReaderDocumentScreen(
            bookId = currentBookId,
            onBack = { openBookId = "" },
            ocrHook = ocrHook,
            sentenceHook = sentenceHook,
            ocrTextEngine = ocrTextEngine,
        )
    }
}
