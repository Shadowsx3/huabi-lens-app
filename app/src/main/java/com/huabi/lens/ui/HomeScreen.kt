package com.huabi.lens.ui

import androidx.activity.compose.BackHandler
import androidx.annotation.DrawableRes
import androidx.annotation.StringRes
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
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
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.InlineTextContent
import androidx.compose.foundation.text.appendInlineContent
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.Typography
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.Placeholder
import androidx.compose.ui.text.PlaceholderVerticalAlign
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.huabi.lens.BuildConfig
import com.huabi.lens.Prefs
import com.huabi.lens.language.SourceLangId
import com.huabi.lens.R
import com.huabi.lens.isEffectivelyDark
import com.huabi.lens.themeColor
import com.huabi.lens.ui.retro.LocalRetroStyle
import com.huabi.lens.ui.retro.panelAccent
import com.huabi.lens.ui.retro.PixelRule
import com.huabi.lens.ui.retro.RetroButton
import com.huabi.lens.ui.retro.RetroLed
import com.huabi.lens.ui.retro.RetroToggle
import com.huabi.lens.ui.retro.RetroWallpaper
import com.huabi.lens.ui.retro.RetroWindow
import com.huabi.lens.ui.retro.WindowControls
import com.huabi.lens.ui.retro.onFillInk
import com.huabi.lens.ui.retro.retroHardCase
import com.huabi.lens.ui.retro.retroScanlines
import com.huabi.lens.ui.retro.retroStyleFor

/** Theme colours resolved from the Activity's `pt_*` attributes, mirrored into
 *  Compose so the Compose home tracks the user's appearance/accent settings. */
private data class HomePalette(
    val bg: Color,
    val surface: Color,
    val card: Color,
    val elevated: Color,
    val divider: Color,
    val outline: Color,
    val text: Color,
    val textMuted: Color,
    val textHint: Color,
    val accent: Color,
    val accentTint: Color,
    val accentOn: Color,
    val warning: Color,
    val danger: Color,
    val dark: Boolean,
)

private val LocalHomePalette = staticCompositionLocalOf<HomePalette> {
    error("HuabiHomeTheme not provided")
}

private fun paletteOf(ctx: android.content.Context): HomePalette = HomePalette(
    bg = Color(ctx.themeColor(R.attr.ptBg)),
    surface = Color(ctx.themeColor(R.attr.ptSurface)),
    card = Color(ctx.themeColor(R.attr.ptCard)),
    elevated = Color(ctx.themeColor(R.attr.ptElevated)),
    divider = Color(ctx.themeColor(R.attr.ptDivider)),
    outline = Color(ctx.themeColor(R.attr.ptOutline)),
    text = Color(ctx.themeColor(R.attr.ptText)),
    textMuted = Color(ctx.themeColor(R.attr.ptTextMuted)),
    textHint = Color(ctx.themeColor(R.attr.ptTextHint)),
    accent = Color(ctx.themeColor(R.attr.ptAccent)),
    accentTint = Color(ctx.themeColor(R.attr.ptAccentTint)),
    accentOn = Color(ctx.themeColor(R.attr.ptAccentOn)),
    warning = Color(ctx.themeColor(R.attr.ptWarning)),
    danger = Color(ctx.themeColor(R.attr.ptDanger)),
    dark = isEffectivelyDark(ctx),
)

/** Material 3 typography with every text style on the bundled friendly
 *  round family, so all Compose screens inherit the same face. */
private fun huabiTypography(family: androidx.compose.ui.text.font.FontFamily): Typography {
    val base = Typography()
    return base.copy(
        displayLarge = base.displayLarge.copy(fontFamily = family),
        displayMedium = base.displayMedium.copy(fontFamily = family),
        displaySmall = base.displaySmall.copy(fontFamily = family),
        headlineLarge = base.headlineLarge.copy(fontFamily = family),
        headlineMedium = base.headlineMedium.copy(fontFamily = family),
        headlineSmall = base.headlineSmall.copy(fontFamily = family),
        titleLarge = base.titleLarge.copy(fontFamily = family),
        titleMedium = base.titleMedium.copy(fontFamily = family),
        titleSmall = base.titleSmall.copy(fontFamily = family),
        bodyLarge = base.bodyLarge.copy(fontFamily = family),
        bodyMedium = base.bodyMedium.copy(fontFamily = family),
        bodySmall = base.bodySmall.copy(fontFamily = family),
        labelLarge = base.labelLarge.copy(fontFamily = family),
        labelMedium = base.labelMedium.copy(fontFamily = family),
        labelSmall = base.labelSmall.copy(fontFamily = family),
    )
}

@Composable
fun HuabiHomeTheme(content: @Composable () -> Unit) {
    val ctx = LocalContext.current
    val palette = remember(ctx) { paletteOf(ctx) }
    val scheme = remember(palette) {
        if (palette.dark) {
            darkColorScheme(
                primary = palette.accent,
                onPrimary = palette.accentOn,
                background = palette.bg,
                onBackground = palette.text,
                surface = palette.card,
                onSurface = palette.text,
                onSurfaceVariant = palette.textMuted,
                outline = palette.outline,
                error = palette.danger,
                onError = palette.bg,
                secondaryContainer = palette.accentTint,
                onSecondaryContainer = palette.text,
            )
        } else {
            lightColorScheme(
                primary = palette.accent,
                onPrimary = palette.accentOn,
                background = palette.bg,
                onBackground = palette.text,
                surface = palette.card,
                onSurface = palette.text,
                onSurfaceVariant = palette.textMuted,
                outline = palette.outline,
                error = palette.danger,
                onError = Color.White,
                secondaryContainer = palette.accentTint,
                onSecondaryContainer = palette.text,
            )
        }
    }
    val retro = remember(palette) {
        retroStyleFor(
            dark = palette.dark,
            accent = palette.accent,
            warning = palette.warning,
            danger = palette.danger,
        )
    }
    val fontFamily = HuabiFonts.forCurrentLocale()
    val typography = remember(fontFamily) { huabiTypography(fontFamily) }
    CompositionLocalProvider(
        LocalHomePalette provides palette,
        LocalRetroStyle provides retro,
    ) {
        MaterialTheme(colorScheme = scheme, typography = typography, content = content)
    }
}

private data class SummaryPiece(@DrawableRes val iconRes: Int? = null, val text: String)

private data class HubModel(
    val key: String,
    @DrawableRes val iconRes: Int,
    val title: String,
    val summary: List<SummaryPiece> = emptyList(),
    val warning: Boolean = false,
    val disabled: Boolean = false,
    val isLast: Boolean = false,
    val onClick: (() -> Unit)? = null,
)

