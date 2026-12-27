package com.huabi.lens.ui.reader

import android.content.Context
import android.os.SystemClock
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.huabi.lens.R
import com.huabi.lens.reader.BookDocument
import com.huabi.lens.reader.BookPage
import com.huabi.lens.ui.retro.LocalRetroStyle
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlin.math.abs
import kotlin.math.roundToInt

/** One laid-out PDF page inside the scroll viewport (pixels). */
internal data class PdfScrollItem(
    val index: Int,
    val offset: Int,
    val size: Int,
)

/**
 * Pure anchor math for PDF long-scroll. Picks the page with the largest
 * visible slice in the viewport (so the page counter and saved page match
 * what the learner is actually reading, instead of flipping on the first
 * pixel of the next page) and reports how far that page is scrolled past the
 * viewport top as a 0..1 fraction. Restoring with scrollToItem(index,
 * fraction*size) lands at the same pixel scroll offset.
 */
internal object ReaderPdfScrollMath {
    /**
     * Top visible page plus how much of it has scrolled past the viewport top
     * (0..1). scrollToItem(index, fraction * size) reproduces the exact pixel
     * scroll position on reopen or when switching from paged mode back to
     * long scroll.
     */
    fun anchor(items: List<PdfScrollItem>, viewportHeight: Int): Pair<Int, Float>? {
        if (items.isEmpty()) return null
        val viewport = viewportHeight.coerceAtLeast(1)
        val top = items.filter { item ->
            item.index >= 0 && item.size > 0 &&
                item.offset + item.size > 0 && item.offset < viewport
        }.minByOrNull { it.index } ?: return null
        val fraction = (-top.offset.toFloat() / top.size.toFloat()).coerceIn(0f, 1f)
        return top.index to fraction
    }
}

/**
 * Live exact reading position updated from the scroll gesture loop without
 * triggering recomposition. The reader keeps one instance per open book so
 * the debounced save, the on-stop flush and the dispose fallback all persist
 * the newest page + in-page fraction even if the learner closes the book
 * immediately after scrolling or jumping.
 */
class ReaderLivePosition(
    var page: Int = 0,
    var fraction: Float = 0f,
)

/**
 * Continuous vertical (long-scroll) PDF reader. Every PDF page is loaded
 * lazily on the IO dispatcher at screen resolution, rendered width-fit in a
 * LazyColumn, and released when it scrolls out of composition, so a 280-page
 * PDF streams without holding the whole document in memory.
 *
 * Position is tracked as (top visible page, fraction of that page scrolled
 * past) and shared with the page-mode reader, so switching between Page and
 * Long scroll or reopening the book resumes at the same spot.
 */
