package com.nendo.argosy.data.download

import android.content.Context
import android.os.Build
import android.os.storage.StorageManager
import com.nendo.argosy.data.storage.StoragePathUtils
import java.io.File

actual class StagingLocations actual constructor(private val context: Context) {
    actual fun volumeAppDirs(): List<File> = appDirsByVolumeRoot().values.toList()

    actual fun appDirFor(destination: File): File {
        val destinationPath = StoragePathUtils.canonicalize(destination.absolutePath)
        return StagingVolumes.appDirFor(destinationPath, appDirsByVolumeRoot()) ?: context.filesDir
    }

    private fun appDirsByVolumeRoot(): Map<String, File> {
        val appDirs = runCatching { context.getExternalFilesDirs(null).filterNotNull() }.getOrDefault(emptyList())
        return appDirs.mapNotNull { appDir ->
            volumeRootOf(appDir)?.let { StoragePathUtils.canonicalize(it).trimEnd('/') to appDir }
        }.toMap()
    }

    private fun volumeRootOf(appDir: File): String? {
        val reported = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            runCatching {
                context.getSystemService(StorageManager::class.java)
                    ?.getStorageVolume(appDir)?.directory?.absolutePath
            }.getOrNull()
        } else {
            null
        }
        return reported ?: StagingVolumes.volumeRootOf(appDir.absolutePath)
    }
}
