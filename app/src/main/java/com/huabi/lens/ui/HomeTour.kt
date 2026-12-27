package com.huabi.lens.ui

import androidx.activity.compose.BackHandler
import androidx.annotation.StringRes
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.relocation.BringIntoViewRequester
import androidx.compose.foundation.relocation.bringIntoViewRequester
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.clickable
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.ui.composed
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.RoundRect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathFillType
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.boundsInRoot
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.zIndex
import com.huabi.lens.R
import com.huabi.lens.ui.retro.LocalRetroStyle
import com.huabi.lens.ui.retro.PixelRule
import com.huabi.lens.ui.retro.RetroButton
import com.huabi.lens.ui.retro.RetroWindow
import com.huabi.lens.ui.retro.onFillInk
import kotlinx.coroutines.delay

/**
 * Anchors for the in-app quick tour: bounds are reported by the live home
 * composition and read by the overlay, which is drawn in the same root so
 * the spotlight and card share one coordinate space. Entries leave when
 * their composable does, so a stale anchor can never highlight empty space.
 */
object HomeTourAnchors {
    val bounds = mutableStateMapOf<String, Rect>()
    private val requesters = mutableMapOf<String, BringIntoViewRequester>()

    internal fun register(id: String, requester: BringIntoViewRequester) {
        requesters[id] = requester
    }

    internal fun unregister(id: String, requester: BringIntoViewRequester) {
        if (requesters[id] === requester) {
            requesters.remove(id)
            bounds.remove(id)
        }
    }

    internal fun requester(id: String): BringIntoViewRequester? = requesters[id]
}

/** Marks a home element as a stop on the quick tour and lets a step scroll it
 *  into view before the spotlight is drawn. */
fun Modifier.homeTourAnchor(id: String): Modifier = composed {
    val requester = remember { BringIntoViewRequester() }
    DisposableEffect(id, requester) {
        HomeTourAnchors.register(id, requester)
        onDispose { HomeTourAnchors.unregister(id, requester) }
    }
    this
        .bringIntoViewRequester(requester)
        .onGloballyPositioned { coordinates -> HomeTourAnchors.bounds[id] = coordinates.boundsInRoot() }
}

/** Extra illustration a tour step draws inside its card. */
enum class HomeTourDemo { MODES, WORD_CARD }

/** One stop of the quick tour. */
data class HomeTourStep(
    val anchor: String?,
    @StringRes val title: Int,
    @StringRes val body: Int,
    val demo: HomeTourDemo? = null,
)

/** The home tour, ordered from the big picture to each part of the dashboard.
 *  Anchors name elements in [HuabiHomeScreen]; null is a centred explainer. */
val HOME_TOUR_STEPS: List<HomeTourStep> = listOf(
    HomeTourStep("home.capture", R.string.home_tour_1_title, R.string.home_tour_1_body),
    HomeTourStep("home.power", R.string.home_tour_2_title, R.string.home_tour_2_body, HomeTourDemo.MODES),
    HomeTourStep("home.gestures", R.string.home_tour_3_title, R.string.home_tour_3_body),
    HomeTourStep("home.language", R.string.home_tour_4_title, R.string.home_tour_4_body),
    HomeTourStep("home.reading", R.string.home_tour_reading_title, R.string.home_tour_reading_body),
    HomeTourStep("home.play", R.string.home_tour_play_title, R.string.home_tour_play_body),
    HomeTourStep(null, R.string.home_tour_5_title, R.string.home_tour_5_body, HomeTourDemo.WORD_CARD),
    HomeTourStep("home.configure", R.string.home_tour_6_title, R.string.home_tour_6_body),
    HomeTourStep("home.learning", R.string.home_tour_7_title, R.string.home_tour_7_body),
    HomeTourStep("home.tools", R.string.home_tour_8_title, R.string.home_tour_8_body),
    HomeTourStep("home.support", R.string.home_tour_9_title, R.string.home_tour_9_body),
)

/**
 * First-run invite card on the home dashboard. Dismissing it or finishing
 * the tour persists [com.huabi.lens.Prefs.homeTourDone]; the Support hub
 * keeps a replay row so the tour is never lost.
 */
