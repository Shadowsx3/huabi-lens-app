package com.huabi.lens.ui

import android.graphics.drawable.Drawable
import android.graphics.drawable.GradientDrawable
import androidx.activity.compose.BackHandler
import androidx.annotation.DrawableRes
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.huabi.lens.Prefs
import com.huabi.lens.R
import com.huabi.lens.language.ChineseScriptVariant
import com.huabi.lens.language.LanguagePackStore
import com.huabi.lens.language.SourceLanguageProfiles
import com.huabi.lens.language.TargetSelection
import com.huabi.lens.ui.retro.LocalRetroStyle
import com.huabi.lens.ui.retro.RetroStyle
import com.huabi.lens.ui.retro.panelAccent
import com.huabi.lens.ui.retro.PixelRule
import com.huabi.lens.ui.retro.RetroButton
import com.huabi.lens.ui.retro.RetroWallpaper
import com.huabi.lens.ui.retro.RetroWindow
import com.huabi.lens.ui.retro.WindowControls
import com.huabi.lens.ui.retro.onFillInk
import com.huabi.lens.ui.retro.retroHardCase
import com.huabi.lens.ui.retro.retroScanlines
import java.util.Locale

/**
 * Snapshot the Activity pushes into the Compose onboarding host.
 *
 * [revision] is bumped whenever the Activity refreshes readiness or welcome
 * state, so the screen re-reads Prefs / installed language packs without the
 * Activity having to hand over strings. [installing] shows the in-flight
 * default-target install started by the Continue button.
 */
data class OnboardingUiState(
    val step: AppReadiness.Step = AppReadiness.Step.LANGUAGE,
    val revision: Int = 0,
    val installing: Boolean = false,
    /** In-flight default-target install; shows the retro progress window. */
    val install: OnboardingInstallProgress? = null,
    /** Last default-target install error; shows the retro retry window. */
    val installError: String? = null,
)

/**
 * Window backdrop painted behind the system bars while onboarding is showing.
 * Mirrors RetroStyle's wallpaper gradient (top -> bottom) so the edge-to-edge
 * Compose canvas has no seam against the status/navigation bar strips.
 */
fun onboardingWindowBackground(dark: Boolean): Drawable = GradientDrawable(
    GradientDrawable.Orientation.TOP_BOTTOM,
    intArrayOf(
        if (dark) 0xFF121B15.toInt() else 0xFFFAF6EC.toInt(),
        if (dark) 0xFF0B110D.toInt() else 0xFFF1E7D4.toInt(),
    ),
)

/**
 * Full-screen Jetpack Compose onboarding flow, styled with the same retro
 * console / classic desktop system as the Compose home ([RetroWindow],
 * [RetroWallpaper], [RetroButton]). It replaces the legacy XML pages that
 * lived inside activity_main.xml and keeps the same three readiness steps:
 * LANGUAGE (welcome + language pair), NOTIFICATION and CAPTURE (overlay).
 */
@Composable
fun OnboardingScreen(
    state: OnboardingUiState,
    onContinue: () -> Unit,
    onPickSource: () -> Unit,
    onPickTarget: () -> Unit,
    onGrantNotifications: () -> Unit,
    onSkipNotifications: () -> Unit,
    onOpenOverlaySettings: () -> Unit,
    onSkipCapture: () -> Unit,
    onCancelInstall: () -> Unit = {},
    onDismissInstallError: () -> Unit = {},
    onRetryInstall: () -> Unit = {},
) {
    val retro = LocalRetroStyle.current
    val scrollState = rememberScrollState()
    // Each onboarding step starts at the top; without this the next page
    // inherited the previous page's scroll offset on short screens.
    LaunchedEffect(state.step) { scrollState.scrollTo(0) }
    BackHandler(enabled = state.install != null) { onCancelInstall() }
    BackHandler(enabled = state.install == null && state.installError != null) {
        onDismissInstallError()
    }
    Box(
        Modifier
            .fillMaxSize()
            .background(retro.wallpaperBottom),
    ) {
        RetroWallpaper(Modifier.matchParentSize())
        Column(
            Modifier
                .fillMaxSize()
                .verticalScroll(scrollState)
                .padding(horizontal = 14.dp, vertical = 10.dp),
        ) {
            Column(
                Modifier
                    .widthIn(max = 560.dp)
                    .fillMaxWidth()
                    .align(Alignment.CenterHorizontally),
            ) {
                OnboardingTopBar(state.step)
                Spacer(Modifier.height(12.dp))
                when (state.step) {
                    AppReadiness.Step.LANGUAGE -> WelcomePage(
                        state = state,
                        onContinue = onContinue,
                        onPickSource = onPickSource,
                        onPickTarget = onPickTarget,
                    )
                    AppReadiness.Step.NOTIFICATION -> NotificationPage(
                        onGrantNotifications = onGrantNotifications,
                        onSkipNotifications = onSkipNotifications,
                    )
                    AppReadiness.Step.CAPTURE -> CapturePage(
                        onOpenOverlaySettings = onOpenOverlaySettings,
                        onSkipCapture = onSkipCapture,
                    )
                }
                Spacer(Modifier.height(18.dp))
            }
        }
        state.install?.let { progress ->
            OnboardingInstallProgressWindow(
                progress = progress,
                onCancel = onCancelInstall,
                modifier = Modifier.matchParentSize(),
            )
        }
        if (state.install == null) {
            state.installError?.let { reason ->
                OnboardingInstallErrorWindow(
                    reason = reason,
                    onRetry = {
                        onDismissInstallError()
                        onRetryInstall()
                    },
                    onChooseLanguage = {
                        onDismissInstallError()
                        onPickTarget()
                    },
                    onDismiss = onDismissInstallError,
                    modifier = Modifier.matchParentSize(),
                )
            }
        }
    }
}