@Composable
fun HuabiHomeScreen(
    uiState: RootSettingsViewModel.UiState,
    home: HomeController.HomeUi,
    controller: HomeController,
) {
    val ctx = LocalContext.current
    val retro = LocalRetroStyle.current
    val scroll = rememberScrollState()
    val prefs = remember(ctx) { Prefs(ctx) }
    var tourStep by rememberSaveable { mutableIntStateOf(-1) }
    var inviteVisible by rememberSaveable { mutableStateOf(!prefs.homeTourDone) }
    var helpVisible by rememberSaveable { mutableStateOf(false) }
    val startTour: () -> Unit = {
        inviteVisible = false
        tourStep = 0
    }
    val closeTour: () -> Unit = {
        tourStep = -1
        inviteVisible = false
        prefs.homeTourDone = true
    }

    Box(
        Modifier
            .fillMaxSize()
            .background(retro.wallpaperBottom),
    ) {
        RetroWallpaper(Modifier.matchParentSize())
        Column(Modifier.fillMaxSize()) {
            HomeTopBar(home.capture, controller)
            Column(
                Modifier
                    .weight(1f)
                    .verticalScroll(scroll)
                    .padding(horizontal = 14.dp),
            ) {
                Spacer(Modifier.height(12.dp))
                Box(Modifier.homeTourAnchor("home.language")) {
                    LanguagePair(uiState, controller)
                }
                Spacer(Modifier.height(14.dp))
                if (home.language.stalePacks.isNotEmpty()) {
                    WarningCard(
                        title = ctx.getString(R.string.lang_section_update_packs_title),
                        subtitle = home.language.updatePacksSubtitle,
                        onClick = controller::openUpdatePacks,
                    )
                    Spacer(Modifier.height(10.dp))
                }
                if (home.language.dictionaryNeeded) {
                    WarningCard(
                        title = ctx.getString(R.string.lang_section_dictionary_missing_title),
                        subtitle = home.language.dictionarySubtitle,
                        onClick = controller::openLanguageSource,
                    )
                    Spacer(Modifier.height(10.dp))
                }
                if (home.language.offlineNeeded) {
                    WarningCard(
                        title = ctx.getString(R.string.lang_section_offline_models_title),
                        subtitle = home.language.offlineSubtitle,
                        onClick = controller::openDownloadOffline,
                    )
                    Spacer(Modifier.height(10.dp))
                }
                // Books and the GBA/OCR desk are the two things people reach
                // for first, so they sit at the top of the scroll; the capture
                // hero follows instead of pushing them under the fold.
                Box(Modifier.homeTourAnchor("home.reading")) {
                    SectionWindow(
                        title = ctx.getString(R.string.home_reading_section),
                        titleBarColor = retro.titleBerry,
                        iconRes = R.drawable.ic_description,
                        cells = buildReadingCells(ctx, onHelp = { helpVisible = true }),
                    )
                }
                Spacer(Modifier.height(18.dp))

                Box(Modifier.homeTourAnchor("home.play")) {
                    SectionWindow(
                        title = ctx.getString(R.string.home_play_section),
                        titleBarColor = retro.titleTeal,
                        iconRes = R.drawable.ic_game_controller,
                        cells = buildPlayCells(ctx, home, controller),
                    )
                }
                Spacer(Modifier.height(24.dp))

                Box(Modifier.homeTourAnchor("home.capture")) {
                    CaptureHeroCard(home.capture, controller)
                }
                Spacer(Modifier.height(18.dp))

                if (inviteVisible) {
                    HomeTourInviteCard(
                        onStart = startTour,
                        onDismiss = {
                            inviteVisible = false
                            prefs.homeTourDone = true
                        },
                    )
                    Spacer(Modifier.height(18.dp))
                }

                Box(Modifier.homeTourAnchor("home.configure")) {
                    SectionWindow(
                        title = ctx.getString(R.string.settings_header_configure),
                        titleBarColor = retro.titlePink,
                        iconRes = R.drawable.ic_settings,
                        cells = buildConfigureCells(ctx, uiState, controller),
                    )
                }
                Spacer(Modifier.height(22.dp))

                Box(Modifier.homeTourAnchor("home.learning")) {
                    SectionWindow(
                        title = ctx.getString(R.string.settings_header_learning),
                        titleBarColor = retro.titleTeal,
                        iconRes = R.drawable.ic_card_stack,
                        cells = buildLearningCells(ctx, uiState, home, controller),
                    )
                }
                Spacer(Modifier.height(22.dp))

                Box(Modifier.homeTourAnchor("home.tools")) {
                    SectionWindow(
                        title = ctx.getString(R.string.settings_header_tools),
                        titleBarColor = retro.titleOrange,
                        iconRes = R.drawable.ic_dictionary,
                        cells = buildToolsCells(ctx, home, controller),
                    )
                }
                Spacer(Modifier.height(22.dp))

                Box(Modifier.homeTourAnchor("home.support")) {
                    SectionWindow(
                        title = ctx.getString(R.string.settings_header_support),
                        titleBarColor = retro.titleYellow,
                        iconRes = R.drawable.ic_volunteer_activism,
                        cells = buildSupportCells(ctx, controller, startTour),
                    )
                }

                if (BuildConfig.DEBUG) {
                    Spacer(Modifier.height(22.dp))
                    DebugCard(home.debug, controller)
                }
                Spacer(Modifier.height(34.dp))
            }
        }
        if (tourStep >= 0) {
            HomeTourOverlay(
                stepIndex = tourStep,
                onNext = {
                    if (tourStep < HOME_TOUR_STEPS.lastIndex) tourStep++ else closeTour()
                },
                onBack = {
                    if (tourStep > 0) tourStep-- else closeTour()
                },
                onClose = closeTour,
                modifier = Modifier.matchParentSize(),
            )
        }
        if (helpVisible) {
            BackHandler { helpVisible = false }
            HomeHelpOverlay(
                onOpenReader = {
                    helpVisible = false
                    ctx.startActivity(
                        android.content.Intent(
                            ctx,
                            com.huabi.lens.ui.reader.ReaderActivity::class.java,
                        ),
                    )
                },
                onDismiss = { helpVisible = false },
                modifier = Modifier.matchParentSize(),
            )
        }
    }
}



// -- Top bar, language pair, warnings, badges ------------------------------

@Composable
private fun HomeTopBar(capture: HomeController.CaptureUi, controller: HomeController) {
    val retro = LocalRetroStyle.current
    val ctx = LocalContext.current
    val on = capture.active || capture.consentHeld
    Column(Modifier.fillMaxWidth()) {
        Column(
            Modifier
                .padding(horizontal = 14.dp, vertical = 10.dp)
                .fillMaxWidth()
                .retroHardCase(retro.hardShadow, 16.dp, 3.dp)
                .clip(RoundedCornerShape(16.dp))
                .background(retro.panel)
                .border(2.dp, retro.ink, RoundedCornerShape(16.dp)),
        ) {
            Row(
                Modifier
                    .fillMaxWidth()
                    .background(retro.titleTeal)
                    .retroScanlines(retro.scanline)
                    .padding(horizontal = 10.dp, vertical = 6.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Box(
                    Modifier
                        .size(22.dp)
                        .clip(RoundedCornerShape(7.dp))
                        .background(retro.panel)
                        .border(1.5.dp, retro.ink, RoundedCornerShape(7.dp)),
                    contentAlignment = Alignment.Center,
                ) {
                    Icon(
                        painterResource(R.drawable.ic_translate),
                        contentDescription = null,
                        tint = retro.text,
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
                    modifier = Modifier.weight(1f),
                )
                WindowControls(color = retro.titleInk.copy(alpha = 0.85f))
            }
            Row(
                Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 12.dp, vertical = 10.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Column(Modifier.weight(1f)) {
                    Text(
                        stringResource(R.string.app_name),
                        color = retro.text,
                        fontSize = 22.sp,
                        fontWeight = FontWeight.Black,
                        lineHeight = 26.sp,
                    )
                    Spacer(Modifier.height(2.dp))
                    Text(
                        ctx.getString(R.string.home_tagline),
                        color = retro.textMuted,
                        fontSize = 12.sp,
                        fontWeight = FontWeight.SemiBold,
                        letterSpacing = 1.2.sp,
                    )
                }
                Spacer(Modifier.width(8.dp))
                Row(
                    Modifier
                        .heightIn(min = 48.dp)
                        .clip(RoundedCornerShape(999.dp))
                        .background(if (on) retro.panelSoft else retro.panelInset)
                        .border(2.dp, retro.ink, RoundedCornerShape(999.dp))
                        .toggleable(
                            value = on,
                            role = Role.Switch,
                            onValueChange = { controller.onCaptureToggle() },
                        )
                        .padding(horizontal = 10.dp, vertical = 7.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    RetroLed(active = on)
                    Spacer(Modifier.width(6.dp))
                    Text(
                        ctx.getString(
                            if (on) R.string.capture_lifecycle_state_on else R.string.capture_lifecycle_state_off,
                        ).uppercase(),
                        color = if (on) retro.text else retro.textMuted,
                        fontSize = 12.sp,
                        fontWeight = FontWeight.ExtraBold,
                        letterSpacing = 0.8.sp,
                    )
                }
            }
        }
    }
}

@Composable
private fun LanguagePair(uiState: RootSettingsViewModel.UiState, controller: HomeController) {
    val retro = LocalRetroStyle.current
    Row(verticalAlignment = Alignment.CenterVertically) {
        LanguagePill(
            modifier = Modifier.weight(1f),
            label = stringResource(R.string.section_original),
            value = uiState.sourceName,
            titleTint = retro.titlePink,
            onClick = controller::openLanguageSource,
        )
        Box(
            Modifier
                .padding(horizontal = 5.dp)
                .retroHardCase(retro.hardShadow, 10.dp, 2.dp)
                .size(32.dp)
                .clip(RoundedCornerShape(10.dp))
                .background(retro.accent)
                .border(2.dp, retro.ink, RoundedCornerShape(10.dp)),
            contentAlignment = Alignment.Center,
        ) {
            Icon(
                painterResource(R.drawable.ic_arrow_forward),
                contentDescription = null,
                tint = onFillInk(retro.accent),
                modifier = Modifier.size(18.dp),
            )
        }
        LanguagePill(
            modifier = Modifier.weight(1f),
            label = stringResource(R.string.section_translation),
            value = uiState.targetName,
            titleTint = retro.titleTeal,
            onClick = controller::openLanguageTarget,
        )
    }
}

@Composable
private fun LanguagePill(
    modifier: Modifier = Modifier,
    label: String,
    value: String,
    titleTint: Color,
    onClick: () -> Unit,
) {
    val retro = LocalRetroStyle.current
    RetroWindow(
        titleBarColor = titleTint,
        modifier = modifier.clickable(role = Role.Button, onClick = onClick),
        shadow = 3.dp,
        corner = 14.dp,
        titleBar = {
            Text(
                label.uppercase(),
                color = retro.titleInk,
                fontSize = 10.sp,
                fontWeight = FontWeight.ExtraBold,
                letterSpacing = 0.9.sp,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f),
            )
            // No decorative window controls on the narrow language pills: they
            // squeezed long labels (TRANSLATION / TRADUCCIÓN) into the boxes.
        },
        content = {
            Row(
                Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 10.dp, vertical = 9.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    value,
                    color = retro.text,
                    fontSize = 14.sp,
                    fontWeight = FontWeight.ExtraBold,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f),
                )
                Spacer(Modifier.width(6.dp))
                ChevronBadge(tint = retro.text, fill = retro.panelSoft, size = 24.dp)
            }
        },
    )
}

