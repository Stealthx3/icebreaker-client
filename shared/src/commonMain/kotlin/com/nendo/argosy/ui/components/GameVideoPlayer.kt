package com.nendo.argosy.ui.components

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
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import com.nendo.argosy.platform.LocalPlatformContext as LocalContext
import com.nendo.argosy.res.ArgosyR as R
import com.nendo.argosy.data.remote.romm.RomMVideoSource

sealed interface GameVideoClip {
    val key: String

    data class Server(val url: String) : GameVideoClip {
        override val key: String get() = url
    }

    data class YouTube(val videoId: String) : GameVideoClip {
        override val key: String get() = videoId
    }
}

/**
 * The clip to play for a game, preferring the server clip at [serverUrl] over the YouTube trailer.
 */
fun gameVideoClip(serverUrl: String?, youtubeVideoId: String?): GameVideoClip? =
    serverUrl?.let { GameVideoClip.Server(it) } ?: youtubeVideoId?.let { GameVideoClip.YouTube(it) }

/**
 * Plays [clip] on a loop, filling [modifier]'s bounds. [onReady] fires once playback is visible.
 */
@Composable
fun GameVideoPlayer(
    clip: GameVideoClip,
    muted: Boolean,
    onReady: () -> Unit,
    onError: () -> Unit,
    modifier: Modifier = Modifier
) {
    when (clip) {
        is GameVideoClip.Server -> ServerVideo(
            url = clip.url,
            muted = muted,
            onReady = onReady,
            onError = onError,
            modifier = modifier
        )
        is GameVideoClip.YouTube -> YouTubeVideoPlayer(
            videoId = clip.videoId,
            muted = muted,
            onReady = onReady,
            onError = onError,
            modifier = modifier
        )
    }
}

@Composable
internal expect fun ServerVideo(
    url: String,
    muted: Boolean,
    onReady: () -> Unit,
    onError: () -> Unit,
    modifier: Modifier
)