// -- Default-target install overlays --------------------------------------

@Composable
private fun OnboardingModalScrim(
    modifier: Modifier = Modifier,
    onDismiss: (() -> Unit)? = null,
    content: @Composable () -> Unit,
) {
    val scrimModifier = if (onDismiss != null) {
        Modifier.clickable(
            interactionSource = remember { MutableInteractionSource() },
            indication = null,
            onClick = onDismiss,
        )
    } else {
        Modifier
    }
    Box(
        modifier
            .background(Color.Black.copy(alpha = 0.58f))
            .then(scrimModifier),
        contentAlignment = Alignment.Center,
    ) {
        // Swallow taps on the window body so they don't dismiss through it.
        Box(
            Modifier
                .padding(horizontal = 24.dp)
                .clickable(
                    interactionSource = remember { MutableInteractionSource() },
                    indication = null,
                    onClick = {},
                ),
            content = { content() },
        )
    }
}

@Composable
private fun OnboardingInstallProgressWindow(
    progress: OnboardingInstallProgress,
    onCancel: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val retro = LocalRetroStyle.current
    OnboardingModalScrim(modifier = modifier) {
        RetroWindow(
            titleBarColor = retro.titleYellow,
            modifier = Modifier
                .widthIn(max = 380.dp)
                .fillMaxWidth(),
            shadow = 4.dp,
            corner = 16.dp,
            titleBar = {
                TitleBadge(R.drawable.ic_download, retro.titleYellow)
                Spacer(Modifier.width(8.dp))
                WindowTitleText(
                    progress.title.ifBlank {
                        stringResource(R.string.onboarding_install_default_title)
                    },
                )
                Spacer(Modifier.width(8.dp))
                WindowControls(color = retro.titleInk.copy(alpha = 0.85f))
            },
            content = {
                Column(
                    Modifier
                        .fillMaxWidth()
                        .padding(14.dp),
                ) {
                    if (progress.message.isNotBlank()) {
                        Text(
                            progress.message,
                            color = retro.text,
                            fontSize = 14.sp,
                            lineHeight = 20.sp,
                        )
                        Spacer(Modifier.height(10.dp))
                    }
                    val percent = progress.percent
                    if (percent != null && !progress.indeterminate) {
                        Text(
                            stringResource(R.string.onboarding_install_percent, percent),
                            color = retro.panelAccent,
                            fontSize = 13.sp,
                            fontWeight = FontWeight.ExtraBold,
                        )
                        Spacer(Modifier.height(6.dp))
                    }
                    OnboardingProgressBar(
                        percent = progress.percent,
                        indeterminate = progress.indeterminate,
                    )
                    Spacer(Modifier.height(14.dp))
                    OnboardingSecondaryButton(
                        label = stringResource(R.string.onboarding_install_cancel),
                        onClick = onCancel,
                    )
                }
            },
        )
    }
}