@Composable
private fun WarningCard(
    title: String,
    subtitle: String,
    onClick: () -> Unit,
) {
    val retro = LocalRetroStyle.current
    Row(
        Modifier
            .fillMaxWidth()
            .retroHardCase(retro.hardShadow, 14.dp, 3.dp)
            .clip(RoundedCornerShape(14.dp))
            .background(retro.panel)
            .border(2.dp, retro.ink, RoundedCornerShape(14.dp))
            .clickable(role = Role.Button, onClick = onClick)
            .padding(horizontal = 12.dp, vertical = 11.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(
            Modifier
                .size(34.dp)
                .clip(RoundedCornerShape(9.dp))
                .background(retro.titleYellow)
                .border(2.dp, retro.ink, RoundedCornerShape(9.dp)),
            contentAlignment = Alignment.Center,
        ) {
            Icon(
                painterResource(R.drawable.ic_ai_info),
                contentDescription = null,
                tint = retro.titleInk,
                modifier = Modifier.size(19.dp),
            )
        }
        Spacer(Modifier.width(11.dp))
        Column(Modifier.weight(1f)) {
            Text(
                title,
                color = retro.text,
                fontSize = 14.sp,
                fontWeight = FontWeight.ExtraBold,
                lineHeight = 19.sp,
            )
            if (subtitle.isNotBlank()) {
                Spacer(Modifier.height(2.dp))
                Text(
                    subtitle,
                    color = retro.textMuted,
                    fontSize = 12.sp,
                    lineHeight = 17.sp,
                )
            }
        }
        Spacer(Modifier.width(8.dp))
        ChevronBadge(tint = retro.text, fill = retro.panelSoft, size = 26.dp)
    }
}

@Composable
private fun TitleBadge(@DrawableRes iconRes: Int, tint: Color) {
    val retro = LocalRetroStyle.current
    Box(
        Modifier
            .size(26.dp)
            .clip(RoundedCornerShape(8.dp))
            .background(tint)
            .border(1.5.dp, retro.ink, RoundedCornerShape(8.dp)),
        contentAlignment = Alignment.Center,
    ) {
        Icon(
            painterResource(iconRes),
            contentDescription = null,
            tint = onFillInk(tint),
            modifier = Modifier.size(15.dp),
        )
    }
}

@Composable
private fun ChevronBadge(
    tint: Color,
    fill: Color,
    size: Dp = 26.dp,
) {
    val retro = LocalRetroStyle.current
    Box(
        Modifier
            .size(size)
            .clip(RoundedCornerShape(8.dp))
            .background(fill)
            .border(1.5.dp, retro.ink, RoundedCornerShape(8.dp)),
        contentAlignment = Alignment.Center,
    ) {
        Icon(
            painterResource(R.drawable.ic_chevron_right),
            contentDescription = null,
            tint = tint,
            modifier = Modifier.size(size * 0.6f),
        )
    }
}


// -- Capture hero card -----------------------------------------------------

@Composable
private fun CaptureHeroCard(capture: HomeController.CaptureUi, controller: HomeController) {
    val retro = LocalRetroStyle.current
    val ctx = LocalContext.current
    val heroTitleInk = onFillInk(retro.accent)
    RetroWindow(
        titleBarColor = retro.accent,
        modifier = Modifier.fillMaxWidth(),
        shadow = 4.dp,
        corner = 18.dp,
        titleBar = {
            TitleBadge(iconRes = R.drawable.ic_capture, tint = retro.accent)
            Spacer(Modifier.width(9.dp))
            Text(
                stringResource(R.string.home_capture_title),
                color = heroTitleInk,
                fontSize = 15.sp,
                fontWeight = FontWeight.ExtraBold,
                letterSpacing = 0.2.sp,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f),
            )
            Spacer(Modifier.width(8.dp))
            WindowControls(color = heroTitleInk.copy(alpha = 0.85f))
        },
        content = {
            Column(
                Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 14.dp, vertical = 14.dp),
            ) {
                if (capture.showPower) {
                    PowerRow(capture, controller)
                    Spacer(Modifier.height(12.dp))
                    if (capture.active) {
                        RetroButton(
                            onClick = controller::onCaptureToggle,
                            fill = retro.panelSoft,
                            modifier = Modifier
                                .fillMaxWidth()
                                .height(52.dp),
                        ) {
                            Text(
                                stringResource(R.string.capture_lifecycle_stop),
                                color = retro.text,
                                fontSize = 15.sp,
                                fontWeight = FontWeight.ExtraBold,
                            )
                        }
                    } else {
                        val onAccent = onFillInk(retro.accent)
                        RetroButton(
                            onClick = controller::onCaptureToggle,
                            fill = retro.accent,
                            modifier = Modifier
                                .fillMaxWidth()
                                .height(52.dp),
                        ) {
                            Icon(
                                painterResource(R.drawable.ic_mode_off_on),
                                contentDescription = null,
                                tint = onAccent,
                                modifier = Modifier.size(20.dp),
                            )
                            Spacer(Modifier.width(8.dp))
                            Text(
                                stringResource(R.string.capture_lifecycle_start),
                                color = onAccent,
                                fontSize = 15.sp,
                                fontWeight = FontWeight.ExtraBold,
                            )
                        }
                    }
                } else {
                    GameControlsRow(capture, controller)
                }

                if (capture.audioVisible) {
                    Spacer(Modifier.height(12.dp))
                    PixelRule(color = retro.divider)
                    Spacer(Modifier.height(10.dp))
                    AudioRow(capture, controller)
                }

                Spacer(Modifier.height(12.dp))
                PixelRule(color = retro.divider)
                Spacer(Modifier.height(12.dp))
                FloatingIconFooter(capture, controller, ctx)
            }
        },
    )
}