@Composable
fun HomeTourInviteCard(
    onStart: () -> Unit,
    onDismiss: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val retro = LocalRetroStyle.current
    RetroWindow(
        titleBarColor = retro.titleOrange,
        modifier = modifier.fillMaxWidth(),
        shadow = 3.dp,
        corner = 16.dp,
        titleBar = {
            Text(
                stringResource(R.string.home_tour_invite_title).uppercase(),
                color = retro.titleInk,
                fontSize = 12.sp,
                fontWeight = FontWeight.ExtraBold,
                letterSpacing = 1.1.sp,
                modifier = Modifier.weight(1f),
            )
            // No decorative window controls here: this card only has real
            // buttons below, and fake dots look tappable.
        },
        content = {
            Column(Modifier.padding(horizontal = 14.dp, vertical = 12.dp)) {
                Text(
                    stringResource(R.string.home_tour_invite_body),
                    color = retro.text,
                    fontSize = 14.sp,
                    lineHeight = 20.sp,
                )
                Spacer(Modifier.height(10.dp))
                FlowRow(
                    Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalArrangement = Arrangement.spacedBy(4.dp),
                ) {
                    RetroButton(
                        onClick = onStart,
                        fill = retro.accent,
                        corner = 10.dp,
                        elevation = 2.dp,
                        modifier = Modifier.heightIn(min = 48.dp),
                    ) {
                        Text(
                            stringResource(R.string.home_tour_start),
                            color = onFillInk(retro.accent),
                            fontSize = 14.sp,
                            fontWeight = FontWeight.ExtraBold,
                            textAlign = TextAlign.Center,
                        )
                    }
                    TextButton(onClick = onDismiss, modifier = Modifier.heightIn(min = 48.dp)) {
                        Text(
                            stringResource(R.string.home_tour_not_now),
                            color = retro.textMuted,
                            fontSize = 13.sp,
                            fontWeight = FontWeight.SemiBold,
                        )
                    }
                }
            }
        },
    )
}

/**
 * The guided tour overlay itself: a full-root scrim with a spotlight hole
 * over the referenced anchor, a breathing ring around it, and a retro card
 * that places itself in the roomier side of the anchor (above or below),
 * scrolls its own copy when that room is short, and never clips a step.
 */
