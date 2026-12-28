package com.huabi.lens.ui.reader

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.unit.dp
import com.huabi.lens.ui.retro.LocalRetroStyle

/**
 * Subtle reading overlay of positioned OCR word boxes for one image page.
 * Drawn on a Canvas inside the page's slot Box (inside the viewer's
 * graphicsLayer-transformed Row), so boxes stay aligned and scale with pinch
 * zoom, pan and spreads. Purely visual: taps are routed through the viewer's
 * gesture box, which hit-tests OCR boxes in image space.
 */
@Composable
fun ReaderOcrOverlay(
    page: ReaderOcrPage,
    fitted: ReaderViewRect,
    selected: ReaderOcrWordBox?,
    modifier: Modifier = Modifier,
    /** False hides the always-on word grid so artwork stays clean; the
     *  currently tapped word is still highlighted. */
    showAllBoxes: Boolean = true,
) {
    if (page.isEmpty || fitted.width <= 0f || fitted.height <= 0f) return
    val retro = LocalRetroStyle.current
    val imageWidth = page.imageWidth.toFloat()
    val imageHeight = page.imageHeight.toFloat()
    val normalFill = Color(0xFFFFD76A).copy(alpha = 0.13f)
    val normalOutline = Color(0xFFFFD76A).copy(alpha = 0.50f)
    val selectedFill = retro.accent.copy(alpha = 0.30f)
    val selectedOutline = retro.accent.copy(alpha = 0.95f)
    Canvas(modifier = modifier.fillMaxSize()) {
        val corner = CornerRadius(3.dp.toPx(), 3.dp.toPx())
        val stroke = Stroke(width = 1.dp.toPx())
        for (line in page.lines) {
            for (word in line.words) {
                val isSelected = selected != null &&
                    selected.rect == word.rect &&
                    selected.text == word.text
                if (!showAllBoxes && !isSelected) continue
                val slotRect = ReaderOcrGeometry.imageRectToSlot(
                    imageRect = word.rect,
                    fitted = fitted,
                    imageWidth = imageWidth,
                    imageHeight = imageHeight,
                )
                if (slotRect.width <= 0f || slotRect.height <= 0f) continue
                val topLeft = Offset(slotRect.left, slotRect.top)
                val size = Size(slotRect.width, slotRect.height)
                drawRoundRect(
                    color = if (isSelected) selectedFill else normalFill,
                    topLeft = topLeft,
                    size = size,
                    cornerRadius = corner,
                )
                drawRoundRect(
                    color = if (isSelected) selectedOutline else normalOutline,
                    topLeft = topLeft,
                    size = size,
                    cornerRadius = corner,
                    style = stroke,
                )
            }
        }
    }
}