@Composable
private fun PowerRow(capture: HomeController.CaptureUi, controller: HomeController) {
    val retro = LocalRetroStyle.current
    val ctx = LocalContext.current
    val subtitleRes = when {
        capture.consentHeld -> R.string.capture_lifecycle_on_subtitle
        capture.active -> R.string.capture_lifecycle_standby_subtitle
        else -> R.string.capture_lifecycle_off_subtitle
    }
    Row(
        Modifier
            .homeTourAnchor("home.power")
            .fillMaxWidth()
            .clip(RoundedCornerShape(12.dp))
            .toggleable(
                value = capture.active,
                role = Role.Switch,
                onValueChange = { controller.onCaptureToggle() },
            )
            .padding(vertical = 2.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(
            Modifier
                .size(48.dp)
                .clip(RoundedCornerShape(12.dp))
                .background(
                    if (capture.active) lerp(retro.panel, retro.accent, 0.34f) else retro.panelSoft,
                )
                .border(2.dp, retro.ink, RoundedCornerShape(12.dp)),
            contentAlignment = Alignment.Center,
        ) {
            Icon(
                painterResource(R.drawable.ic_mode_off_on),
                contentDescription = null,
                tint = if (capture.active) retro.panelAccent else retro.textMuted,
                modifier = Modifier.size(25.dp),
            )
        }
        Spacer(Modifier.width(12.dp))
        Column(Modifier.weight(1f)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                RetroLed(active = capture.active)
                Spacer(Modifier.width(6.dp))
                Text(
                    stringResource(
                        if (capture.active) R.string.capture_lifecycle_state_on
                        else R.string.capture_lifecycle_state_off,
                    ).uppercase(),
                    color = if (capture.active) retro.panelAccent else retro.textMuted,
                    fontSize = 11.sp,
                    fontWeight = FontWeight.ExtraBold,
                    letterSpacing = 1.2.sp,
                )
            }
            Spacer(Modifier.height(3.dp))
            Text(
                ctx.getString(subtitleRes),
                color = retro.text,
                fontSize = 14.sp,
                fontWeight = FontWeight.SemiBold,
                lineHeight = 19.sp,
            )
        }
        Spacer(Modifier.width(8.dp))
        RetroToggle(checked = capture.active)
    }
}

@Composable
private fun GameControlsRow(capture: HomeController.CaptureUi, controller: HomeController) {
    val retro = LocalRetroStyle.current
    Row(
        Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(12.dp))
            .toggleable(
                value = capture.showOverlayIcon,
                role = Role.Switch,
                onValueChange = { controller.onGameControlsToggle() },
            )
            .padding(vertical = 2.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(
            Modifier
                .size(48.dp)
                .clip(RoundedCornerShape(12.dp))
                .background(retro.soft(retro.titleOrange, light = 0.55f, dark = 0.3f))
                .border(2.dp, retro.ink, RoundedCornerShape(12.dp)),
            contentAlignment = Alignment.Center,
        ) {
            Icon(
                painterResource(R.drawable.ic_capture),
                contentDescription = null,
                tint = retro.onSoft(retro.titleOrange),
                modifier = Modifier.size(24.dp),
            )
        }
        Spacer(Modifier.width(12.dp))
        Text(
            stringResource(R.string.game_screen_controls_title),
            color = retro.text,
            fontSize = 15.sp,
            fontWeight = FontWeight.SemiBold,
            lineHeight = 20.sp,
            modifier = Modifier.weight(1f),
        )
        Spacer(Modifier.width(8.dp))
        RetroToggle(checked = capture.showOverlayIcon)
    }
}

@Composable
private fun AudioRow(capture: HomeController.CaptureUi, controller: HomeController) {
    val retro = LocalRetroStyle.current
    val recording = capture.audioState == HomeController.AudioRowState.RECORDING
    val failed = capture.audioState == HomeController.AudioRowState.FAILED
    val titleRes = when (capture.audioState) {
        HomeController.AudioRowState.DARK -> R.string.audio_recording_row_start
        HomeController.AudioRowState.RECORDING -> R.string.audio_recording_row_active
        HomeController.AudioRowState.FAILED -> R.string.audio_recording_row_failed
    }
    val iconTint = when {
        failed -> retro.dangerInk
        recording -> retro.panelAccent
        else -> retro.textMuted
    }
    val badgeFill = when {
        failed -> lerp(retro.panel, retro.danger, if (retro.dark) 0.28f else 0.16f)
        recording -> retro.soft(retro.titlePink, light = 0.55f, dark = 0.3f)
        else -> retro.panel
    }
    Row(
        Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(12.dp))
            .background(retro.panelSoft)
            .border(2.dp, retro.ink, RoundedCornerShape(12.dp))
            .clickable(role = Role.Button, onClick = controller::onAudioRowClick)
            .padding(horizontal = 10.dp, vertical = 9.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(
            Modifier
                .size(36.dp)
                .clip(RoundedCornerShape(9.dp))
                .background(badgeFill)
                .border(2.dp, retro.ink, RoundedCornerShape(9.dp)),
            contentAlignment = Alignment.Center,
        ) {
            Icon(
                painterResource(R.drawable.ic_record_circle),
                contentDescription = null,
                tint = iconTint,
                modifier = Modifier.size(19.dp),
            )
        }
        Spacer(Modifier.width(10.dp))
        Text(
            stringResource(titleRes),
            color = retro.text,
            fontSize = 14.sp,
            fontWeight = FontWeight.SemiBold,
            modifier = Modifier.weight(1f),
        )
        Spacer(Modifier.width(8.dp))
        ChevronBadge(tint = retro.ink, fill = retro.panel, size = 26.dp)
    }
}

