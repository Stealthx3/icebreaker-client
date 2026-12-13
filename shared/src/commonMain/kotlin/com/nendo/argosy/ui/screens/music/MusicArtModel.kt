package com.nendo.argosy.ui.screens.music

import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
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
import com.nendo.argosy.platform.image.ImageRequest
import com.nendo.argosy.domain.model.MusicArt
import java.io.File

/**
 * The Coil request for [art], or null when there is none. Remote art is cached under its
 * credential-free cache key, never under the url.
 */
@Composable
fun rememberMusicArtModel(art: MusicArt?): ImageRequest? {
    val context = LocalContext.current
    return remember(art, context) {
        when (art) {
            null -> null
            is MusicArt.Remote -> ImageRequest.Builder(context)
                .data(art.url)
                .memoryCacheKey(art.cacheKey)
                .diskCacheKey(art.cacheKey)
                .build()
            is MusicArt.Local -> ImageRequest.Builder(context)
                .data(File(art.path))
                .build()
        }
    }
}