@Composable
private fun OnboardingInstallErrorWindow(
    reason: String,
    onRetry: () -> Unit,
    onChooseLanguage: () -> Unit,
    onDismiss: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val retro = LocalRetroStyle.current
    OnboardingModalScrim(modifier = modifier, onDismiss = onDismiss) {
        RetroWindow(
            titleBarColor = retro.titleBerry,
            modifier = Modifier
                .widthIn(max = 400.dp)
                .fillMaxWidth(),
            shadow = 4.dp,
            corner = 16.dp,
            titleBar = {
                TitleBadge(R.drawable.ic_warning_triangle, retro.titleBerry)
                Spacer(Modifier.width(8.dp))
                WindowTitleText(stringResource(R.string.lang_download_error_title))
                Spacer(Modifier.width(8.dp))
                WindowControls(color = retro.titleInk.copy(alpha = 0.85f))
            },
            content = {
                Column(
                    Modifier
                        .fillMaxWidth()
                        .padding(14.dp),
                ) {
                    Text(
                        reason,
                        color = retro.text,
                        fontSize = 14.sp,
                        lineHeight = 20.sp,
                    )
                    Spacer(Modifier.height(8.dp))
                    Text(
                        stringResource(R.string.onboarding_install_error_hint),
                        color = retro.textMuted,
                        fontSize = 13.sp,
                        lineHeight = 18.sp,
                    )
                    Spacer(Modifier.height(14.dp))
                    OnboardingPrimaryButton(
                        label = stringResource(R.string.onboarding_install_retry),
                        onClick = onRetry,
                    )
                    Spacer(Modifier.height(8.dp))
                    OnboardingSecondaryButton(
                        label = stringResource(R.string.onboarding_install_choose_language),
                        onClick = onChooseLanguage,
                    )
                    Spacer(Modifier.height(2.dp))
                    TextButton(
                        onClick = onDismiss,
                        modifier = Modifier
                            .fillMaxWidth()
                            .heightIn(min = 44.dp),
                    ) {
                        Text(
                            stringResource(R.string.onboarding_install_not_now),
                            color = retro.textMuted,
                            fontSize = 13.sp,
                            fontWeight = FontWeight.SemiBold,
                        )
                    }
                }
            },
        )
    }
}

@Composable
private fun OnboardingProgressBar(
    percent: Int?,
    indeterminate: Boolean,
    modifier: Modifier = Modifier,
) {
    val retro = LocalRetroStyle.current
    val shape = RoundedCornerShape(8.dp)
    val fraction = ((percent ?: 0).coerceIn(0, 100) / 100f)
    val animated by animateFloatAsState(
        targetValue = if (indeterminate) 0f else fraction,
        label = "onboardingProgress",
    )
    val transition = rememberInfiniteTransition(label = "onboardingProgressPulse")
    val pulse by transition.animateFloat(
        initialValue = 0.35f,
        targetValue = 1f,
        animationSpec = infiniteRepeatable(
            animation = tween(durationMillis = 650),
            repeatMode = RepeatMode.Reverse,
        ),
        label = "onboardingProgressPulseValue",
    )
    Box(
        modifier = modifier
            .fillMaxWidth()
            .height(18.dp)
            .clip(shape)
            .background(retro.panelInset)
            .border(2.dp, retro.ink, shape),
    ) {
        if (indeterminate) {
            Box(
                Modifier
                    .fillMaxWidth(0.42f)
                    .fillMaxHeight()
                    .padding(2.dp)
                    .clip(RoundedCornerShape(4.dp))
                    .background(retro.accent.copy(alpha = pulse))
                    .retroScanlines(retro.scanline),
            )
        } else if (animated > 0.01f) {
            Box(
                Modifier
                    .fillMaxWidth(animated)
                    .fillMaxHeight()
                    .padding(2.dp)
                    .clip(RoundedCornerShape(4.dp))
                    .background(retro.accent)
                    .retroScanlines(retro.scanline),
            )
        }
    }
}

// -- Shared chrome ---------------------------------------------------------