@Composable
fun HomeTourOverlay(
    stepIndex: Int,
    onNext: () -> Unit,
    onBack: () -> Unit,
    onClose: () -> Unit,
    steps: List<HomeTourStep> = HOME_TOUR_STEPS,
    modifier: Modifier = Modifier,
) {
    val step = steps.getOrNull(stepIndex) ?: return
    val retro = LocalRetroStyle.current
    val anchor = step.anchor?.let { HomeTourAnchors.bounds[it] }
    val last = stepIndex == steps.lastIndex
    val density = LocalDensity.current

    // The destination may still be scrolling into place when the step starts.
    // Ask once, then let the reader keep their own scroll position.
    LaunchedEffect(stepIndex) {
        val id = step.anchor ?: return@LaunchedEffect
        repeat(18) {
            delay(110L)
            val requester = HomeTourAnchors.requester(id)
            if (requester != null) {
                requester.bringIntoView()
                return@LaunchedEffect
            }
        }
    }

    BackHandler(enabled = true) {
        if (stepIndex > 0) onBack() else onClose()
    }

    BoxWithConstraints(modifier.fillMaxSize().zIndex(20f)) {
        val w = constraints.maxWidth.toFloat()
        val h = constraints.maxHeight.toFloat()
        val padPx = with(density) { 16.dp.toPx() }
        val gapPx = with(density) { 14.dp.toPx() }

        // Scrim with a hole over the anchor. One EvenOdd path leaves the
        // hole undimmed; taps on the scrim are consumed so the dashboard
        // underneath never receives them while the tour is up.
        Canvas(
            Modifier
                .fillMaxSize()
                .pointerInput(stepIndex) { detectTapGestures { } },
        ) {
            val hole = anchor?.let {
                Rect(
                    it.left - 4.dp.toPx(), it.top - 4.dp.toPx(),
                    it.right + 4.dp.toPx(), it.bottom + 4.dp.toPx(),
                )
            }
            val scrim = Path().apply {
                fillType = PathFillType.EvenOdd
                addRect(Rect(0f, 0f, size.width, size.height))
                if (hole != null) addRoundRect(RoundRect(hole, CornerRadius(20.dp.toPx())))
            }
            drawPath(scrim, Color(0xB8151024))
            if (hole != null) {
                drawRoundRect(
                    color = retro.accent.copy(alpha = 0.9f),
                    topLeft = hole.topLeft,
                    size = hole.size,
                    cornerRadius = CornerRadius(20.dp.toPx()),
                    style = Stroke(width = 2.dp.toPx()),
                )
                drawRoundRect(
                    color = Color.White.copy(alpha = 0.55f),
                    topLeft = hole.topLeft + Offset(1.5.dp.toPx(), 1.5.dp.toPx()),
                    size = Size(hole.width - 3.dp.toPx(), hole.height - 3.dp.toPx()),
                    cornerRadius = CornerRadius(18.dp.toPx()),
                    style = Stroke(width = 1.dp.toPx()),
                )
            }
        }

        // Card placement: centred for anchorless explainers; otherwise in the
        // roomier side of the anchor, or in the free half for a target that
        // fills most of the screen.
        val largeTarget = anchor != null && anchor.height > h * 0.46f
        val spaceAbove = anchor?.let { it.top - gapPx - padPx } ?: (h * 0.5f)
        val spaceBelow = anchor?.let { h - it.bottom - gapPx - padPx } ?: (h * 0.5f)
        // A target centred on the screen leaves almost no clear band either
        // side. Squeezing the card into that band pushed its Next button
        // below the fold; treat it like a large target instead: the card
        // takes the free half of the screen and may overlap the target's
        // edge rather than hiding its own controls.
        val cramped = anchor != null && !largeTarget &&
            maxOf(spaceAbove, spaceBelow) < h * 0.36f
        val overlap = largeTarget || cramped
        val placeAbove = when {
            anchor == null -> false
            overlap -> anchor.center.y > h * 0.54f
            else -> spaceAbove > spaceBelow
        }
        val maxHeightDp = when {
            anchor == null -> with(density) { (h * 0.80f).toDp() }.coerceAtLeast(240.dp)
            overlap -> with(density) { (h * 0.58f).toDp() }.coerceAtLeast(240.dp)
            else -> {
                val room = maxOf(spaceAbove, spaceBelow)
                with(density) { (room - 6.dp.toPx()).toDp() }.coerceIn(240.dp, 520.dp)
            }
        }
        val drawCard: @Composable () -> Unit = {
            Box(Modifier.pointerInput(Unit) { detectTapGestures { } }) {
                HomeTourCard(
                    step = step,
                    stepIndex = stepIndex,
                    total = steps.size,
                    last = last,
                    onBack = onBack,
                    onNext = onNext,
                    onClose = onClose,
                    modifier = Modifier
                        .widthIn(max = 440.dp)
                        .fillMaxWidth()
                        .padding(horizontal = 16.dp)
                        .heightIn(max = maxHeightDp),
                )
            }
        }
        when {
            anchor == null -> Box(Modifier.align(Alignment.Center)) { drawCard() }
            overlap -> {
                if (placeAbove) {
                    Box(Modifier.align(Alignment.TopCenter).padding(top = 16.dp)) { drawCard() }
                } else {
                    Box(Modifier.align(Alignment.BottomCenter).padding(bottom = 18.dp)) { drawCard() }
                }
            }
            placeAbove -> {
                val bottomPad = with(density) { (h - anchor.top + gapPx).toDp() }
                Box(
                    Modifier
                        .align(Alignment.BottomCenter)
                        .padding(bottom = bottomPad.coerceAtLeast(8.dp)),
                ) { drawCard() }
            }
            else -> {
                val topPad = with(density) { (anchor.bottom + gapPx).toDp() }
                Box(
                    Modifier
                        .align(Alignment.TopCenter)
                        .padding(top = topPad.coerceAtLeast(8.dp)),
                ) { drawCard() }
            }
        }
    }
}