@Composable
private fun FloatingIconFooter(
    capture: HomeController.CaptureUi,
    controller: HomeController,
    ctx: android.content.Context,
) {
    val retro = LocalRetroStyle.current
    val titleColor = if (capture.iconLit) retro.textMuted else retro.textHint
    val baseColor = if (capture.iconLit) retro.text else retro.textHint
    val verbColor = if (capture.iconLit) retro.panelAccent else retro.textHint
    Column(
        Modifier
            .homeTourAnchor("home.gestures")
            .fillMaxWidth()
            .clip(RoundedCornerShape(12.dp))
            .background(retro.panelSoft)
            .border(2.dp, retro.ink, RoundedCornerShape(12.dp))
            .clickable(
                role = Role.Button,
                onClickLabel = ctx.getString(R.string.home_gesture_change_action),
                onClick = controller::openIconGestures,
            )
            .padding(horizontal = 11.dp, vertical = 10.dp),
    ) {
        Row(
            Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(
                stringResource(R.string.settings_show_overlay_icon).uppercase(),
                color = titleColor,
                fontSize = 11.sp,
                fontWeight = FontWeight.ExtraBold,
                letterSpacing = 1.sp,
                modifier = Modifier.weight(1f),
            )
            ChevronBadge(tint = titleColor, fill = retro.panel, size = 26.dp)
        }
        Spacer(Modifier.height(10.dp))
        Row(verticalAlignment = Alignment.CenterVertically) {
            Box(
                Modifier
                    .width(38.dp)
                    .height(96.dp)
                    .alpha(if (capture.iconLit) 1f else 0.5f)
                    .clip(RoundedCornerShape(topEnd = 18.dp, bottomEnd = 18.dp))
                    .background(retro.panel)
                    .border(
                        2.dp,
                        retro.ink,
                        RoundedCornerShape(topEnd = 18.dp, bottomEnd = 18.dp),
                    ),
                contentAlignment = Alignment.Center,
            ) {
                Box(
                    Modifier
                        .size(28.dp)
                        .clip(RoundedCornerShape(9.dp))
                        .background(retro.accent)
                        .border(2.dp, retro.ink, RoundedCornerShape(9.dp)),
                    contentAlignment = Alignment.Center,
                ) {
                    Icon(
                        painterResource(R.drawable.ic_translate),
                        contentDescription = null,
                        tint = onFillInk(retro.accent),
                        modifier = Modifier.size(15.dp),
                    )
                }
            }
            Spacer(Modifier.width(12.dp))
            Column(Modifier.weight(1f)) {
                capture.gestures.forEach { gesture ->
                    Row(
                        Modifier.padding(vertical = 4.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Icon(
                            painterResource(gesture.iconRes),
                            contentDescription = null,
                            tint = verbColor,
                            modifier = Modifier.size(20.dp),
                        )
                        Spacer(Modifier.width(8.dp))
                        Text(
                            ctx.getString(gesture.gestureRes),
                            color = verbColor,
                            fontSize = 12.sp,
                            fontWeight = FontWeight.ExtraBold,
                            lineHeight = 15.sp,
                            maxLines = 2,
                            modifier = Modifier.widthIn(min = 64.dp, max = 104.dp),
                        )
                        Spacer(Modifier.width(6.dp))
                        Text(
                            homeGestureActionText(ctx, gesture.gestureRes, gesture.action),
                            color = baseColor,
                            fontSize = 13.sp,
                            lineHeight = 18.sp,
                            modifier = Modifier.weight(1f),
                        )
                    }
                }
                Spacer(Modifier.height(8.dp))
                Text(
                    text = ctx.getString(R.string.home_gesture_change_hint),
                    color = verbColor,
                    fontSize = 11.sp,
                    fontWeight = FontWeight.SemiBold,
                    lineHeight = 15.sp,
                )
            }
        }
    }
}

/**
 * Plain-language legend text for the floating-icon gestures on Home. The
 * default bindings come from IconAction titles written for the Settings
 * picker ("Enable tap-to-lookup", "Hover over a word..."), which read like a
 * toggle or a desktop instruction to a touch learner. For those two defaults
 * Home uses its own short descriptions of what actually happens; any custom
 * binding keeps its localized action title unchanged.
 */
internal fun homeGestureActionText(
    ctx: android.content.Context,
    @StringRes gestureRes: Int,
    action: String,
): String = when {
    gestureRes == R.string.icon_gesture_tap &&
        action == ctx.getString(R.string.icon_action_tap_to_lookup) ->
        ctx.getString(R.string.home_gesture_action_tap)
    gestureRes == R.string.icon_gesture_drag &&
        action == ctx.getString(R.string.icon_action_lookup_words) ->
        ctx.getString(R.string.home_gesture_action_drag)
    else -> action
}

// -- Hub sections ---------------------------------------------------------

@Composable
private fun SectionWindow(
    title: String,
    titleBarColor: Color,
    @DrawableRes iconRes: Int,
    cells: List<HubModel>,
) {
    val retro = LocalRetroStyle.current
    RetroWindow(
        titleBarColor = titleBarColor,
        modifier = Modifier.fillMaxWidth(),
        shadow = 4.dp,
        corner = 16.dp,
        titleBar = {
            TitleBadge(iconRes = iconRes, tint = titleBarColor)
            Spacer(Modifier.width(9.dp))
            Text(
                title.uppercase(),
                color = retro.titleInk,
                fontSize = 12.sp,
                fontWeight = FontWeight.ExtraBold,
                letterSpacing = 1.1.sp,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f),
            )
            Spacer(Modifier.width(8.dp))
            WindowControls(color = retro.titleInk.copy(alpha = 0.85f))
        },
        content = {
            Column(Modifier.fillMaxWidth()) {
                cells.forEach { cell ->
                    HubRow(cell, titleBarColor)
                    if (!cell.isLast) {
                        PixelRule(
                            color = retro.divider,
                            modifier = Modifier.padding(start = 66.dp, end = 14.dp),
                        )
                    }
                }
            }
        },
    )
}