@Composable
private fun OnboardingTopBar(step: AppReadiness.Step) {
    val retro = LocalRetroStyle.current
    val steps = AppReadiness.Step.entries
    Column(
        Modifier
            .fillMaxWidth()
            .retroHardCase(retro.hardShadow, 16.dp, 3.dp)
            .clip(RoundedCornerShape(16.dp))
            .background(retro.panel)
            .border(2.dp, retro.ink, RoundedCornerShape(16.dp)),
    ) {
        Row(
            Modifier
                .fillMaxWidth()
                .background(retro.titleYellow)
                .retroScanlines(retro.scanline)
                .padding(horizontal = 10.dp, vertical = 6.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Box(
                Modifier
                    .size(22.dp)
                    .clip(RoundedCornerShape(7.dp))
                    .background(retro.titlePink)
                    .border(1.5.dp, retro.ink, RoundedCornerShape(7.dp)),
                contentAlignment = Alignment.Center,
            ) {
                Icon(
                    painterResource(R.drawable.ic_translate),
                    contentDescription = null,
                    tint = retro.titleInk,
                    modifier = Modifier.size(14.dp),
                )
            }
            Spacer(Modifier.width(8.dp))
            Text(
                stringResource(R.string.app_name).uppercase(),
                color = retro.titleInk,
                fontSize = 11.sp,
                fontWeight = FontWeight.ExtraBold,
                letterSpacing = 1.4.sp,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f),
            )
            Text(
                "${step.ordinal + 1} / ${steps.size}",
                color = retro.text,
                fontSize = 10.sp,
                fontWeight = FontWeight.ExtraBold,
                letterSpacing = 0.8.sp,
                modifier = Modifier
                    .padding(end = 8.dp)
                    .clip(RoundedCornerShape(6.dp))
                    .background(retro.panel)
                    .border(1.5.dp, retro.ink, RoundedCornerShape(6.dp))
                    .padding(horizontal = 6.dp, vertical = 2.dp),
            )
            WindowControls(color = retro.titleInk.copy(alpha = 0.85f))
        }
        Row(
            Modifier
                .fillMaxWidth()
                .padding(horizontal = 12.dp, vertical = 9.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            steps.forEachIndexed { index, item ->
                val fill = when {
                    item == step -> retro.accent
                    item.ordinal < step.ordinal -> retro.panelSoft
                    else -> retro.panelInset
                }
                Box(
                    Modifier
                        .weight(1f)
                        .height(14.dp)
                        .clip(RoundedCornerShape(5.dp))
                        .background(fill)
                        .border(2.dp, retro.ink, RoundedCornerShape(5.dp)),
                ) {
                    if (item == step) {
                        Box(
                            Modifier
                                .fillMaxSize()
                                .background(retro.titleInk.copy(alpha = 0.18f)),
                        )
                    }
                }
                if (index < steps.lastIndex) Spacer(Modifier.width(6.dp))
            }
        }
    }
}

@Composable
private fun TitleBadge(@DrawableRes iconRes: Int, fill: Color) {
    val retro = LocalRetroStyle.current
    Box(
        Modifier
            .size(24.dp)
            .clip(RoundedCornerShape(8.dp))
            .background(fill)
            .border(1.5.dp, retro.ink, RoundedCornerShape(8.dp)),
        contentAlignment = Alignment.Center,
    ) {
        Icon(
            painterResource(iconRes),
            contentDescription = null,
            tint = onFillInk(fill),
            modifier = Modifier.size(14.dp),
        )
    }
}

@Composable
private fun ChevronBadge(size: Int = 26) {
    val retro = LocalRetroStyle.current
    Box(
        Modifier
            .size(size.dp)
            .clip(RoundedCornerShape(8.dp))
            .background(retro.panelSoft)
            .border(1.5.dp, retro.ink, RoundedCornerShape(8.dp)),
        contentAlignment = Alignment.Center,
    ) {
        Icon(
            painterResource(R.drawable.ic_chevron_right),
            contentDescription = null,
            tint = retro.text,
            modifier = Modifier.size((size * 0.58f).dp),
        )
    }
}

@Composable
private fun RowScope.WindowTitleText(text: String) {
    val retro = LocalRetroStyle.current
    Text(
        text.uppercase(),
        color = retro.titleInk,
        fontSize = 12.sp,
        fontWeight = FontWeight.ExtraBold,
        letterSpacing = 1.0.sp,
        lineHeight = 15.sp,
        maxLines = 2,
        overflow = TextOverflow.Ellipsis,
        modifier = Modifier.weight(1f),
    )
}

// -- Page 0: Welcome + language pair ---------------------------------------

private data class WelcomeData(
    val sourceInstalled: Boolean,
    val sourceName: String,
    val targetName: String,
)

@Composable
private fun WelcomePage(
    state: OnboardingUiState,
    onContinue: () -> Unit,
    onPickSource: () -> Unit,
    onPickTarget: () -> Unit,
) {
    val retro = LocalRetroStyle.current
    val ctx = LocalContext.current
    val welcome = remember(ctx, state.revision) {
        val p = Prefs(ctx)
        val srcInstalled = LanguagePackStore.isInstalled(ctx, p.sourceLangId)
        val tgtSet = p.hasTargetLangBeenSet
        val sourceCode = SourceLanguageProfiles[p.sourceLangId].translationCode
        val effectiveTarget = if (tgtSet) {
            TargetSelection(p.targetLang, p.targetChineseVariant)
        } else {
            WelcomeDefaults.computeDefaultTarget(sourceCode)
        }
        val tgtLocale = Locale.forLanguageTag(
            if (ChineseScriptVariant.isChineseTarget(effectiveTarget.code)) {
                effectiveTarget.chineseVariant.code
            } else {
                effectiveTarget.code
            },
        )
        WelcomeData(
            sourceInstalled = srcInstalled,
            sourceName = if (srcInstalled) {
                p.sourceLangId.displayName(tgtLocale)
            } else {
                ctx.getString(R.string.onboarding_welcome_row_placeholder)
            },
            targetName = ChineseScriptVariant.targetDisplayName(
                effectiveTarget.code,
                effectiveTarget.chineseVariant,
                tgtLocale,
            ),
        )
    }
    val appName = stringResource(R.string.app_name)
    val continueLabel = stringResource(
        if (welcome.sourceInstalled) R.string.onboarding_welcome_continue
        else R.string.onboarding_welcome_select_source,
    )

    RetroWindow(
        titleBarColor = retro.titlePink,
        modifier = Modifier.fillMaxWidth(),
        shadow = 4.dp,
        corner = 16.dp,
        titleBar = {
            TitleBadge(R.drawable.ic_translate, retro.titlePink)
            Spacer(Modifier.width(9.dp))
            WindowTitleText(stringResource(R.string.onboarding_welcome_title))
            Spacer(Modifier.width(8.dp))
            WindowControls(color = retro.titleInk.copy(alpha = 0.85f))
        },
        content = {
            Column(
                Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 14.dp, vertical = 14.dp),
            ) {
                Text(
                    highlightedText(
                        text = stringResource(R.string.onboarding_welcome_title),
                        needle = appName,
                        base = retro.text,
                        highlight = onboardingHighlightInk(retro),
                        highlightWeight = FontWeight.Black,
                    ),
                    fontSize = 22.sp,
                    fontWeight = FontWeight.Black,
                    lineHeight = 27.sp,
                )
                Spacer(Modifier.height(6.dp))
                Text(
                    stringResource(R.string.onboarding_welcome_tagline),
                    color = retro.textMuted,
                    fontSize = 14.sp,
                    lineHeight = 20.sp,
                )
                Spacer(Modifier.height(12.dp))
                OnboardingGestureHint()
                Spacer(Modifier.height(14.dp))

                WelcomeLaneCard(
                    title = stringResource(R.string.onboarding_welcome_play_title),
                    body = stringResource(R.string.onboarding_welcome_play_body),
                    iconRes = R.drawable.ic_translate,
                    titleBarColor = retro.titleTeal,
                )
                Spacer(Modifier.height(10.dp))
                WelcomeLaneCard(
                    title = stringResource(R.string.onboarding_welcome_learn_title),
                    body = stringResource(R.string.onboarding_welcome_learn_body_plain),
                    iconRes = R.drawable.ic_dictionary,
                    titleBarColor = retro.titleOrange,
                )
                Spacer(Modifier.height(16.dp))

                LanguageSelectorRow(
                    label = stringResource(R.string.lang_translate_from),
                    value = welcome.sourceName,
                    placeholder = !welcome.sourceInstalled,
                    titleBarColor = retro.titlePink,
                    onClick = onPickSource,
                )
                Spacer(Modifier.height(10.dp))
                LanguageSelectorRow(
                    label = stringResource(R.string.lang_translate_to),
                    value = welcome.targetName,
                    placeholder = false,
                    titleBarColor = retro.titleTeal,
                    onClick = onPickTarget,
                )
                Spacer(Modifier.height(16.dp))

                OnboardingPrimaryButton(
                    label = continueLabel,
                    onClick = onContinue,
                    loading = state.installing,
                )
            }
        },
    )
}

