package com.nendo.argosy.ui.components

import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import com.nendo.argosy.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.Dp
import com.nendo.argosy.res.ArgosyR as R
import androidx.compose.foundation.border
import com.nendo.argosy.ui.common.LocalHighlightedRunningGame
import com.nendo.argosy.ui.common.LocalOpenRunningGames
import com.nendo.argosy.ui.common.LocalRunningGames
import com.nendo.argosy.ui.common.RunningGamesUi
import com.nendo.argosy.ui.common.reservesOverlayChrome
import com.nendo.argosy.data.preferences.NoticeCorner
import com.nendo.argosy.ui.components.nowplaying.NowPlayingPillSegment
import com.nendo.argosy.ui.theme.LocalArgosyTheme
import com.nendo.argosy.ui.util.clickableNoFocus
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Image
import androidx.compose.material.icons.outlined.SettingsEthernet
import androidx.compose.material.icons.outlined.SignalCellularAlt
import androidx.compose.material.icons.outlined.Wifi
import androidx.compose.material.icons.outlined.WifiOff
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import com.nendo.argosy.domain.model.BatteryThresholds
import com.nendo.argosy.hardware.toBatterySample
import com.nendo.argosy.ui.theme.generated.ColorTokens
import com.nendo.argosy.ui.theme.generated.ComponentDefaults
import com.nendo.argosy.platform.LocalPlatformContext as LocalContext
import com.nendo.argosy.platform.getLaunchIntentForPackage
import com.nendo.argosy.platform.addFlags
import com.nendo.argosy.platform.startActivity
import com.nendo.argosy.platform.getApplicationInfo
import com.nendo.argosy.platform.getApplicationLabel
import com.nendo.argosy.platform.applicationContext
import com.nendo.argosy.platform.packageName
import com.nendo.argosy.platform.getSystemService
import com.nendo.argosy.platform.getExternalFilesDir
import com.nendo.argosy.platform.externalCacheDir
import com.nendo.argosy.platform.dataDir
import com.nendo.argosy.platform.packageManager
import com.nendo.argosy.platform.getPackageInfo
import com.nendo.argosy.platform.versionName
import com.nendo.argosy.platform.assets
import com.nendo.argosy.platform.contentResolver
import com.nendo.argosy.platform.getSharedPreferences
import com.nendo.argosy.platform.list
import com.nendo.argosy.platform.open
import com.nendo.argosy.platform.cacheDir
import com.nendo.argosy.platform.filesDir
import com.nendo.argosy.platform.getQuantityString
import com.nendo.argosy.platform.getString
import com.nendo.argosy.platform.resources
import com.nendo.argosy.ui.theme.generated.MotionTokens
import com.nendo.argosy.ui.theme.loopingFloat
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.nendo.argosy.ui.theme.Dimens
import com.nendo.argosy.ui.theme.LocalUiScale
import com.nendo.argosy.ui.theme.generated.TypographyTokens
import com.nendo.argosy.util.formatClockTime
import kotlinx.coroutines.delay

/**
 * Whether artwork is still being fetched, for the status bar to show without every surface that
 * draws one having to be told. The bar appears on both displays and in the drawer; a parameter
 * would mean each caller remembering to pass it, which is how the companion screen ends up missing
 * what the main one shows.
 */
val LocalArtworkScraping = androidx.compose.runtime.compositionLocalOf { false }

/**
 * Opens Now Playing from the status bar's now-playing segment. Each surface's host provides it;
 * null hides the segment, which a host does while its control screen already shows Now Playing.
 */
val LocalOpenNowPlaying = androidx.compose.runtime.staticCompositionLocalOf<(() -> Unit)?> { null }

data class StatusBarItems(
    val clock: Boolean = true,
    val battery: Boolean = true,
    val network: Boolean = false,
    val compact: Boolean = false
)

val LocalStatusBarItems = androidx.compose.runtime.compositionLocalOf { StatusBarItems() }

val LocalTransientHomeStatusVisible = androidx.compose.runtime.compositionLocalOf { false }

/**
 * Whether an app-level drawer (the main drawer or the quick settings panel) is open over the
 * screen. A screen's own status pill fades out while it holds; those drawers carry their own.
 */
val LocalStatusPillCovered = androidx.compose.runtime.compositionLocalOf { false }

