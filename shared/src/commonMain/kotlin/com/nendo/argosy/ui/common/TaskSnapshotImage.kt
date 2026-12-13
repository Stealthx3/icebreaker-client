package com.nendo.argosy.ui.common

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
import com.nendo.argosy.platform.image.CachePolicy
import com.nendo.argosy.platform.image.ImageRequest
import java.io.File

/**
 * The image request for a task snapshot at [path], keyed in memory by [takenAtMillis] so a newer
 * frame copied over the same file replaces the cached one. Null without a [path].
 */
@Composable
fun rememberTaskSnapshotRequest(path: String?, takenAtMillis: Long): ImageRequest? {
    val context = LocalContext.current
    return remember(path, takenAtMillis) {
        path?.let { file ->
            ImageRequest.Builder(context)
                .data(File(file))
                .memoryCacheKey("$file@$takenAtMillis")
                .diskCachePolicy(CachePolicy.DISABLED)
                .build()
        }
    }
}
