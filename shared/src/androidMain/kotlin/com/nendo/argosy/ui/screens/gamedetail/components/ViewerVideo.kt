package com.nendo.argosy.ui.screens.gamedetail.components

import androidx.media3.exoplayer.ExoPlayer
import com.nendo.argosy.platform.PlatformContext as Context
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
import androidx.annotation.OptIn
import com.nendo.argosy.ui.util.clickableNoFocus
import com.nendo.argosy.ui.util.clickableSurfaceNoFocus
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import com.nendo.argosy.res.stringResource
import com.nendo.argosy.platform.image.AsyncImage
import com.nendo.argosy.platform.image.bitmap
import com.nendo.argosy.platform.image.intrinsicHeight
import com.nendo.argosy.platform.image.intrinsicWidth
import com.nendo.argosy.res.ArgosyR as R
import com.nendo.argosy.platform.LocalPlatformContext as LocalContext
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.currentStateAsState
import androidx.media3.common.MediaItem
import androidx.media3.common.PlaybackException
import androidx.media3.common.Player
import androidx.media3.common.util.UnstableApi
import androidx.media3.ui.AspectRatioFrameLayout
import androidx.media3.ui.PlayerView
import com.nendo.argosy.data.remote.romm.RomMVideoSource
import com.nendo.argosy.ui.components.FooterHints
import com.nendo.argosy.ui.theme.Dimens
import com.nendo.argosy.ui.components.InputButton
import com.nendo.argosy.ui.components.Scrim
import com.nendo.argosy.ui.screens.gamedetail.ScreenshotPair
import dagger.hilt.EntryPoint
import dagger.hilt.InstallIn
import dagger.hilt.android.EntryPointAccessors
import dagger.hilt.components.SingletonComponent
import com.nendo.argosy.data.remote.romm.createPlayer

@EntryPoint
@InstallIn(SingletonComponent::class)
interface ScreenshotVideoEntryPoint {
    fun romMVideoSource(): RomMVideoSource
}

private fun screenshotVideoSource(context: Context): RomMVideoSource =
    EntryPointAccessors.fromApplication(context.applicationContext, ScreenshotVideoEntryPoint::class.java)
        .romMVideoSource()

@OptIn(UnstableApi::class)
@Composable
internal actual fun ViewerVideo(
    resourcePath: String,
    paused: Boolean,
    modifier: Modifier
) {
    val context = LocalContext.current
    val source = remember(context) { screenshotVideoSource(context) }
    val url = remember(resourcePath) { source.urlFor(resourcePath) }
    var ready by remember(url) { mutableStateOf(false) }
    var failed by remember(url) { mutableStateOf(false) }

    Box(modifier = modifier, contentAlignment = Alignment.Center) {
        if (url != null && !failed) {
            val player = remember<ExoPlayer>(url) {
                source.createPlayer(context).apply {
                    repeatMode = Player.REPEAT_MODE_ONE
                    setMediaItem(MediaItem.fromUri(url))
                    prepare()
                }
            }
            val lifecycle by LocalLifecycleOwner.current.lifecycle.currentStateAsState()
            val playing = !paused && lifecycle.isAtLeast(Lifecycle.State.STARTED)
            LaunchedEffect(player, playing) { player.playWhenReady = playing }
            DisposableEffect(player) {
                val listener = object : Player.Listener {
                    override fun onRenderedFirstFrame() {
                        ready = true
                    }

                    override fun onPlayerError(error: PlaybackException) {
                        failed = true
                    }
                }
                player.addListener(listener)
                onDispose {
                    player.removeListener(listener)
                    player.release()
                }
            }
            AndroidView(
                factory = { viewContext ->
                    PlayerView(viewContext).apply {
                        useController = false
                        resizeMode = AspectRatioFrameLayout.RESIZE_MODE_FIT
                        this.player = player
                    }
                },
                update = { it.player = player },
                modifier = Modifier.fillMaxSize()
            )
        }
        if (!ready || failed || paused) {
            VideoEntryPlaceholder(iconSize = Dimens.iconXl, tint = Color.White)
        }
    }
}