@Composable
internal fun ReaderPdfScrollBody(
    appCtx: Context,
    document: BookDocument,
    total: Int,
    initialPage: Int,
    initialFraction: Float,
    settings: ReaderSettings,
    chromeVisible: Boolean,
    requestPage: Int,
    requestId: Int,
    livePosition: ReaderLivePosition,
    onVisiblePage: (Int) -> Unit,
    onPosition: (page: Int, fraction: Float) -> Unit,
    onToggleChrome: () -> Unit,
    modifier: Modifier = Modifier,
) {
    if (total <= 0) return
    val config = LocalConfiguration.current
    val density = LocalDensity.current
    val screenWidthPx = remember(config.screenWidthDp, density.density) {
        (config.screenWidthDp * density.density).toInt()
    }
    val decodeMaxDim = remember(screenWidthPx) { (screenWidthPx * 2).coerceIn(1600, 3200) }
    // Freeze the entry anchor: while scrolling, the parent updates its page
    // state (and therefore recomposes with a new initialPage argument), but
    // this list must not jump back to that new value.
    val startPage = remember { initialPage.coerceIn(0, total - 1) }
    val startFraction = remember { initialFraction.coerceIn(0f, 1f) }
    val listState = rememberLazyListState(initialFirstVisibleItemIndex = startPage)
    val loadedHeights = remember { mutableStateMapOf<Int, Int>() }
    var anchorPending by remember { mutableStateOf(startFraction > 0.001f) }
    val currentRequestPage by rememberUpdatedState(requestPage)
    val currentRequestId by rememberUpdatedState(requestId)
    val currentOnVisiblePage by rememberUpdatedState(onVisiblePage)
    val currentOnPosition by rememberUpdatedState(onPosition)
    val currentOnToggleChrome by rememberUpdatedState(onToggleChrome)
    val retro = LocalRetroStyle.current
    val topPad by animateDpAsState(
        targetValue = if (chromeVisible) ReaderLayout.imageChromeInsetDp.dp else 10.dp,
        label = "pdfScrollTopPad",
    )
    val bottomPad by animateDpAsState(
        targetValue = if (chromeVisible) ReaderLayout.imageOverlayBottomClearanceDp.dp else 18.dp,
        label = "pdfScrollBottomPad",
    )

    // External navigation (Prev/Next/Jump/bookmarks) asks the list to land on
    // a page; its own scroll updates never re-trigger this because requestId
    // only changes for explicit navigation.
    LaunchedEffect(requestId) {
        if (requestId <= 0) return@LaunchedEffect
        anchorPending = false
        val target = currentRequestPage.coerceIn(0, total - 1)
        listState.scrollToItem(target, 0)
    }

    // Restore the saved in-page fraction once the target page has its real
    // width-fit height (after the bitmap's aspect ratio is known).
    val targetHeight = loadedHeights[startPage]
    LaunchedEffect(startPage, startFraction, targetHeight, anchorPending) {
        if (!anchorPending) return@LaunchedEffect
        val height = targetHeight ?: return@LaunchedEffect
        if (height <= 0) return@LaunchedEffect
        // Only restore while the learner has not already scrolled elsewhere.
        val first = listState.firstVisibleItemIndex
        if (first == startPage || first == 0) {
            anchorPending = false
            listState.scrollToItem(startPage, (startFraction * height).roundToInt())
        }
    }

    // Track the top visible page and how far into it the viewport sits. The
    // live holder is updated every frame (no recomposition); UI page changes
    // and persistence callbacks are throttled.
    LaunchedEffect(listState, total) {
        var lastPage = -1
        var lastReportedFraction = -1f
        var lastEmitAt = 0L
        snapshotFlow {
            val layout = listState.layoutInfo
            val items = layout.visibleItemsInfo
                .filter { it.index in 0 until total }
                .map { PdfScrollItem(it.index, it.offset, it.size) }
            ReaderPdfScrollMath.anchor(items, layout.viewportSize.height)
        }.collect { pair ->
            if (pair == null) return@collect
            val (pageIndex, fraction) = pair
            livePosition.page = pageIndex
            livePosition.fraction = fraction
            if (pageIndex != lastPage) {
                lastPage = pageIndex
                lastReportedFraction = fraction
                lastEmitAt = SystemClock.uptimeMillis()
                currentOnVisiblePage(pageIndex)
                currentOnPosition(pageIndex, fraction)
            } else {
                val now = SystemClock.uptimeMillis()
                if (abs(fraction - lastReportedFraction) >= 0.004f && now - lastEmitAt >= 120L) {
                    lastReportedFraction = fraction
                    lastEmitAt = now
                    currentOnPosition(pageIndex, fraction)
                }
            }
        }
    }

    // Emit the final resting fraction when scrolling stops so a quick close
    // right after a flick never loses the last few percent.
    LaunchedEffect(listState, total) {
        snapshotFlow { listState.isScrollInProgress to listState.firstVisibleItemIndex }
            .collect { (scrolling, _) ->
                if (!scrolling) {
                    val layout = listState.layoutInfo
                    val items = layout.visibleItemsInfo
                        .filter { it.index in 0 until total }
                        .map { PdfScrollItem(it.index, it.offset, it.size) }
                    val anchor = ReaderPdfScrollMath.anchor(items, layout.viewportSize.height)
                    if (anchor != null) {
                        val (index, fraction) = anchor
                        livePosition.page = index
                        livePosition.fraction = fraction
                        currentOnPosition(index, fraction)
                    }
                }
            }
    }

    Box(modifier = modifier.fillMaxSize().background(Color(0xFF0B0A10))) {
        LazyColumn(
            state = listState,
            modifier = Modifier.fillMaxSize(),
            contentPadding = PaddingValues(top = topPad, bottom = bottomPad),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            items(count = total, key = { index -> index }) { index ->
                PdfScrollPage(
                    appCtx = appCtx,
                    document = document,
                    index = index,
                    total = total,
                    decodeMaxDim = decodeMaxDim,
                    onHeight = { height -> loadedHeights[index] = height },
                    onTap = { currentOnToggleChrome() },
                )
            }
        }
    }
}

