package com.nendo.argosy.ui.screens.home

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Rect
import com.nendo.argosy.platform.LocalPlatformContext as LocalContext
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
import com.nendo.argosy.platform.getLaunchIntentForPackage
import com.nendo.argosy.platform.addFlags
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
import com.nendo.argosy.platform.PlatformContextCompat as ContextCompat
import com.nendo.argosy.platform.displayId
import coil.transition.Transition
import com.nendo.argosy.data.model.HeroFocusSpec
import com.nendo.argosy.ui.components.LaunchProgressEntryPoint
import com.nendo.argosy.ui.components.launch.LaunchHeroBackdrop
import com.nendo.argosy.ui.components.launch.LaunchHeroOrigin
import com.nendo.argosy.ui.components.launch.LaunchHeroOrigins
import com.nendo.argosy.ui.components.launch.LaunchHeroTakeover
import com.nendo.argosy.ui.theme.LocalArgosyTheme
import dagger.hilt.android.EntryPointAccessors
import kotlin.math.roundToInt

@Composable
internal fun OfferColumnsLaunchHero(enabled: Boolean, item: HomeRowItem?, columnBounds: Rect?) {
    val context = LocalContext.current
    val origins = rememberLaunchHeroOrigins()
    val displayId = ContextCompat.getDisplayOrDefault(context).displayId
    val game = (item as? HomeRowItem.Game)?.game?.takeIf { enabled }
    val art = game?.let { rememberHomeBackgroundArt(it) }
    val offer = if (game != null && art != null && columnBounds != null) {
        LaunchHeroOrigin(game.id, displayId, columnBounds, art.path, art.isScreenshot)
    } else {
        null
    }
    LaunchedEffect(offer, displayId) {
        if (offer != null) origins.offer(offer) else origins.withdraw(displayId)
    }
    DisposableEffect(origins, displayId) {
        onDispose { origins.withdraw(displayId) }
    }
}

@Composable
internal fun columnsLaunchTakeover(enabled: Boolean): LaunchHeroTakeover? {
    val context = LocalContext.current
    val origins = rememberLaunchHeroOrigins()
    val displayId = ContextCompat.getDisplayOrDefault(context).displayId
    val takeover by origins.takeover.collectAsState()
    return takeover?.takeIf { enabled && it.origin.displayId == displayId }
}

@Composable
internal fun ColumnsLaunchTakeoverArt(
    takeover: LaunchHeroTakeover?,
    heroSpec: HeroFocusSpec?,
    progress: ColumnsTakeoverProgress
) {
    val current = takeover?.origin?.let { origin -> heroSpec?.let { ColumnsTakeoverArt(origin, it) } }
    var last by remember { mutableStateOf<ColumnsTakeoverArt?>(null) }
    SideEffect { current?.let { last = it } }
    val growing by remember(progress) { derivedStateOf { progress.fraction > 0f } }
    LaunchedEffect(growing, current) {
        if (!growing && current == null) last = null
    }
    val art = current ?: last?.takeIf { growing } ?: return
    val surface = LocalArgosyTheme.current.surfaceBase
    LaunchHeroBackdrop(bounds = art.origin.bounds, expansion = { progress.box }) {
        Box(Modifier.matchParentSize().background(surface)) {
            HomeHeroArt(
                path = art.origin.artPath,
                isScreenshot = art.origin.artIsScreenshot,
                requestSizePx = art.origin.bounds.height.roundToInt(),
                frame = HomeHeroFrame(art.heroSpec, FOCUSED_WIDTH_PROGRESS),
                transition = Transition.Factory.NONE
            )
        }
    }
}

private data class ColumnsTakeoverArt(val origin: LaunchHeroOrigin, val heroSpec: HeroFocusSpec)

private const val FOCUSED_WIDTH_PROGRESS = 1f

@Composable
private fun rememberLaunchHeroOrigins(): LaunchHeroOrigins {
    val context = LocalContext.current
    return remember(context) {
        EntryPointAccessors.fromApplication(context.applicationContext, LaunchProgressEntryPoint::class.java)
            .launchHeroOrigins()
    }
}
