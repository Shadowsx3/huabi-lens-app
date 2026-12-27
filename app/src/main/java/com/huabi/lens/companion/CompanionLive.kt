package com.huabi.lens.companion

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.os.Build
import android.view.Display
import com.huabi.lens.CaptureService
import com.huabi.lens.capture.CaptureBackendResolver
import com.huabi.lens.ocr.FrameReaders
import com.huabi.lens.language.SourceLangId
import com.huabi.lens.Prefs
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeoutOrNull
import java.io.ByteArrayOutputStream
import java.util.concurrent.locks.ReentrantLock
import kotlin.concurrent.withLock

/**
 * Real-time frames for the companion page, taken through Huabi Lens's own
 * screen-capture backend (MediaProjection or the accessibility screenshot
 * API). This asks Android for the same screenshot permission the app already
 * uses for tap-to-lookup, so it works on any phone with capture permission
 * granted and needs no extra tools.
 *
 * Frames are downscaled to 1280px wide JPEG (quality 70) so a second phone
 * on Wi-Fi can poll several frames a second. [lastJpeg] is also what a tap
 * on the companion screen is resolved against, keeping the picture and the
 * OCR frame identical.
 */
object CompanionLive {
    private const val MAX_WIDTH = 1280
    private const val JPEG_QUALITY = 70
    private const val FRESH_MS = 450L

    private const val REMOTE_FRESH_MS = 5_000L

    private val lock = ReentrantLock()
    private var lastJpeg: ByteArray? = null
    private var lastAt: Long = 0L

    /** Local frame source override: when the GBA emulator is on screen the
     *  companion streams the raw game LCD frame instead of a phone screenshot.
     *  Guarded by a token so an old emulator activity cannot clear a newer
     *  one's registration. */
    private val overrideLock = Any()
    private var overrideToken: Any? = null
    private var overrideProvider: (() -> ByteArray?)? = null

    fun setLocalJpegOverride(token: Any, provider: (() -> ByteArray?)?) {
        synchronized(overrideLock) {
            if (provider == null) {
                if (overrideToken === token) {
                    overrideToken = null
                    overrideProvider = null
                }
            } else {
                overrideToken = token
                overrideProvider = provider
            }
        }
    }

    private fun currentOverride(): (() -> ByteArray?)? =
        synchronized(overrideLock) { overrideProvider }

    /** A frame sent by another device running the remote sender. While it is
     *  arriving, the companion page shows that device's gameplay and taps are
     *  resolved by this device's OCR and dictionaries. */
    private data class RemoteFrame(val bytes: ByteArray, val at: Long)
    @Volatile private var remote: RemoteFrame? = null

    fun isJpeg(bytes: ByteArray): Boolean =
        bytes.size > 3 && bytes[0] == 0xFF.toByte() && bytes[1] == 0xD8.toByte()

    /** SOI check plus decode-bounds sanity: a tiny decompression-bomb JPEG
     *  must not be accepted and later decoded full-size on tap. */
    fun isAcceptableJpeg(bytes: ByteArray): Boolean {
        if (!isJpeg(bytes)) return false
        val opts = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        runCatching { BitmapFactory.decodeByteArray(bytes, 0, bytes.size, opts) }
        val w = opts.outWidth
        val h = opts.outHeight
        return w in 1..4096 && h in 1..4096 && w.toLong() * h.toLong() <= 16_000_000L
    }

    fun setRemoteFrame(bytes: ByteArray) {
        if (bytes.isEmpty()) return
        remote = RemoteFrame(bytes, System.currentTimeMillis())
    }

    private fun freshRemote(now: Long): ByteArray? {
        // One immutable holder read: frame and timestamp can never be torn
        // across a concurrent sender update.
        val r = remote ?: return null
        return if (now - r.at <= REMOTE_FRESH_MS) r.bytes else null
    }

    /** Latest live JPEG: a recent remote frame wins (remote gameplay), else a
     *  local capture cached for [FRESH_MS]. Null when no capture backend can
     *  take a shot right now. */
    fun liveJpeg(context: Context): ByteArray? {
        freshRemote(System.currentTimeMillis())?.let { return it }
        return localJpeg(context)
    }

    /** A JPEG of this device's own screen, for the remote sender. While the
     *  GBA emulator registers an override, the source is the game LCD frame
     *  (no phone chrome, controls or notifications in the stream). */
    fun localJpeg(context: Context): ByteArray? {
        currentOverride()?.let { provider ->
            val fresh = try {
                provider()
            } catch (e: Exception) {
                android.util.Log.w("CompanionLive", "game frame override failed: ${e.message}")
                null
            } ?: return null
            lock.withLock {
                lastJpeg = fresh
                lastAt = System.currentTimeMillis()
            }
            return fresh
        }
        lock.withLock {
            val now = System.currentTimeMillis()
            val cached = lastJpeg
            if (cached != null && now - lastAt < FRESH_MS) return cached
            val fresh = captureJpeg(context.applicationContext) ?: return null
            lastJpeg = fresh
            lastAt = now
            return fresh
        }
    }

    /** The frame a live-screen tap is resolved against: a recent remote frame
     *  first, else the last local live frame. */
    fun lastJpeg(): ByteArray? {
        freshRemote(System.currentTimeMillis())?.let { return it }
        return lock.withLock { lastJpeg }
    }

    private fun captureJpeg(app: Context): ByteArray? {
        val svc = CaptureService.instance
        val displayId = svc?.primaryGameDisplayId() ?: Display.DEFAULT_DISPLAY
        val frame = try {
            // The screenshot backend touches main-thread handlers while it
            // hides and restores the app's own overlays; hop to Main and
            // block this HTTP worker until the frame is back.
            runBlocking(Dispatchers.Main) {
                withTimeoutOrNull(4000) {
                    val source = CaptureBackendResolver.active().captureSource
                    if (source == null) {
                        android.util.Log.w("CompanionLive", "no capture source available")
                        null
                    } else {
                        source.requestClean(displayId, maskOwnWindows = true)
                    }
                }
            }
        } catch (e: Exception) {
            android.util.Log.w("CompanionLive", "capture failed: ${e.message}")
            null
        } ?: run {
            android.util.Log.w("CompanionLive", "live capture returned no frame")
            return null
        }
        val bmp = frame.bitmap
        val scaled = if (bmp.width > MAX_WIDTH) {
            val h = (bmp.height.toLong() * MAX_WIDTH / bmp.width).toInt().coerceAtLeast(1)
            Bitmap.createScaledBitmap(bmp, MAX_WIDTH, h, true)
        } else {
            bmp
        }
        val out = ByteArrayOutputStream()
        val ok = scaled.compress(Bitmap.CompressFormat.JPEG, JPEG_QUALITY, out)
        if (scaled !== bmp) scaled.recycle()
        bmp.recycle()
        return if (ok) out.toByteArray() else null
    }
}