@Composable
private fun HomeTourCard(
    step: HomeTourStep,
    stepIndex: Int,
    total: Int,
    last: Boolean,
    onBack: () -> Unit,
    onNext: () -> Unit,
    onClose: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val retro = LocalRetroStyle.current
    val ctx = LocalContext.current
    val stepLabel = ctx.getString(R.string.home_tour_step_of, stepIndex + 1, total)
    RetroWindow(
        titleBarColor = retro.titleOrange,
        modifier = modifier
            .semantics { contentDescription = ctx.getString(step.title) }
            .shadow(5.dp, RoundedCornerShape(18.dp)),
        shadow = 5.dp,
        corner = 18.dp,
        titleBar = {
            Text(
                stringResource(R.string.home_tour_label).uppercase(),
                color = retro.titleInk,
                fontSize = 12.sp,
                fontWeight = FontWeight.ExtraBold,
                letterSpacing = 1.1.sp,
                modifier = Modifier.weight(1f),
            )
            Text(
                stepLabel,
                color = retro.titleInk.copy(alpha = 0.82f),
                fontSize = 11.sp,
                fontWeight = FontWeight.Bold,
                modifier = Modifier.padding(end = 10.dp),
            )
            Box(
                Modifier
                    .size(44.dp)
                    .clip(CircleShape)
                    .clickable(role = Role.Button, onClick = onClose)
                    .semantics {
                        contentDescription = ctx.getString(R.string.home_tour_close)
                    },
                contentAlignment = Alignment.Center,
            ) {
                Icon(
                    painterResource(R.drawable.ic_close),
                    contentDescription = null,
                    tint = retro.titleInk,
                    modifier = Modifier.size(16.dp),
                )
            }
        },
        content = {
            Column(Modifier.fillMaxWidth()) {
                Column(
                    Modifier
                        .fillMaxWidth()
                        .weight(1f, fill = false)
                        .verticalScroll(rememberScrollState())
                        .padding(horizontal = 16.dp)
                        .padding(top = 14.dp, bottom = 10.dp),
                ) {
                    Text(
                        stringResource(step.title),
                        color = retro.text,
                        fontSize = 20.sp,
                        lineHeight = 26.sp,
                        fontWeight = FontWeight.ExtraBold,
                    )
                    Spacer(Modifier.height(8.dp))
                    step.demo?.let { demo ->
                        HomeTourDemoArt(demo)
                        Spacer(Modifier.height(10.dp))
                    }
                    Text(
                        stringResource(step.body),
                        color = retro.text,
                        fontSize = 15.sp,
                        lineHeight = 22.sp,
                    )
                }
                // Footer stays pinned under the scrollable copy so Next,
                // Back and Skip are always reachable even on a short card.
                Column(Modifier.fillMaxWidth()) {
                    PixelRule(
                        color = retro.divider,
                        modifier = Modifier.padding(horizontal = 16.dp),
                    )
                    // Progress dots sit on their own slim row so 11 steps
                    // never collide with Skip/Back/Next on narrow phones.
                    Row(
                        Modifier
                            .fillMaxWidth()
                            .padding(top = 8.dp, start = 16.dp, end = 16.dp),
                        horizontalArrangement = Arrangement.Center,
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        repeat(total) { i ->
                            Box(
                                Modifier
                                    .size(if (i == stepIndex) 9.dp else 7.dp)
                                    .clip(CircleShape)
                                    .background(
                                        if (i == stepIndex) retro.accent
                                        else retro.divider,
                                    ),
                            )
                        }
                    }
                    FlowRow(
                        Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 16.dp, vertical = 8.dp),
                        horizontalArrangement = Arrangement.spacedBy(4.dp, Alignment.End),
                        verticalArrangement = Arrangement.spacedBy(4.dp),
                    ) {
                        if (!last) {
                            TextButton(
                                onClick = onClose,
                                modifier = Modifier.heightIn(min = 44.dp),
                            ) {
                                Text(
                                    stringResource(R.string.home_tour_skip),
                                    color = retro.textMuted,
                                    fontSize = 13.sp,
                                    fontWeight = FontWeight.SemiBold,
                                )
                            }
                        }
                        if (stepIndex > 0) {
                            TextButton(
                                onClick = onBack,
                                modifier = Modifier.heightIn(min = 44.dp),
                            ) {
                                Text(
                                    stringResource(R.string.home_tour_back),
                                    color = retro.text,
                                    fontSize = 14.sp,
                                    fontWeight = FontWeight.Bold,
                                )
                            }
                        }
                        RetroButton(
                            onClick = onNext,
                            fill = retro.accent,
                            corner = 11.dp,
                            elevation = 2.dp,
                            modifier = Modifier.heightIn(min = 44.dp),
                        ) {
                            Text(
                                stringResource(if (last) R.string.home_tour_finish else R.string.home_tour_next),
                                color = onFillInk(retro.accent),
                                fontSize = 14.sp,
                                fontWeight = FontWeight.ExtraBold,
                                textAlign = TextAlign.Center,
                            )
                        }
                    }
                }
            }
        },
    )
}