@Composable
private fun OnboardingGestureHint() {
    val retro = LocalRetroStyle.current
    Row(
        Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(10.dp))
            .background(retro.soft(retro.accent, light = 0.46f, dark = 0.26f))
            .border(2.dp, retro.ink, RoundedCornerShape(10.dp))
            .padding(horizontal = 11.dp, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(
            painterResource(R.drawable.ic_touch_app),
            contentDescription = null,
            tint = retro.onSoft(retro.accent),
            modifier = Modifier.size(22.dp),
        )
        Spacer(Modifier.width(9.dp))
        Text(
            stringResource(R.string.onboarding_gesture_hint),
            color = retro.text,
            fontSize = 13.5.sp,
            fontWeight = FontWeight.SemiBold,
            lineHeight = 18.sp,
            modifier = Modifier.weight(1f),
        )
    }
}

@Composable
private fun WelcomeLaneCard(
    title: String,
    body: String,
    @DrawableRes iconRes: Int,
    titleBarColor: Color,
) {
    val retro = LocalRetroStyle.current
    RetroWindow(
        titleBarColor = titleBarColor,
        modifier = Modifier.fillMaxWidth(),
        shadow = 3.dp,
        corner = 14.dp,
        titleBar = {
            TitleBadge(iconRes, titleBarColor)
            Spacer(Modifier.width(8.dp))
            Text(
                title,
                color = retro.titleInk,
                fontSize = 12.sp,
                fontWeight = FontWeight.ExtraBold,
                lineHeight = 15.sp,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f),
            )
        },
        content = {
            Text(
                body,
                color = retro.textMuted,
                fontSize = 13.5.sp,
                lineHeight = 19.sp,
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 12.dp, vertical = 11.dp),
            )
        },
    )
}