@Composable
private fun HubRow(cell: HubModel, tint: Color) {
    val retro = LocalRetroStyle.current
    val enabled = !cell.disabled && cell.onClick != null
    val titleColor = if (cell.disabled) retro.textHint else retro.text
    val summaryColor = when {
        cell.disabled -> retro.textHint
        cell.warning -> retro.warningInk
        else -> retro.textMuted
    }
    val blockFill = if (cell.disabled) retro.panelInset else retro.soft(tint)
    val iconTint = if (cell.disabled) retro.textHint else retro.onSoft(tint)
    Row(
        Modifier
            .fillMaxWidth()
            .clickable(enabled = enabled, role = Role.Button, onClick = { cell.onClick?.invoke() })
            .padding(horizontal = 13.dp, vertical = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(
            Modifier
                .size(40.dp)
                .clip(RoundedCornerShape(10.dp))
                .background(blockFill)
                .border(2.dp, retro.ink, RoundedCornerShape(10.dp)),
            contentAlignment = Alignment.Center,
        ) {
            Icon(
                painterResource(cell.iconRes),
                contentDescription = null,
                tint = iconTint,
                modifier = Modifier.size(21.dp),
            )
        }
        Spacer(Modifier.width(12.dp))
        Column(Modifier.weight(1f)) {
            Text(
                cell.title,
                color = titleColor,
                fontSize = 15.sp,
                fontWeight = FontWeight.Bold,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
            )
            if (cell.summary.isNotEmpty()) {
                Spacer(Modifier.height(2.dp))
                SummaryText(cell.summary, summaryColor)
            }
        }
        if (enabled) {
            Spacer(Modifier.width(8.dp))
            ChevronBadge(tint = retro.ink, fill = retro.panelSoft)
        }
    }
}

@Composable
private fun SummaryText(pieces: List<SummaryPiece>, color: Color) {
    val inline = HashMap<String, InlineTextContent>()
    val annotated: AnnotatedString = buildAnnotatedString {
        pieces.forEachIndexed { index, piece ->
            piece.iconRes?.let { icon ->
                val key = "icon-$index-$icon"
                appendInlineContent(key, "\u00A0")
                inline[key] = InlineTextContent(
                    Placeholder(
                        width = 14.sp,
                        height = 14.sp,
                        placeholderVerticalAlign = PlaceholderVerticalAlign.Center,
                    ),
                ) {
                    Icon(
                        painterResource(icon),
                        contentDescription = null,
                        tint = color,
                        modifier = Modifier.size(14.dp),
                    )
                }
            }
            append(piece.text)
        }
    }
    Text(
        annotated,
        inlineContent = inline,
        color = color,
        fontSize = 13.sp,
        lineHeight = 17.sp,
        maxLines = 3,
        overflow = TextOverflow.Ellipsis,
    )
}

private data class HomeHelpCopy(
    val heading: Int,
    val summary: Int,
    val step1Title: Int,
    val step1Body: Int,
    val step2Title: Int,
    val step2Body: Int,
)

/** Start-here copy follows the language the learner is studying: kana for
 *  Japanese, Hangul for Korean, pinyin/characters for Chinese. */
private fun homeHelpCopy(lang: SourceLangId): HomeHelpCopy = when (lang) {
    SourceLangId.KO -> HomeHelpCopy(
        heading = R.string.home_help_heading_ko,
        summary = R.string.home_help_summary_ko,
        step1Title = R.string.home_help_step_1_title_ko,
        step1Body = R.string.home_help_step_1_body_ko,
        step2Title = R.string.home_help_step_2_title_ko,
        step2Body = R.string.home_help_step_2_body_ko,
    )
    SourceLangId.ZH, SourceLangId.ZH_HANT -> HomeHelpCopy(
        heading = R.string.home_help_heading_zh,
        summary = R.string.home_help_summary_zh,
        step1Title = R.string.home_help_step_1_title_zh,
        step1Body = R.string.home_help_step_1_body_zh,
        step2Title = R.string.home_help_step_2_title_zh,
        step2Body = R.string.home_help_step_2_body_zh,
    )
    else -> HomeHelpCopy(
        heading = R.string.home_help_heading,
        summary = R.string.home_help_summary,
        step1Title = R.string.home_help_step_1_title,
        step1Body = R.string.home_help_step_1_body,
        step2Title = R.string.home_help_step_2_title,
        step2Body = R.string.home_help_step_2_body,
    )
}

/** Title/summary strings for the Grammar Guide cell in Home and Settings.
 *  The guide itself picks its grammar library from the source language
 *  (Japanese JLPT, Chinese HSK, Korean or Thai CEFR A1-B2), so the cell is
 *  shown for every source language with matching copy. */
internal data class GrammarGuideCellCopy(
    @StringRes val titleRes: Int,
    @StringRes val summaryRes: Int,
)

internal fun grammarGuideCellCopy(lang: SourceLangId): GrammarGuideCellCopy = when (lang) {
    SourceLangId.KO -> GrammarGuideCellCopy(
        titleRes = R.string.grammar_guide_title_korean,
        summaryRes = R.string.grammar_guide_summary_korean,
    )
    SourceLangId.ZH, SourceLangId.ZH_HANT -> GrammarGuideCellCopy(
        titleRes = R.string.grammar_guide_title_chinese,
        summaryRes = R.string.grammar_guide_summary_chinese,
    )
    SourceLangId.TH -> GrammarGuideCellCopy(
        titleRes = R.string.grammar_guide_title_thai,
        summaryRes = R.string.grammar_guide_summary_thai,
    )
    else -> GrammarGuideCellCopy(
        titleRes = R.string.grammar_guide_title,
        summaryRes = R.string.grammar_guide_summary,
    )
}

/** Whether the "New to kana?" start-here card applies to [lang]. The bundled
 *  help copy is kana, Hangul and pinyin; Thai has no start-here help copy
 *  yet, so the Japanese-specific card stays hidden for Thai learners. */
internal fun homeShowsStartHere(lang: SourceLangId): Boolean = lang != SourceLangId.TH

private fun buildReadingCells(
    ctx: android.content.Context,
    onHelp: () -> Unit,
): List<HubModel> {
    val helpLang = Prefs(ctx).sourceLangId
    val helpCopy = homeHelpCopy(helpLang)
    val showStartHere = homeShowsStartHere(helpLang)
    return buildList {
        add(HubModel(
            key = "reader",
            iconRes = R.drawable.ic_description,
            title = ctx.getString(R.string.home_reader_title),
            summary = listOf(SummaryPiece(text = ctx.getString(R.string.home_reader_summary))),
            onClick = {
                ctx.startActivity(
                    android.content.Intent(ctx, com.huabi.lens.ui.reader.ReaderActivity::class.java),
                )
            },
        ))
        add(HubModel(
            key = "news",
            iconRes = R.drawable.ic_subtitles,
            title = ctx.getString(R.string.home_news_title),
            summary = listOf(SummaryPiece(text = ctx.getString(R.string.home_news_summary))),
            isLast = !showStartHere,
            onClick = {
                ctx.startActivity(
                    android.content.Intent(ctx, com.huabi.lens.ui.news.NewsActivity::class.java),
                )
            },
        ))
        if (showStartHere) {
            add(HubModel(
                key = "kanaHelp",
                iconRes = R.drawable.ic_dictionary,
                title = ctx.getString(helpCopy.heading),
                summary = listOf(SummaryPiece(text = ctx.getString(helpCopy.summary))),
                isLast = true,
                onClick = onHelp,
            ))
        }
    }
}

@Composable
private fun HomeHelpOverlay(
    onOpenReader: () -> Unit,
    onDismiss: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val retro = LocalRetroStyle.current
    val helpLang = Prefs(LocalContext.current).sourceLangId
    val helpCopy = remember(helpLang) { homeHelpCopy(helpLang) }
    BoxWithConstraints(
        modifier
            .background(Color.Black.copy(alpha = 0.58f))
            .clickable(
                interactionSource = remember { MutableInteractionSource() },
                indication = null,
                onClick = onDismiss,
            ),
        contentAlignment = Alignment.Center,
    ) {
        val maxCardHeight = maxHeight - 28.dp
        Box(
            Modifier
                .padding(horizontal = 18.dp)
                .clickable(
                    interactionSource = remember { MutableInteractionSource() },
                    indication = null,
                    onClick = {},
                ),
        ) {
            RetroWindow(
                titleBarColor = retro.titleYellow,
                modifier = Modifier
                    .widthIn(max = 460.dp)
                    .fillMaxWidth(),
                shadow = 4.dp,
                corner = 16.dp,
                titleBar = {
                    TitleBadge(iconRes = R.drawable.ic_dictionary, tint = retro.titleYellow)
                    Spacer(Modifier.width(9.dp))
                    Text(
                        stringResource(R.string.home_help_window_title).uppercase(),
                        color = retro.titleInk,
                        fontSize = 12.sp,
                        fontWeight = FontWeight.ExtraBold,
                        letterSpacing = 1.0.sp,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.weight(1f),
                    )
                    Spacer(Modifier.width(8.dp))
                    WindowControls(color = retro.titleInk.copy(alpha = 0.85f))
                },
                content = {
                    Column(
                        Modifier
                            .fillMaxWidth()
                            .heightIn(max = maxCardHeight - 52.dp)
                            .verticalScroll(rememberScrollState())
                            .padding(horizontal = 14.dp, vertical = 12.dp),
                    ) {
                        Text(
                            stringResource(helpCopy.heading),
                            color = retro.text,
                            fontSize = 19.sp,
                            fontWeight = FontWeight.Black,
                            lineHeight = 24.sp,
                        )
                        Spacer(Modifier.height(10.dp))
                        HelpStep(
                            number = "1",
                            title = stringResource(helpCopy.step1Title),
                            body = stringResource(helpCopy.step1Body),
                            tint = retro.titleTeal,
                        )
                        Spacer(Modifier.height(8.dp))
                        HelpStep(
                            number = "2",
                            title = stringResource(helpCopy.step2Title),
                            body = stringResource(helpCopy.step2Body),
                            tint = retro.titleOrange,
                        )
                        Spacer(Modifier.height(8.dp))
                        HelpStep(
                            number = "3",
                            title = stringResource(R.string.home_help_step_3_title),
                            body = stringResource(R.string.home_help_step_3_body),
                            tint = retro.titleBerry,
                        )
                        Spacer(Modifier.height(12.dp))
                        RetroButton(
                            onClick = onOpenReader,
                            fill = retro.accent,
                            modifier = Modifier
                                .fillMaxWidth()
                                .heightIn(min = 48.dp),
                            elevation = 3.dp,
                            corner = 12.dp,
                        ) {
                            Text(
                                stringResource(R.string.home_help_open_reader),
                                color = onFillInk(retro.accent),
                                fontSize = 14.sp,
                                fontWeight = FontWeight.ExtraBold,
                                modifier = Modifier.padding(vertical = 12.dp),
                            )
                        }
                        Spacer(Modifier.height(8.dp))
                        RetroButton(
                            onClick = onDismiss,
                            fill = retro.panelSoft,
                            modifier = Modifier
                                .fillMaxWidth()
                                .heightIn(min = 46.dp),
                            elevation = 2.dp,
                            corner = 12.dp,
                        ) {
                            Text(
                                stringResource(R.string.home_help_close),
                                color = retro.text,
                                fontSize = 14.sp,
                                fontWeight = FontWeight.Bold,
                                modifier = Modifier.padding(vertical = 11.dp),
                            )
                        }
                    }
                },
            )
        }
    }
}

@Composable
private fun HelpStep(
    number: String,
    title: String,
    body: String,
    tint: Color,
) {
    val retro = LocalRetroStyle.current
    Row(
        Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(10.dp))
            .background(retro.panelSoft)
            .border(1.5.dp, retro.ink, RoundedCornerShape(10.dp))
            .padding(horizontal = 10.dp, vertical = 9.dp),
        verticalAlignment = Alignment.Top,
    ) {
        Box(
            Modifier
                .size(24.dp)
                .clip(RoundedCornerShape(7.dp))
                .background(tint)
                .border(1.5.dp, retro.ink, RoundedCornerShape(7.dp)),
            contentAlignment = Alignment.Center,
        ) {
            Text(
                number,
                color = onFillInk(tint),
                fontSize = 12.sp,
                fontWeight = FontWeight.Black,
            )
        }
        Spacer(Modifier.width(9.dp))
        Column(Modifier.weight(1f)) {
            Text(
                title,
                color = retro.text,
                fontSize = 14.sp,
                fontWeight = FontWeight.ExtraBold,
                lineHeight = 18.sp,
            )
            Spacer(Modifier.height(2.dp))
            Text(
                body,
                color = retro.textMuted,
                fontSize = 12.5.sp,
                lineHeight = 17.sp,
            )
        }
    }
}