/** Small drawn explanations so a feature is shown as well as described. */
@Composable
private fun HomeTourDemoArt(demo: HomeTourDemo) {
    val retro = LocalRetroStyle.current
    when (demo) {
        HomeTourDemo.MODES -> {
            FlowRow(
                Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(12.dp))
                    .background(retro.panelSoft)
                    .border(2.dp, retro.ink, RoundedCornerShape(12.dp))
                    .padding(horizontal = 10.dp, vertical = 10.dp),
                horizontalArrangement = Arrangement.spacedBy(6.dp),
                verticalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                DemoChip(stringResource(R.string.overlay_mode_option_definitions), active = true, retro = retro)
                DemoChip(stringResource(R.string.overlay_mode_option_translation), active = false, retro = retro)
                DemoChip(stringResource(R.string.overlay_mode_option_furigana), active = false, retro = retro)
            }
        }
        HomeTourDemo.WORD_CARD -> {
            Column(
                Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(14.dp))
                    .background(retro.panelSoft)
                    .border(2.dp, retro.ink, RoundedCornerShape(14.dp))
                    .padding(12.dp),
            ) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(
                        stringResource(R.string.home_tour_5_demo_word),
                        color = retro.text,
                        fontSize = 17.sp,
                        fontWeight = FontWeight.ExtraBold,
                        modifier = Modifier.weight(1f),
                    )
                    Box(
                        Modifier
                            .clip(RoundedCornerShape(8.dp))
                            .background(retro.accent)
                            .padding(horizontal = 8.dp, vertical = 3.dp),
                    ) {
                        Text(
                            ctxString(R.string.home_tour_5_demo_tabs),
                            color = onFillInk(retro.accent),
                            fontSize = 10.sp,
                            fontWeight = FontWeight.ExtraBold,
                        )
                    }
                }
                Spacer(Modifier.height(8.dp))
                listOf(
                    R.string.home_tour_5_demo_step1,
                    R.string.home_tour_5_demo_step2,
                    R.string.home_tour_5_demo_step3,
                ).forEach { line ->
                    Row(
                        Modifier.padding(vertical = 3.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Box(
                            Modifier
                                .size(6.dp)
                                .clip(CircleShape)
                                .background(retro.accent),
                        )
                        Spacer(Modifier.width(7.dp))
                        Text(
                            stringResource(line),
                            color = retro.text,
                            fontSize = 13.sp,
                            fontWeight = FontWeight.SemiBold,
                        )
                    }
                }
                Spacer(Modifier.height(6.dp))
                Text(
                    stringResource(R.string.home_tour_5_demo_caption),
                    color = retro.textMuted,
                    fontSize = 11.sp,
                    lineHeight = 15.sp,
                )
            }
        }
    }
}

@Composable
private fun ctxString(@StringRes id: Int): String = stringResource(id)

@Composable
private fun DemoChip(label: String, active: Boolean, retro: com.huabi.lens.ui.retro.RetroStyle) {
    Text(
        label,
        color = if (active) onFillInk(retro.accent) else retro.textMuted,
        fontSize = 11.sp,
        fontWeight = FontWeight.ExtraBold,
        textAlign = TextAlign.Center,
        modifier = Modifier
            .clip(RoundedCornerShape(9.dp))
            .background(if (active) retro.accent else retro.panel)
            .border(1.5.dp, retro.ink, RoundedCornerShape(9.dp))
            .padding(horizontal = 8.dp, vertical = 6.dp),
    )
}
