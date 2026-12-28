package com.huabi.lens.ui.news

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.util.LruCache
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.disabled
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.huabi.lens.R
import com.huabi.lens.news.HttpNewsFetcher
import com.huabi.lens.ui.retro.LocalRetroStyle
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale
import java.util.concurrent.TimeUnit

/** Article thumbnails loaded without an image library, bounded by an in-memory LRU. */
object NewsThumbnailLoader {
    private const val CACHE_KB = 16 * 1024
    private const val MAX_BYTES = 6_000_000

    private val cache = object : LruCache<String, Bitmap>(CACHE_KB) {
        override fun sizeOf(key: String, value: Bitmap): Int = (value.byteCount / 1024).coerceAtLeast(1)
    }

    /** Uses the same news fetcher as article pages so NHK-gated image hosts
     *  get the guest-session cookie instead of answering 401/consent HTML. */
    private val fetcher by lazy { HttpNewsFetcher() }

    suspend fun load(url: String): Bitmap? = withContext(Dispatchers.IO) {
        cache.get(url)?.let { return@withContext it }
        try {
            val bytes = fetcher.fetch(url).bytes
            if (bytes.isEmpty() || bytes.size > MAX_BYTES) return@withContext null
            val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
            BitmapFactory.decodeByteArray(bytes, 0, bytes.size, bounds)
            val maxDim = maxOf(bounds.outWidth, bounds.outHeight)
            var sample = 1
            while (maxDim > 0 && maxDim / (sample * 2) >= 480) sample *= 2
            val options = BitmapFactory.Options().apply { inSampleSize = sample }
            val bitmap = BitmapFactory.decodeByteArray(bytes, 0, bytes.size, options) ?: return@withContext null
            cache.put(url, bitmap)
            bitmap
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            null
        }
    }
}

@Composable
fun rememberArticleThumbnail(url: String?): Bitmap? {
    var bitmap by remember(url) { mutableStateOf<Bitmap?>(null) }
    LaunchedEffect(url) {
        bitmap = if (url.isNullOrBlank()) null else NewsThumbnailLoader.load(url)
    }
    return bitmap
}

/** Retro-framed thumbnail; shows a small placeholder while loading or when absent. */
@Composable
fun NewsThumbnail(
    url: String?,
    modifier: Modifier = Modifier,
    contentDescription: String? = null,
) {
    val retro = LocalRetroStyle.current
    val bitmap = rememberArticleThumbnail(url)
    val shape = RoundedCornerShape(10.dp)
    Box(
        modifier = modifier
            .clip(shape)
            .background(retro.panelInset)
            .border(2.dp, retro.ink, shape),
        contentAlignment = Alignment.Center,
    ) {
        if (bitmap != null) {
            Image(
                bitmap = bitmap.asImageBitmap(),
                contentDescription = contentDescription,
                contentScale = ContentScale.Crop,
                modifier = Modifier.matchParentSize(),
            )
        } else {
            Text(
                text = "NEWS",
                color = retro.textHint,
                fontSize = 9.sp,
                fontWeight = FontWeight.ExtraBold,
                letterSpacing = 1.sp,
                maxLines = 1,
            )
        }
    }
}