fun statusBarItemsOf(prefs: com.nendo.argosy.data.preferences.UserPreferences) = StatusBarItems(
    clock = prefs.statusBar.showClock,
    battery = prefs.statusBar.showBattery,
    network = prefs.statusBar.showNetwork,
    compact = prefs.statusBar.compact
)

/**
 * Provides [LocalStatusBarItems] from [preferences] for a surface that renders outside ArgosyApp,
 * so its status bar follows the Interface toggles as they change.
 */
/**
 * Provides [LocalArtworkScraping] from the image cache's [progress] to [content]. Every surface
 * that draws a [SystemStatusBar] outside `ArgosyApp` wraps it in this, or its caching icon never
 * shows.
 */
@Composable
fun ProvideArtworkScraping(
    progress: kotlinx.coroutines.flow.StateFlow<com.nendo.argosy.data.cache.ImageCacheProgress>?,
    content: @Composable () -> Unit
) {
    val scraping = if (progress == null) {
        false
    } else {
        val state = progress.collectAsState()
        val processing by remember(state) { androidx.compose.runtime.derivedStateOf { state.value.isProcessing } }
        processing
    }
    androidx.compose.runtime.CompositionLocalProvider(LocalArtworkScraping provides scraping, content = content)
}

@Composable
fun ProvideStatusBarItems(
    preferences: kotlinx.coroutines.flow.Flow<com.nendo.argosy.data.preferences.UserPreferences>,
    content: @Composable () -> Unit
) {
    val prefs by preferences.collectAsState(initial = null)
    val items = prefs?.let(::statusBarItemsOf) ?: StatusBarItems()
    androidx.compose.runtime.CompositionLocalProvider(LocalStatusBarItems provides items, content = content)
}

/**
 * [scrim] backs the bar with a plate so it reads over artwork. Turn it off on a flat surface,
 * where the plate has nothing to separate the bar from and only shows as a panel of its own.
 * [allowWrap] places network and battery below the clock when network status is shown.
 * [reservesCorners] marks the bar as fixed chrome in those corners while it draws: corner overlays
 * there sit below it.
 */
