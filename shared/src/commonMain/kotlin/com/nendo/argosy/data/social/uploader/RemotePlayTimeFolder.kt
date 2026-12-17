package com.nendo.argosy.data.social.uploader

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
import com.nendo.argosy.platform.PlatformSettings as Settings
import com.nendo.argosy.platform.withTransaction
import com.nendo.argosy.data.local.ALauncherDatabase
import com.nendo.argosy.data.local.dao.GameUserOverlayDao
import com.nendo.argosy.data.local.dao.PlaySessionDao
import com.nendo.argosy.di.ApplicationContext
import javax.inject.Inject
import javax.inject.Singleton

/**
 * Adds the other devices' play sessions to each game's play time total, once per session, so every
 * screen that shows a game's play time counts every device. A session whose game is not in the
 * library yet waits until it is.
 */
@Singleton
class RemotePlayTimeFolder @Inject constructor(
    @ApplicationContext private val context: Context,
    private val database: ALauncherDatabase,
    private val playSessionDao: PlaySessionDao,
    private val overlayDao: GameUserOverlayDao
) {
    suspend fun fold(ownerUserId: Long): Int {
        val localDeviceId = Settings.Secure.getString(context.contentResolver, Settings.Secure.ANDROID_ID).orEmpty()
        return database.withTransaction {
            val pending = playSessionDao.getUnfoldedRemoteMinutes(ownerUserId, localDeviceId)
            pending.filter { it.minutes > 0 }.forEach { overlayDao.addPlayTime(ownerUserId, it.gameId, it.minutes) }
            playSessionDao.markRemoteFolded(ownerUserId, localDeviceId)
        }
    }
}