/** Small colour-filled label (levels, reading time, "Saved", "Offline ready"). */
@Composable
fun RetroPill(
    text: String,
    fill: Color,
    textColor: Color,
    modifier: Modifier = Modifier,
) {
    val retro = LocalRetroStyle.current
    val shape = RoundedCornerShape(7.dp)
    Box(
        modifier = modifier
            .clip(shape)
            .background(fill)
            .border(1.5.dp, retro.ink, shape)
            .padding(horizontal = 6.dp, vertical = 2.dp),
        contentAlignment = Alignment.Center,
    ) {
        Text(
            text = text,
            color = textColor,
            fontSize = 10.sp,
            fontWeight = FontWeight.ExtraBold,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
    }
}

/** Tactile selection chip used for sections, sources and filters. */
@Composable
fun RetroChip(
    label: String,
    selected: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    fill: Color? = null,
    textColor: Color? = null,
) {
    val retro = LocalRetroStyle.current
    val shape = RoundedCornerShape(10.dp)
    val background = fill ?: if (selected) retro.titleYellow else retro.panel
    val foreground = textColor ?: when {
        selected || fill != null -> if (background.luminance() > 0.52f) retro.text else retro.titleInk
        else -> retro.text
    }
    val isSelected = selected
    // The tap target is a 44dp-tall transparent box around the compact visual
    // chip, so fingers get a comfortable target without inflating the chrome.
    Box(
        modifier = modifier
            .heightIn(min = 44.dp)
            .semantics { this.selected = isSelected }
            .clickable(role = Role.Button, onClick = onClick),
        contentAlignment = Alignment.Center,
    ) {
        Box(
            modifier = Modifier
                .clip(shape)
                .background(background)
                .border(2.dp, retro.ink, shape)
                .padding(horizontal = 10.dp, vertical = 5.dp),
            contentAlignment = Alignment.Center,
        ) {
            Text(
                text = label,
                color = foreground,
                fontSize = 12.sp,
                fontWeight = FontWeight.ExtraBold,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
    }
}

/** Retro-styled single-line text input built on BasicTextField. */
@Composable
fun NewsTextField(
    value: String,
    onValueChange: (String) -> Unit,
    placeholder: String,
    modifier: Modifier = Modifier,
) {
    val retro = LocalRetroStyle.current
    val shape = RoundedCornerShape(10.dp)
    Box(
        modifier = modifier
            .heightIn(min = 44.dp)
            .clip(shape)
            .background(retro.panelInset)
            .border(2.dp, retro.ink, shape)
            .padding(horizontal = 10.dp, vertical = 8.dp),
        contentAlignment = Alignment.CenterStart,
    ) {
        if (value.isEmpty()) {
            Text(
                text = placeholder,
                color = retro.textHint,
                fontSize = 13.sp,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
        BasicTextField(
            value = value,
            onValueChange = onValueChange,
            singleLine = true,
            textStyle = TextStyle(color = retro.text, fontSize = 13.sp, fontWeight = FontWeight.SemiBold),
            cursorBrush = SolidColor(retro.accent),
            modifier = Modifier.fillMaxWidth(),
        )
    }
}

/** Standard retro button with centred label text. */
@Composable
fun NewsActionButton(
    label: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    fill: Color? = null,
    textColor: Color? = null,
    enabled: Boolean = true,
    fillWidth: Boolean = false,
) {
    val retro = LocalRetroStyle.current
    val bg = fill ?: retro.accent
    val fg = textColor ?: retro.accentInk
    Row(
        modifier = if (fillWidth) modifier.fillMaxWidth() else modifier,
        verticalAlignment = Alignment.CenterVertically,
    ) {
        com.huabi.lens.ui.retro.RetroButton(
            onClick = onClick,
            enabled = enabled,
            fill = if (enabled) bg else retro.panelSoft,
            modifier = Modifier
                .heightIn(min = 44.dp)
                .let { if (fillWidth) it.fillMaxWidth() else it },
        ) {
            Text(
                text = label,
                color = if (enabled) fg else retro.textHint,
                fontSize = 12.sp,
                fontWeight = FontWeight.ExtraBold,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
    }
}

/**
 * Retro toolbar button. 44dp tall with at least 44dp width (a larger, easier
 * target than the old 34dp glyph squares); an optional short [label] makes
 * the action readable instead of forcing learners to decode a lone kanji.
 */
@Composable
fun RetroIconTextButton(
    glyph: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    active: Boolean = false,
    enabled: Boolean = true,
    fill: Color? = null,
    contentDescription: String? = null,
    label: String? = null,
) {
    val retro = LocalRetroStyle.current
    val shape = RoundedCornerShape(10.dp)
    val bg = fill ?: if (active) retro.titleYellow else retro.panelSoft
    // Pick ink or title cream from the actual fill: an inactive panelSoft
    // button on the light theme is cream, so titleInk (near-white) vanished.
    // Active/filled title bars stay dark enough for cream title ink.
    val fg = when {
        !enabled -> retro.textHint
        bg.luminance() > 0.52f -> retro.text
        else -> retro.titleInk
    }
    Row(
        modifier = modifier
            .height(44.dp)
            .widthIn(min = 44.dp)
            .clip(shape)
            .background(bg)
            .border(2.dp, retro.ink, shape)
            .clickable(enabled = enabled, role = Role.Button, onClick = onClick)
            .semantics {
                if (contentDescription != null) this.contentDescription = contentDescription
                if (!enabled) disabled()
            }
            .padding(horizontal = if (label != null) 7.dp else 4.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.Center,
    ) {
        Text(
            text = glyph,
            color = fg,
            fontSize = 12.5.sp,
            fontWeight = FontWeight.ExtraBold,
            maxLines = 1,
        )
        if (label != null) {
            Spacer(Modifier.width(3.dp))
            Text(
                text = label,
                color = fg,
                fontSize = 10.5.sp,
                fontWeight = FontWeight.ExtraBold,
                maxLines = 1,
            )
        }
    }
}

// -------------------------------------------------------------- date helpers

fun formatShortDate(timestamp: Long?, now: Long = System.currentTimeMillis()): String {
    if (timestamp == null) return ""
    val zone = ZoneId.systemDefault()
    val dateTime = Instant.ofEpochMilli(timestamp).atZone(zone)
    val today = Instant.ofEpochMilli(now).atZone(zone).toLocalDate()
    return if (dateTime.toLocalDate() == today) {
        dateTime.format(DateTimeFormatter.ofPattern("HH:mm", Locale.getDefault()))
    } else {
        dateTime.format(DateTimeFormatter.ofPattern("MMM d", Locale.getDefault()))
    }
}

@Composable
fun relativeDayLabel(timestamp: Long?, now: Long = System.currentTimeMillis()): String {
    if (timestamp == null) return ""
    val zone = ZoneId.systemDefault()
    val date = Instant.ofEpochMilli(timestamp).atZone(zone).toLocalDate()
    val today = Instant.ofEpochMilli(now).atZone(zone).toLocalDate()
    return when (date) {
        today -> stringResource(R.string.news_today_header)
        today.minusDays(1) -> stringResource(R.string.news_yesterday_header)
        else -> date.format(DateTimeFormatter.ofPattern("MMM d", Locale.getDefault()))
    }
}

fun formatPublishedDate(timestamp: Long?): String {
    if (timestamp == null) return ""
    return Instant.ofEpochMilli(timestamp)
        .atZone(ZoneId.systemDefault())
        .format(DateTimeFormatter.ofPattern("MMM d, yyyy  HH:mm", Locale.getDefault()))
}

fun formatBytes(bytes: Long): String = when {
    bytes >= 1024L * 1024L -> String.format(Locale.US, "%.1f MB", bytes / (1024.0 * 1024.0))
    bytes >= 1024L -> String.format(Locale.US, "%.1f KB", bytes / 1024.0)
    else -> "$bytes B"
}