@Composable
fun SystemStatusBar(
    modifier: Modifier = Modifier,
    contentColor: Color = Color.Unspecified,
    scrim: Boolean = true,
    allowWrap: Boolean = false,
    showsRunningSlots: Boolean = true,
    reservesCorners: Set<NoticeCorner> = emptySet(),
    showsNowPlayingLabel: Boolean = true
) {
    val isScrapingArtwork = LocalArtworkScraping.current
    val shown = LocalStatusBarItems.current
    if (!hasStatusBarContent(shown, isScrapingArtwork)) return
    val effectiveColor = if (contentColor == Color.Unspecified) {
        MaterialTheme.colorScheme.onSurface
    } else {
        contentColor
    }
    val currentTime = remember { mutableLongStateOf(System.currentTimeMillis()) }
    val batteryState by rememberBatteryState()

    LaunchedEffect(Unit) {
        while (true) {
            delay(60_000L - (System.currentTimeMillis() % 60_000L))
            currentTime.longValue = System.currentTimeMillis()
        }
    }

    val statusModifier = modifier
        .reservesOverlayChrome(reservesCorners)
        .then(if (scrim) Modifier.heightIn(min = frostedVisualChromeHeight).frostedSurface() else Modifier)
        .padding(
            horizontal = if (scrim) {
                ComponentDefaults.FrostedSurface.statusPaddingHorizontalDp.dp * LocalUiScale.current.scale
            } else ComponentDefaults.OverlayLegibility.scrimPaddingHorizDp.dp,
            vertical = if (scrim) Dimens.spacingSm else ComponentDefaults.OverlayLegibility.scrimPaddingVertDp.dp
        )
    val openNowPlaying = LocalOpenNowPlaying.current
    val content: @Composable (Modifier, Modifier, Modifier) -> Unit = { clockModifier, itemModifier, segmentModifier ->
        if (openNowPlaying != null) {
            NowPlayingPillSegment(
                onOpen = openNowPlaying,
                textColor = effectiveColor,
                textStyle = chromeTextStyle(
                    MaterialTheme.typography.titleMedium,
                    TypographyTokens.titleMedium,
                    ComponentDefaults.FrostedSurface.chromeFontSizeSp.sp *
                        ComponentDefaults.FrostedSurface.statusBatteryFontSizeRatio
                ),
                modifier = segmentModifier,
                showsLabel = showsNowPlayingLabel && !shown.compact
            )
        }

        if (isScrapingArtwork) {
            ArtworkScrapeIndicator(color = effectiveColor, modifier = itemModifier)
        }

        if (shown.clock) {
            Text(
                text = formatClockTime(LocalContext.current, currentTime.longValue),
                modifier = clockModifier,
                style = chromeTextStyle(
                    MaterialTheme.typography.titleMedium,
                    TypographyTokens.titleMedium,
                    ComponentDefaults.FrostedSurface.chromeFontSizeSp.sp
                ),
                color = effectiveColor,
                maxLines = 1,
                softWrap = false,
                overflow = TextOverflow.Ellipsis
            )
        }

    }
    val running = LocalRunningGames.current.takeIf { showsRunningSlots } ?: RunningGamesUi()
    val indicators: @Composable (Modifier) -> Unit = { itemModifier ->
        if (shown.network || shown.battery || running.isAnyRunning) {
            Row(
                modifier = itemModifier,
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(Dimens.spacingSm)
            ) {
                if (running.isAnyRunning) {
                    RunningSlotStrip(running = running, onOpen = LocalOpenRunningGames.current)
                }
                if (shown.network) {
                    NetworkIndicator(color = effectiveColor)
                }
                if (shown.battery && batteryState.present) {
                    BatteryIndicator(
                        level = batteryState.level,
                        isCharging = batteryState.isCharging,
                        color = effectiveColor,
                        showsPercent = !shown.compact
                    )
                }
            }
        }
    }
    if (allowWrap && shown.network) {
        Column(
            modifier = statusModifier,
            verticalArrangement = Arrangement.spacedBy(Dimens.spacingSm)
        ) {
            if (shown.clock || isScrapingArtwork) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(Dimens.spacingSm)
                ) {
                    content(Modifier.weight(1f, fill = false), Modifier, Modifier.weight(1f, fill = false))
                }
            }
            indicators(Modifier)
        }
    } else {
        Row(
            modifier = statusModifier,
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(Dimens.spacingSm)
        ) {
            content(Modifier.weight(1f, fill = false), Modifier, Modifier.weight(1f, fill = false))
            indicators(Modifier)
        }
    }
}

internal fun hasStatusBarContent(items: StatusBarItems, scrapingArtwork: Boolean): Boolean =
    items.clock || items.battery || items.network || scrapingArtwork

@Composable
private fun RunningSlotStrip(running: RunningGamesUi, onOpen: () -> Unit) {
    val theme = LocalArgosyTheme.current
    val strip = ComponentDefaults.RunningStrip
    val unitShape = RoundedCornerShape(strip.unitRadiusDp.dp)
    val unitGap = strip.unitGapDp.dp
    val loaded = theme.focusAccent.copy(alpha = strip.loadedAlpha)
    val external = theme.textPrimary.copy(alpha = strip.externalAlpha)
    val description = stringResource(R.string.ui_status_bar_running_desc)
    val highlighted = LocalHighlightedRunningGame.current
    val ring = theme.textPrimary.takeIf { highlighted != null }
    Row(
        modifier = Modifier
            .clip(RoundedCornerShape(Dimens.radiusSm))
            .clickableNoFocus(onClick = onOpen)
            .semantics { contentDescription = description }
            .padding(horizontal = Dimens.spacingXs, vertical = Dimens.borderMedium),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(unitGap)
    ) {
        running.slotUnits.forEach { unit ->
            val picked = unit.gameId != null && unit.gameId == highlighted
            StripUnit(
                width = strip.unitWidthDp.dp * unit.weight + unitGap * (unit.weight - 1),
                color = if (picked) theme.focusAccent else loaded,
                shape = unitShape,
                closingBase = theme.surfaceElevated.takeIf { unit.isClosing },
                ring = ring.takeIf { picked }
            )
        }
        repeat(running.freeUnits) {
            StripUnit(width = strip.unitWidthDp.dp, color = theme.surfaceElevated, shape = unitShape)
        }
        running.outsidePoolUnits.forEachIndexed { index, unit ->
            if (index == 0 && (running.slotUnits.isNotEmpty() || running.freeUnits > 0)) {
                Spacer(modifier = Modifier.width(strip.externalGapDp.dp - unitGap))
            }
            val picked = unit.gameId != null && unit.gameId == highlighted
            StripUnit(
                width = strip.unitWidthDp.dp,
                color = if (picked) theme.textPrimary else external,
                shape = unitShape,
                closingBase = theme.surfaceElevated.takeIf { unit.isClosing },
                ring = ring.takeIf { picked }
            )
        }
    }
}