@Composable
private fun LanguageSelectorRow(
    label: String,
    value: String,
    placeholder: Boolean,
    titleBarColor: Color,
    onClick: () -> Unit,
) {
    val retro = LocalRetroStyle.current
    RetroWindow(
        titleBarColor = titleBarColor,
        modifier = Modifier
            .fillMaxWidth()
            .clickable(role = Role.Button, onClick = onClick),
        shadow = 3.dp,
        corner = 14.dp,
        titleBar = {
            Text(
                label.uppercase(),
                color = retro.titleInk,
                fontSize = 10.sp,
                fontWeight = FontWeight.ExtraBold,
                letterSpacing = 0.9.sp,
                lineHeight = 13.sp,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f),
            )
            // No decorative window controls on this selectable row: the whole
            // card is the tap target.
        },
        content = {
            Row(
                Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 12.dp, vertical = 11.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    value,
                    color = if (placeholder) retro.textHint else retro.text,
                    fontSize = 15.sp,
                    fontWeight = FontWeight.ExtraBold,
                    lineHeight = 19.sp,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f),
                )
                Spacer(Modifier.width(8.dp))
                ChevronBadge()
            }
        },
    )
}

// -- Page 1: Notification permission ---------------------------------------

@Composable
private fun NotificationPage(
    onGrantNotifications: () -> Unit,
    onSkipNotifications: () -> Unit,
) {
    val retro = LocalRetroStyle.current
    val appName = stringResource(R.string.app_name)
    RetroWindow(
        titleBarColor = retro.titleTeal,
        modifier = Modifier.fillMaxWidth(),
        shadow = 4.dp,
        corner = 16.dp,
        titleBar = {
            TitleBadge(R.drawable.ic_ai_info, retro.titleTeal)
            Spacer(Modifier.width(9.dp))
            WindowTitleText(stringResource(R.string.onboarding_notif_title))
            Spacer(Modifier.width(8.dp))
            WindowControls(color = retro.titleInk.copy(alpha = 0.85f))
        },
        content = {
            Column(
                Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 14.dp, vertical = 14.dp),
            ) {
                Text(
                    stringResource(R.string.onboarding_notif_intro),
                    color = retro.textMuted,
                    fontSize = 14.sp,
                    lineHeight = 20.sp,
                )
                Spacer(Modifier.height(16.dp))

                OnboardingRowCard(
                    iconRes = R.drawable.ic_close,
                    title = stringResource(R.string.onboarding_notif_row_alerts_title),
                    subtitle = stringResource(R.string.onboarding_notif_row_alerts_sub),
                    badgeFill = retro.panelInset,
                    iconTint = retro.textMuted,
                    background = retro.panelSoft,
                )
                Spacer(Modifier.height(10.dp))
                OnboardingRowCard(
                    iconRes = R.drawable.ic_close,
                    title = stringResource(R.string.onboarding_notif_row_silent_title),
                    subtitle = stringResource(R.string.onboarding_notif_row_silent_sub),
                    badgeFill = retro.panelInset,
                    iconTint = retro.textMuted,
                    background = retro.panelSoft,
                )
                Spacer(Modifier.height(10.dp))
                OnboardingRowCard(
                    iconRes = R.drawable.ic_check,
                    title = stringResource(R.string.onboarding_notif_row_status_title),
                    subtitle = highlightedText(
                        text = stringResource(R.string.onboarding_notif_row_status_sub),
                        needle = appName,
                        base = retro.textMuted,
                        highlight = onboardingHighlightInk(retro),
                    ),
                    badgeFill = retro.accent,
                    iconTint = onFillInk(retro.accent),
                    background = retro.soft(retro.accent, light = 0.46f, dark = 0.26f),
                )

                Spacer(Modifier.height(18.dp))
                PixelRule(color = retro.divider)
                Spacer(Modifier.height(14.dp))

                OnboardingPrimaryButton(
                    label = stringResource(R.string.btn_grant_permission),
                    onClick = onGrantNotifications,
                )
                Spacer(Modifier.height(10.dp))
                OnboardingSecondaryButton(
                    label = stringResource(R.string.onboarding_notif_skip),
                    onClick = onSkipNotifications,
                )
            }
        },
    )
}

// -- Page 2: Display over other apps ---------------------------------------

