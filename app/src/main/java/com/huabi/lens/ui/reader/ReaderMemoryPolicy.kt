package com.huabi.lens.ui.reader

/**
 * Device-aware decode and cache budget for the reader. Pure data so the policy
 * can be unit tested with simulated low-RAM phones and large heaps. Computed
 * once per reader session from screen size, ActivityManager low-RAM flag and
 * Runtime max heap.
 */
data class ReaderMemoryProfile(
    val lowRam: Boolean,
    val maxHeapMb: Int,
    /** Longest side (px) a page bitmap is decoded to. */
    val decodeTargetMaxDim: Int,
    /** Decoded page bitmaps kept in the LRU. */
    val pageCacheCapacity: Int,
    /** Adjacent pages prefetched ahead/behind; 0 disables prefetch. */
    val prefetchLimit: Int,
    /** OCR text pages kept in the LRU. */
    val ocrCacheCapacity: Int,
    /** Tokenized text pages kept in the LRU. */
    val tokenCachePages: Int,
    /** Whether two-page spreads are allowed on this device. */
    val spreadAllowed: Boolean,
)

/**
 * Conservative memory policy for very large books (400 MB+ archives/PDFs) on
 * low-RAM and old devices. Keeps at most a handful of downsampled page
 * bitmaps, skips prefetch when memory is tight, and never requests a decode
 * above 3200 px on the long side.
 */
object ReaderMemoryPolicy {
    private const val MB = 1024L * 1024L

    fun profile(
        screenWidthPx: Int,
        screenHeightPx: Int,
        isLowRam: Boolean,
        maxHeapBytes: Long,
    ): ReaderMemoryProfile {
        val heapMb = (maxHeapBytes.coerceAtLeast(0L) / MB).toInt().coerceAtLeast(16)
        val screenMax = maxOf(screenWidthPx, screenHeightPx).coerceAtLeast(1)

        val tight = isLowRam || heapMb < 160
        val constrained = !tight && heapMb < 256
        val medium = !tight && !constrained && heapMb < 384

        val decodeTarget = when {
            tight -> (screenMax * 1.25f).toInt().coerceIn(960, 1536)
            constrained -> (screenMax * 1.5f).toInt().coerceIn(1280, 2200)
            medium -> (screenMax * 1.75f).toInt().coerceIn(1280, 2600)
            else -> (screenMax * 2f).toInt().coerceIn(1280, 3200)
        }
        val pageCache = when {
            tight -> 2
            constrained -> 3
            medium -> 4
            else -> 6
        }
        val prefetch = when {
            tight -> 0
            constrained -> 1
            medium -> 2
            else -> 4
        }
        val ocrCache = when {
            tight -> 3
            constrained -> 4
            medium -> 6
            else -> 8
        }
        val tokenCache = when {
            tight -> 2
            constrained -> 3
            medium -> 6
            else -> 12
        }
        return ReaderMemoryProfile(
            lowRam = isLowRam,
            maxHeapMb = heapMb,
            decodeTargetMaxDim = decodeTarget,
            pageCacheCapacity = pageCache,
            prefetchLimit = prefetch,
            ocrCacheCapacity = ocrCache,
            tokenCachePages = tokenCache,
            spreadAllowed = !tight,
        )
    }

    /**
     * Power-of-two inSampleSize for BitmapFactory so `sourceMaxDim / factor`
     * does not exceed [targetMaxDim]. Never zero; always power of two because
     * BitmapFactory rounds non-powers-of-two down and would decode larger.
     */
    fun downsampleFactor(sourceMaxDim: Int, targetMaxDim: Int): Int {
        if (sourceMaxDim <= 0 || targetMaxDim <= 0) return 1
        var sample = 1
        while (sourceMaxDim / sample > targetMaxDim && sample < (1 shl 20)) {
            sample *= 2
        }
        return sample
    }

    fun downsampleFactorFor(width: Int, height: Int, targetMaxDim: Int): Int =
        downsampleFactor(maxOf(width, height), targetMaxDim)

    /** Estimated ARGB_8888 bytes for a decoded bitmap (test/diagnostics helper). */
    fun decodedBytesEstimate(width: Int, height: Int, bytesPerPixel: Int = 4): Long =
        width.coerceAtLeast(0).toLong() * height.coerceAtLeast(0).toLong() * bytesPerPixel.coerceAtLeast(0).toLong()

    /**
     * True when a single decoded bitmap of [width] x [height] would stay within
     * [maxFraction] of the heap. Used by tests and as a sanity guard.
     */
    fun fitsHeapBudget(
        width: Int,
        height: Int,
        maxHeapBytes: Long,
        maxFraction: Float = 0.22f,
    ): Boolean {
        if (width <= 0 || height <= 0 || maxHeapBytes <= 0L) return false
        val bytes = decodedBytesEstimate(width, height)
        val budget = (maxHeapBytes * maxFraction.coerceIn(0.05f, 0.5f)).toLong()
        return bytes <= budget
    }
}
