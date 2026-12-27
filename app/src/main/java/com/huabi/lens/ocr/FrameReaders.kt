package com.huabi.lens.ocr

import android.content.Context
import androidx.annotation.VisibleForTesting
import com.huabi.lens.OcrManager
import com.huabi.lens.language.SourceLangId
import kotlinx.coroutines.CoroutineScope

/**
 * The process's frame reader: the on-device [DeviceFrameReader] over the
 * process-wide [OcrManager]. Every consumer of the [FrameReader] seam (the
 * capture service's cycles, hold and live tiers, drag lookup, camera tool and
 * import tool) asks [readerFor], so frame reads always stay on the device.
 */
object FrameReaders {

    private lateinit var appContext: Context
    private lateinit var scope: CoroutineScope

    /** The on-device reader: the process-wide [OcrManager] and app context. */
    val device: DeviceFrameReader by lazy { DeviceFrameReader(OcrManager.instance, appContext) }

    /** Test seam: a reader every [readerFor] returns in place of the device
     *  reader, so a JVM test can drive a consumer's frame handling with
     *  scripted readings. Production never sets it; a test that sets it
     *  resets it. */
    @VisibleForTesting
    @Volatile
    var overrideForTest: FrameReader? = null

    /** Called once from the Application. A repeat call keeps the first. */
    @Synchronized
    fun init(context: Context, scope: CoroutineScope) {
        if (this::appContext.isInitialized) return
        appContext = context.applicationContext
        this.scope = scope
    }

    /** The reader a read of [srcId] goes through: always the device reader. */
    fun readerFor(srcId: SourceLangId, deviceOnly: Boolean): FrameReader {
        overrideForTest?.let { return it }
        return device
    }

    /** Kept for callers that signal an upcoming read; on-device needs no
     *  remote warm-up. */
    fun warm(srcId: SourceLangId, deviceOnly: Boolean) = Unit

    /** A frame id for a reader's own logs and requests ([ReadRequest.frameId]):
     *  [tag] names the consumer and the time makes it unique. */
    fun frameId(tag: String): String = "$tag-${android.os.SystemClock.elapsedRealtime()}"
}