@Composable
private fun CapturePage(onOpenOverlaySettings: () -> Unit, onSkipCapture: () -> Unit) {
    val retro = LocalRetroStyle.current
    val appName = stringResource(R.string.app_name)
    val enableTitle = stringResource(
        R.string.onboarding_a11y_enable_title,
        stringResource(R.string.onboarding_a11y_title),
    )
    RetroWindow(
        titleBarColor = retro.titleOrange,
        modifier = Modifier.fillMaxWidth(),
        shadow = 4.dp,
        corner = 16.dp,
        titleBar = {
            TitleBadge(R.drawable.ic_float_landscape_2, retro.titleOrange)
            Spacer(Modifier.width(9.dp))
            WindowTitleText(stringResource(R.string.onboarding_a11y_title))
            Spacer(Modifier.width(8.dp))
            WindowControls(color = retro.titleInk.copy(alpha = 0.85f))
        },
        content = {
            Column(
                Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 14.dp, vertical = 14.dp),
            ) {
                Text(
                    enableTitle,
                    color = retro.text,
                    fontSize = 20.sp,
                    fontWeight = FontWeight.Black,
                    lineHeight = 25.sp,
                )
                Spacer(Modifier.height(8.dp))
                Text(
                    highlightedText(
                        text = stringResource(R.string.onboarding_a11y_intro),
                        needle = appName,
                        base = retro.textMuted,
                        highlight = onboardingHighlightInk(retro),
                    ),
                    fontSize = 14.sp,
                    lineHeight = 20.sp,
                )
                Spacer(Modifier.height(16.dp))

                OnboardingRowCard(
                    iconRes = R.drawable.ic_translate,
                    title = stringResource(R.string.onboarding_a11y_row_translate_title),
                    subtitle = stringResource(R.string.onboarding_a11y_row_translate_sub),
                    badgeFill = retro.titleTeal,
                    iconTint = retro.titleInk,
                    background = retro.panelSoft,
                )
                Spacer(Modifier.height(10.dp))
                OnboardingRowCard(
                    iconRes = R.drawable.ic_float_landscape_2,
                    title = stringResource(R.string.onboarding_a11y_row_menu_title),
                    subtitle = highlightedText(
                        text = stringResource(R.string.onboarding_a11y_row_menu_sub),
                        needle = appName,
                        base = retro.textMuted,
                        highlight = onboardingHighlightInk(retro),
                    ),
                    badgeFill = retro.titleOrange,
                    iconTint = retro.titleInk,
                    background = retro.panelSoft,
                )
                Spacer(Modifier.height(10.dp))
                OnboardingRowCard(
                    iconRes = R.drawable.ic_dictionary,
                    title = stringResource(R.string.onboarding_a11y_row_lookup_title),
                    subtitle = stringResource(R.string.onboarding_a11y_row_lookup_sub),
                    badgeFill = retro.titlePink,
                    iconTint = retro.titleInk,
                    background = retro.panelSoft,
                )

                Spacer(Modifier.height(16.dp))
                Box(
                    Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(10.dp))
                        .background(retro.panelInset)
                        .border(1.5.dp, retro.ink, RoundedCornerShape(10.dp))
                        .padding(horizontal = 12.dp, vertical = 10.dp),
                    contentAlignment = Alignment.Center,
                ) {
                    Text(
                        highlightedText(
                            text = stringResource(R.string.onboarding_a11y_hint),
                            needle = appName,
                            base = retro.textMuted,
                            highlight = onboardingHighlightInk(retro),
                        ),
                        fontSize = 13.sp,
                        lineHeight = 18.sp,
                        fontWeight = FontWeight.SemiBold,
                        textAlign = TextAlign.Center,
                    )
                }
                Spacer(Modifier.height(16.dp))

                OnboardingPrimaryButton(
                    label = stringResource(R.string.btn_open_overlay_settings),
                    onClick = onOpenOverlaySettings,
                    trailingIconRes = R.drawable.ic_arrow_forward,
                )
                Spacer(Modifier.height(10.dp))
                OnboardingSecondaryButton(
                    label = stringResource(R.string.onboarding_capture_skip),
                    onClick = onSkipCapture,
                )
            }
        },
    )
}

// -- Building blocks -------------------------------------------------------