private fun buildConfigureCells(
    ctx: android.content.Context,
    ui: RootSettingsViewModel.UiState,
    controller: HomeController,
): List<HubModel> = listOf(
    HubModel(
        key = "capture",
        iconRes = R.drawable.ic_capture,
        title = ctx.getString(R.string.settings_cell_capture_overlay),
        summary = listOf(SummaryPiece(text = ui.captureSummary)),
        onClick = controller::openCaptureOverlay,
    ),
    HubModel(
        key = "translation",
        iconRes = R.drawable.ic_translate,
        title = ctx.getString(R.string.settings_cell_translation_services),
        summary = listOf(
            SummaryPiece(R.drawable.ic_cloud, ui.translationOnline),
            SummaryPiece(text = "  ·  "),
            SummaryPiece(R.drawable.ic_cloud_off, ui.translationOffline),
        ),
        onClick = controller::openTranslationServices,
    ),
    HubModel(
        key = "hotkeys",
        iconRes = R.drawable.ic_game_controller,
        title = ctx.getString(R.string.settings_cell_hotkeys),
        summary = listOf(SummaryPiece(text = ui.hotkeysSummary)),
        onClick = controller::openHotkeys,
    ),
    HubModel(
        key = "appearance",
        iconRes = R.drawable.ic_palette,
        title = ctx.getString(R.string.settings_cell_appearance),
        summary = listOf(SummaryPiece(text = ui.appearanceSummary)),
        isLast = true,
        onClick = controller::openAppearance,
    ),
)

private fun buildLearningCells(
    ctx: android.content.Context,
    ui: RootSettingsViewModel.UiState,
    home: HomeController.HomeUi,
    controller: HomeController,
): List<HubModel> {
    val ankiSummary = when (val cell = ui.anki) {
        RootSettingsViewModel.AnkiCell.Setup -> ctx.getString(R.string.settings_anki_setup_summary)
        is RootSettingsViewModel.AnkiCell.Navigate ->
            ctx.getString(R.string.settings_anki_digest, cell.deckName, cell.cardName)
    }
    val yomitanSummary = if (ui.yomitanOutdatedCount > 0) {
        listOf(
            SummaryPiece(
                R.drawable.ic_warning_triangle,
                ctx.resources.getQuantityString(
                    R.plurals.settings_yomitan_outdated_summary,
                    ui.yomitanOutdatedCount,
                    ui.yomitanOutdatedCount,
                ),
            ),
        )
    } else {
        ui.yomitanSummary?.let { listOf(SummaryPiece(text = it)) } ?: emptyList()
    }
    val ttsSummary = ttsCellSummary(
        ui.tts,
        noEngine = ctx.getString(R.string.tts_no_engine_row_subtitle),
        recordingsLoaded = if (ui.recordingsLoaded) ctx.getString(R.string.local_audio_loaded_digest) else null,
    )?.let { listOf(SummaryPiece(text = it)) } ?: emptyList()
    val grammarCopy = grammarGuideCellCopy(Prefs(ctx).sourceLangId)
    val reviewSummary = when {
        home.review.total > 0 && home.review.due > 0 ->
            ctx.getString(R.string.review_home_summary_due, home.review.due, home.review.total)
        home.review.total > 0 ->
            ctx.getString(R.string.review_home_summary_total, home.review.total)
        else -> ctx.getString(R.string.settings_cell_review_summary)
    }
    return buildList {
        add(HubModel(
            key = "ask",
            iconRes = R.drawable.ic_ai_info,
            title = ctx.getString(R.string.settings_cell_ask),
            summary = listOf(SummaryPiece(text = ui.askSummary)),
            onClick = controller::openAsk,
        ))
        add(HubModel(
            key = "review",
            iconRes = R.drawable.ic_card_stack,
            title = ctx.getString(R.string.settings_cell_review),
            summary = listOf(SummaryPiece(text = reviewSummary)),
            onClick = {
                ctx.startActivity(
                    android.content.Intent(ctx, com.huabi.lens.ui.review.ReviewActivity::class.java),
                )
            },
        ))
        add(HubModel(
            key = "anki",
            iconRes = R.drawable.ic_card_stack_add,
            title = ctx.getString(R.string.settings_cell_anki),
            summary = listOf(SummaryPiece(text = ankiSummary)),
            onClick = controller::openAnki,
        ))
        add(HubModel(
            key = "yomitan",
            iconRes = R.drawable.ic_yomitan,
            title = ctx.getString(R.string.settings_cell_yomitan),
            summary = yomitanSummary,
            warning = ui.yomitanOutdatedCount > 0,
            onClick = controller::openYomitan,
        ))
        add(HubModel(
            key = "sluka",
            iconRes = R.drawable.ic_sync,
            title = ctx.getString(R.string.settings_cell_sluka),
            summary = listOf(SummaryPiece(text = home.tools.slukaSummary)),
            onClick = controller::openSluka,
        ))
        add(HubModel(
            key = "grammar",
            iconRes = R.drawable.ic_description,
            title = ctx.getString(grammarCopy.titleRes),
            summary = listOf(SummaryPiece(text = ctx.getString(grammarCopy.summaryRes))),
            onClick = controller::openGrammarGuide,
        ))
        add(HubModel(
            key = "tts",
            iconRes = R.drawable.ic_text_to_speech,
            title = ctx.getString(R.string.settings_cell_tts),
            summary = ttsSummary,
            isLast = true,
            onClick = controller::openTts,
        ))
    }
}

/**
 * The GBA handheld and OCR reader desk, paired together at the top of Home
 * beside the reading library instead of being buried in Tools.
 */
private fun buildPlayCells(
    ctx: android.content.Context,
    home: HomeController.HomeUi,
    controller: HomeController,
): List<HubModel> = listOf(
        HubModel(
            key = "emulator",
            iconRes = R.drawable.ic_game_controller,
            title = ctx.getString(R.string.emulator_library_title),
            summary = listOf(SummaryPiece(text = ctx.getString(R.string.emulator_home_summary))),
            onClick = controller::openEmulator,
        ),
        HubModel(
            key = "ocrCatalog",
            iconRes = R.drawable.ic_lens_search,
            title = ctx.getString(R.string.ocr_catalog_title),
            summary = listOf(SummaryPiece(text = ctx.getString(R.string.ocr_catalog_summary))),
            isLast = true,
            onClick = controller::openOcrModels,
        ),
)