@Composable
private fun PdfScrollPage(
    appCtx: Context,
    document: BookDocument,
    index: Int,
    total: Int,
    decodeMaxDim: Int,
    onHeight: (Int) -> Unit,
    onTap: () -> Unit,
) {
    val retro = LocalRetroStyle.current
    var bitmap by remember(document, index) { mutableStateOf<ImageBitmap?>(null) }
    var aspect by remember(document, index) { mutableStateOf(0f) }
    var failed by remember(document, index) { mutableStateOf(false) }
    var attempt by remember(document, index) { mutableIntStateOf(0) }

    LaunchedEffect(document, index, attempt, decodeMaxDim) {
        failed = false
        val loaded = withContext(Dispatchers.IO) {
            runCatching {
                val page = document.page(index) as? BookPage.Image ?: return@runCatching null
                val decoded = ReaderBitmaps.decodeBitmapFile(page.imagePath, decodeMaxDim)
                    ?: return@runCatching null
                val ratio = if (page.width > 0 && page.height > 0) {
                    page.width.toFloat() / page.height.toFloat()
                } else if (decoded.width > 0 && decoded.height > 0) {
                    decoded.width.toFloat() / decoded.height.toFloat()
                } else {
                    0.707f
                }
                decoded.asImageBitmap() to ratio.coerceIn(0.2f, 5f)
            }.getOrNull()
        }
        if (loaded != null) {
            bitmap = loaded.first
            aspect = loaded.second
        } else {
            failed = true
        }
    }

    val image = bitmap
    if (image != null && aspect > 0f) {
        Box(
            modifier = Modifier
                .widthIn(max = 1100.dp)
                .fillMaxWidth()
                .aspectRatio(aspect)
                .pointerInput(Unit) { detectTapGestures(onTap = { onTap() }) }
                .onGloballyPositioned { coords -> onHeight(coords.size.height) },
        ) {
            Image(
                bitmap = image,
                contentDescription = stringResource(R.string.reader_page_label, index + 1, total),
                modifier = Modifier.fillMaxSize().background(Color.White),
                contentScale = ContentScale.Fit,
            )
        }
    } else if (failed) {
        Box(
            modifier = Modifier
                .widthIn(max = 1100.dp)
                .fillMaxWidth()
                .height(360.dp)
                .padding(12.dp)
                .clip(RoundedCornerShape(10.dp))
                .background(retro.panel)
                .border(2.dp, retro.ink, RoundedCornerShape(10.dp))
                .pointerInput(Unit) { detectTapGestures(onTap = { onTap() }) },
            contentAlignment = Alignment.Center,
        ) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(
                    text = stringResource(R.string.reader_page_load_failed),
                    color = retro.text,
                    fontSize = 13.sp,
                    fontWeight = FontWeight.Medium,
                )
                Spacer(Modifier.width(10.dp))
                ReaderChipButton(
                    text = stringResource(R.string.reader_retry),
                    onClick = { attempt++ },
                )
            }
        }
    } else {
        Box(
            modifier = Modifier
                .widthIn(max = 1100.dp)
                .fillMaxWidth()
                .height(520.dp)
                .pointerInput(Unit) { detectTapGestures(onTap = { onTap() }) },
            contentAlignment = Alignment.Center,
        ) {
            Text(
                text = stringResource(R.string.reader_loading_page),
                color = Color.White.copy(alpha = 0.72f),
                fontSize = 13.sp,
            )
        }
    }
}