@Composable
private fun OnboardingRowCard(
    @DrawableRes iconRes: Int,
    title: String,
    subtitle: AnnotatedString,
    badgeFill: Color,
    iconTint: Color,
    background: Color,
) {
    val retro = LocalRetroStyle.current
    Row(
        Modifier
            .fillMaxWidth()
            .retroHardCase(retro.hardShadow, 12.dp, 2.dp)
            .clip(RoundedCornerShape(12.dp))
            .background(background)
            .border(2.dp, retro.ink, RoundedCornerShape(12.dp))
            .padding(horizontal = 12.dp, vertical = 11.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(
            Modifier
                .size(36.dp)
                .clip(RoundedCornerShape(10.dp))
                .background(badgeFill)
                .border(2.dp, retro.ink, RoundedCornerShape(10.dp)),
            contentAlignment = Alignment.Center,
        ) {
            Icon(
                painterResource(iconRes),
                contentDescription = null,
                tint = iconTint,
                modifier = Modifier.size(19.dp),
            )
        }
        Spacer(Modifier.width(12.dp))
        Column(Modifier.weight(1f)) {
            Text(
                title,
                color = retro.text,
                fontSize = 15.sp,
                fontWeight = FontWeight.Bold,
                lineHeight = 19.sp,
            )
            Spacer(Modifier.height(2.dp))
            Text(
                subtitle,
                color = retro.textMuted,
                fontSize = 12.5.sp,
                lineHeight = 17.sp,
            )
        }
    }
}

@Composable
private fun OnboardingRowCard(
    @DrawableRes iconRes: Int,
    title: String,
    subtitle: String,
    badgeFill: Color,
    iconTint: Color,
    background: Color,
) {
    OnboardingRowCard(
        iconRes = iconRes,
        title = title,
        subtitle = AnnotatedString(subtitle),
        badgeFill = badgeFill,
        iconTint = iconTint,
        background = background,
    )
}

@Composable
private fun OnboardingPrimaryButton(
    label: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    loading: Boolean = false,
    @DrawableRes trailingIconRes: Int? = null,
) {
    val retro = LocalRetroStyle.current
    val onAccent = onFillInk(retro.accent)
    RetroButton(
        onClick = onClick,
        enabled = !loading,
        fill = retro.accent,
        modifier = modifier
            .fillMaxWidth()
            .heightIn(min = 54.dp)
            .alpha(if (loading) 0.82f else 1f),
        elevation = 3.dp,
        corner = 12.dp,
    ) {
        if (loading) {
            CircularProgressIndicator(
                color = onAccent,
                strokeWidth = 2.5.dp,
                modifier = Modifier.size(18.dp),
            )
            Spacer(Modifier.width(10.dp))
        }
        Text(
            label,
            color = onAccent,
            fontSize = 16.sp,
            fontWeight = FontWeight.ExtraBold,
            letterSpacing = 0.2.sp,
            textAlign = TextAlign.Center,
            modifier = Modifier.padding(vertical = 13.dp),
        )
        if (trailingIconRes != null) {
            Spacer(Modifier.width(8.dp))
            Icon(
                painterResource(trailingIconRes),
                contentDescription = null,
                tint = onAccent,
                modifier = Modifier.size(18.dp),
            )
        }
    }
}

@Composable
private fun OnboardingSecondaryButton(
    label: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val retro = LocalRetroStyle.current
    RetroButton(
        onClick = onClick,
        fill = retro.panelSoft,
        modifier = modifier
            .fillMaxWidth()
            .heightIn(min = 48.dp),
        elevation = 2.dp,
        corner = 12.dp,
    ) {
        Text(
            label,
            color = retro.text,
            fontSize = 14.sp,
            fontWeight = FontWeight.Bold,
            textAlign = TextAlign.Center,
            lineHeight = 18.sp,
            modifier = Modifier.padding(vertical = 12.dp),
        )
    }
}

/** Accent used to emphasise words inside body copy. [RetroStyle.accentInk]
 *  is near-white for text sitting on filled accent buttons, so it vanishes on
 *  light panels; this darkens the accent toward ink on light themes instead. */
private fun onboardingHighlightInk(retro: RetroStyle): Color = retro.panelAccent

/**
 * Plain-text resource with every occurrence of [needle] recoloured and made
 * bold. Used for the app name highlight in strings such as "Look for Huabi
 * Lens" and "Welcome to Huabi Lens!", whose markup has already been flattened
 * by Resources.getString in Compose's stringResource.
 */
private fun highlightedText(
    text: String,
    needle: String,
    base: Color,
    highlight: Color,
    highlightWeight: FontWeight = FontWeight.Bold,
): AnnotatedString = buildAnnotatedString {
    if (needle.isEmpty()) {
        withStyle(SpanStyle(color = base)) { append(text) }
        return@buildAnnotatedString
    }
    var start = 0
    while (true) {
        val index = text.indexOf(needle, start)
        if (index < 0) {
            if (start < text.length) {
                withStyle(SpanStyle(color = base)) { append(text.substring(start)) }
            }
            break
        }
        if (index > start) {
            withStyle(SpanStyle(color = base)) { append(text.substring(start, index)) }
        }
        withStyle(SpanStyle(color = highlight, fontWeight = highlightWeight)) {
            append(needle)
        }
        start = index + needle.length
    }
}