private fun buildToolsCells(
    ctx: android.content.Context,
    home: HomeController.HomeUi,
    controller: HomeController,
): List<HubModel> {
    val tools = home.tools
    return listOf(
        HubModel(
            key = "camera",
            iconRes = R.drawable.ic_camera,
            title = ctx.getString(R.string.settings_cell_camera),
            summary = listOf(
                SummaryPiece(
                    text = if (tools.cameraAvailable) ctx.getString(R.string.settings_cell_camera_summary)
                    else ctx.getString(R.string.settings_cell_camera_unavailable),
                ),
            ),
            disabled = !tools.cameraAvailable,
            onClick = if (tools.cameraAvailable) controller::openCamera else null,
        ),
        HubModel(
            key = "import",
            iconRes = R.drawable.ic_attach_file,
            title = ctx.getString(R.string.settings_cell_image_import),
            summary = listOf(SummaryPiece(text = ctx.getString(R.string.settings_cell_image_import_summary))),
            onClick = controller::openImport,
        ),
        HubModel(
            key = "dictionary",
            iconRes = R.drawable.ic_dictionary,
            title = ctx.getString(R.string.settings_cell_dictionary),
            summary = listOf(SummaryPiece(text = ctx.getString(R.string.settings_cell_dictionary_summary))),
            onClick = controller::openDictionary,
        ),
        HubModel(
            key = "history",
            iconRes = R.drawable.ic_history,
            title = ctx.getString(R.string.settings_cell_history),
            summary = listOf(
                SummaryPiece(
                    text = ctx.getString(
                        if (tools.historyOn) R.string.settings_cell_history_summary_on
                        else R.string.settings_cell_history_summary_off,
                    ),
                ),
            ),
            onClick = controller::openHistory,
        ),
        HubModel(
            key = "wordlog",
            iconRes = R.drawable.ic_dictionary,
            title = ctx.getString(R.string.settings_cell_word_log),
            summary = listOf(SummaryPiece(text = ctx.getString(R.string.settings_cell_word_log_summary))),
            onClick = controller::openWordLog,
        ),
        HubModel(
            key = "companion",
            iconRes = R.drawable.ic_cloud,
            title = ctx.getString(R.string.settings_cell_companion),
            summary = listOf(SummaryPiece(text = tools.companionSummary)),
            onClick = controller::openCompanionWeb,
        ),
        HubModel(
            key = "backup",
            iconRes = R.drawable.ic_save,
            title = ctx.getString(R.string.settings_cell_backup),
            summary = listOf(SummaryPiece(text = ctx.getString(R.string.settings_cell_backup_summary))),
            isLast = true,
            onClick = {
                ctx.startActivity(
                    android.content.Intent(ctx, com.huabi.lens.ui.backup.BackupActivity::class.java),
                )
            },
        ),
    )
}

private fun buildSupportCells(
    ctx: android.content.Context,
    controller: HomeController,
    onTour: () -> Unit,
): List<HubModel> = listOf(
    HubModel(
        key = "tour",
        iconRes = R.drawable.ic_gesture_select,
        title = ctx.getString(R.string.home_tour_support_title),
        summary = listOf(SummaryPiece(text = ctx.getString(R.string.home_tour_support_summary))),
        onClick = onTour,
    ),
    HubModel(
        key = "keeprunning",
        iconRes = R.drawable.ic_mobile_wrench,
        title = ctx.getString(R.string.settings_support_keep_running_title),
        summary = listOf(SummaryPiece(text = ctx.getString(R.string.settings_support_keep_running_subtitle))),
        onClick = controller::openKeepRunning,
    ),
    HubModel(
        key = "thanks",
        iconRes = R.drawable.ic_volunteer_activism,
        title = ctx.getString(R.string.thanks_credits_title),
        summary = listOf(SummaryPiece(text = ctx.getString(R.string.thanks_credits_summary))),
        isLast = true,
        onClick = controller::openThanksCredits,
    ),
)

// -- Debug section (debug builds only) ------------------------------------

@Composable
private fun DebugCard(debug: HomeController.DebugUi, controller: HomeController) {
    val retro = LocalRetroStyle.current
    val ctx = LocalContext.current
    val titleBarColor = retro.titleBerry
    val rows = listOf(
        Triple(HomeController.DebugToggle.FORCE_SINGLE_SCREEN, R.string.settings_debug_force_single_screen, debug.forceSingleScreen),
        Triple(HomeController.DebugToggle.SHOW_OCR_BOXES, R.string.settings_debug_show_ocr_boxes, debug.showOcrBoxes),
        Triple(HomeController.DebugToggle.DETECTION_LOG, R.string.settings_debug_show_detection_log, debug.detectionLog),
        Triple(HomeController.DebugToggle.LIVE_MODE_DEBUG, R.string.settings_debug_log_pinhole, debug.liveModeDebug),
        Triple(HomeController.DebugToggle.SAVE_OCR_SEED, R.string.settings_debug_save_ocr_seed, debug.saveOcrSeed),
        Triple(HomeController.DebugToggle.SHORT_TEXT_ROUTING, R.string.settings_debug_short_text_routing, debug.shortTextRouting),
        Triple(HomeController.DebugToggle.FORCE_MMAP_WEIGHTS, R.string.settings_debug_force_mmap_weights, debug.forceMmapWeights),
        Triple(HomeController.DebugToggle.LOG_GROUPING, R.string.settings_debug_log_grouping, debug.logGrouping),
        Triple(HomeController.DebugToggle.ANGLE_GATE, R.string.settings_debug_angle_gate, debug.angleGate),
        Triple(HomeController.DebugToggle.LOG_TRACE, R.string.settings_debug_log_trace, debug.logTrace),
    )
    RetroWindow(
        titleBarColor = titleBarColor,
        modifier = Modifier.fillMaxWidth(),
        shadow = 4.dp,
        corner = 16.dp,
        titleBar = {
            TitleBadge(iconRes = R.drawable.ic_settings, tint = titleBarColor)
            Spacer(Modifier.width(9.dp))
            Text(
                ctx.getString(R.string.settings_header_debug).uppercase(),
                color = retro.titleInk,
                fontSize = 12.sp,
                fontWeight = FontWeight.ExtraBold,
                letterSpacing = 1.1.sp,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f),
            )
            Spacer(Modifier.width(8.dp))
            WindowControls(color = retro.titleInk.copy(alpha = 0.85f))
        },
        content = {
            Column(Modifier.fillMaxWidth()) {
                rows.forEachIndexed { index, (toggle, labelRes, checked) ->
                    Row(
                        Modifier
                            .fillMaxWidth()
                            .heightIn(min = 48.dp)
                            .toggleable(
                                value = checked,
                                role = Role.Switch,
                                onValueChange = { controller.setDebug(toggle, !checked) },
                            )
                            .padding(horizontal = 14.dp, vertical = 7.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Text(
                            ctx.getString(labelRes),
                            color = retro.text,
                            fontSize = 14.sp,
                            fontWeight = FontWeight.Medium,
                            modifier = Modifier.weight(1f),
                        )
                        Spacer(Modifier.width(10.dp))
                        RetroToggle(checked = checked)
                    }
                    if (index != rows.lastIndex) {
                        PixelRule(
                            color = retro.divider,
                            modifier = Modifier.padding(horizontal = 14.dp),
                        )
                    }
                }
                PixelRule(color = retro.divider)
                Row(
                    Modifier
                        .fillMaxWidth()
                        .clickable(role = Role.Button) { controller.forceCrash() }
                        .padding(horizontal = 14.dp, vertical = 12.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Box(
                        Modifier
                            .size(34.dp)
                            .clip(RoundedCornerShape(9.dp))
                            .background(lerp(retro.panel, retro.danger, if (retro.dark) 0.28f else 0.16f))
                            .border(2.dp, retro.ink, RoundedCornerShape(9.dp)),
                        contentAlignment = Alignment.Center,
                    ) {
                        Icon(
                            painterResource(R.drawable.ic_warning_triangle),
                            contentDescription = null,
                            tint = retro.dangerInk,
                            modifier = Modifier.size(18.dp),
                        )
                    }
                    Spacer(Modifier.width(10.dp))
                    Text(
                        ctx.getString(R.string.settings_debug_force_crash_title),
                        color = retro.dangerInk,
                        fontSize = 14.sp,
                        fontWeight = FontWeight.Bold,
                        modifier = Modifier.weight(1f),
                    )
                    Spacer(Modifier.width(8.dp))
                    Text(
                        ctx.getString(R.string.settings_debug_force_crash_button),
                        color = retro.dangerInk,
                        fontSize = 13.sp,
                        fontWeight = FontWeight.ExtraBold,
                    )
                }
            }
        },
    )
}