@Composable
internal fun StripUnit(
    width: Dp,
    color: Color,
    shape: RoundedCornerShape,
    modifier: Modifier = Modifier,
    closingBase: Color? = null,
    ring: Color? = null
) {
    Box(
        modifier = modifier
            .width(width)
            .height(ComponentDefaults.RunningStrip.unitHeightDp.dp)
            .then(if (ring != null) Modifier.border(Dimens.borderThin, ring, shape) else Modifier)
            .clip(shape)
            .then(
                if (closingBase == null) {
                    Modifier.background(color)
                } else {
                    Modifier.background(closingBase).drawBehind { drawClosingStripes(color) }
                }
            )
    )
}

private fun androidx.compose.ui.graphics.drawscope.DrawScope.drawClosingStripes(color: Color) {
    val stripe = ComponentDefaults.RunningStrip.closingStripeDp.dp.toPx()
    val period = stripe * 2
    var start = -size.height
    while (start < size.width) {
        val path = androidx.compose.ui.graphics.Path().apply {
            moveTo(start, size.height)
            lineTo(start + stripe, size.height)
            lineTo(start + stripe + size.height, 0f)
            lineTo(start + size.height, 0f)
            close()
        }
        drawPath(path, color)
        start += period
    }
}

/**
 * Says that artwork is still being fetched, without saying what. It pulses so it reads as work in
 * progress rather than a warning; the detail lives in Settings > Sync for anyone who wants it.
 */
@Composable
private fun ArtworkScrapeIndicator(color: Color, modifier: Modifier = Modifier) {
    val transition = rememberInfiniteTransition(label = "artworkScrape")
    val alpha = transition.loopingFloat(
        initialValue = 0.35f,
        targetValue = 1f,
        animationSpec = infiniteRepeatable(
            animation = tween(MotionTokens.Tween.pulseMs, easing = LinearEasing),
            repeatMode = RepeatMode.Reverse
        ),
        label = "artworkScrapeAlpha",
        stillValue = 1f
    )
    Icon(
        imageVector = Icons.Outlined.Image,
        contentDescription = null,
        tint = color,
        modifier = modifier
            .size(Dimens.iconSm)
            .graphicsLayer { this.alpha = alpha.value }
    )
}

@Composable
private fun NetworkIndicator(color: Color, modifier: Modifier = Modifier) {
    val link by rememberNetworkLink()
    val icon = when (link) {
        NetworkLink.OFFLINE -> Icons.Outlined.WifiOff
        NetworkLink.WIFI -> Icons.Outlined.Wifi
        NetworkLink.ETHERNET -> Icons.Outlined.SettingsEthernet
        NetworkLink.CELLULAR -> Icons.Outlined.SignalCellularAlt
    }
    Icon(
        imageVector = icon,
        contentDescription = null,
        tint = color,
        modifier = modifier.size(Dimens.iconSm)
    )
}

@Composable
private fun BatteryIndicator(
    level: Int,
    isCharging: Boolean,
    color: Color,
    showsPercent: Boolean,
    modifier: Modifier = Modifier
) {
    Row(
        modifier = modifier,
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(Dimens.spacingXs)
    ) {
        BatteryIcon(
            level = level,
            isCharging = isCharging,
            color = color,
            modifier = Modifier.size(width = Dimens.iconMd, height = Dimens.radiusLg)
        )
        if (showsPercent) {
            Text(
                text = "$level%",
                style = chromeTextStyle(
                    MaterialTheme.typography.titleMedium,
                    TypographyTokens.titleMedium,
                    ComponentDefaults.FrostedSurface.chromeFontSizeSp.sp *
                        ComponentDefaults.FrostedSurface.statusBatteryFontSizeRatio
                ),
                color = color,
                maxLines = 1,
                softWrap = false
            )
        }
    }
}
