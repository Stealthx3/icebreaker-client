package com.nendo.argosy.core.notification

import android.app.Service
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
import com.nendo.argosy.platform.PlatformIntentType as Intent
import com.nendo.argosy.platform.action
import com.nendo.argosy.platform.data
import com.nendo.argosy.platform.flags
import com.nendo.argosy.platform.putExtra
import com.nendo.argosy.platform.component
import com.nendo.argosy.platform.`package`
import com.nendo.argosy.platform.getStringExtra
import com.nendo.argosy.platform.className
import com.nendo.argosy.platform.PlatformIntent
import android.os.IBinder
import com.nendo.argosy.core.service.startServiceSafely
import dagger.hilt.android.AndroidEntryPoint
import javax.inject.Inject

/**
 * Argosy's main process entry for notices raised in a game slot process, so they reach the one
 * [NotificationManager] and its routing.
 */
@AndroidEntryPoint
class NoticeRelayService : Service() {

    @Inject lateinit var notificationManager: NotificationManager

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        ResolvedNotice.fromBundle(intent?.extras)?.let { notice ->
            notificationManager.show(
                title = NotificationText.Raw(notice.title),
                subtitle = notice.body?.let { NotificationText.Raw(it) },
                type = notice.type,
                images = notice.images,
                duration = notice.duration,
                key = notice.key,
                accentColor = notice.accentColor,
                category = notice.category
            )
        }
        stopSelf(startId)
        return START_NOT_STICKY
    }

    companion object {
        fun relay(context: Context, notice: ResolvedNotice) {
            val intent = Intent(context, NoticeRelayService::class.java).putExtras(notice.toBundle())
            context.startServiceSafely(intent)
        }
    }
}
