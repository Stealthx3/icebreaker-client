package com.nendo.argosy.util

import android.content.BroadcastReceiver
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
import android.content.IntentFilter
import android.os.PowerManager
import com.nendo.argosy.di.ApplicationContext
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import javax.inject.Inject
import javax.inject.Singleton

/**
 * Whether the device is awake and interactive, following screen on and off broadcasts for the
 * life of the process.
 */
@Singleton
class ScreenInteractivity @Inject constructor(@ApplicationContext context: Context) {

    private val _screenOn = MutableStateFlow(
        (context.getSystemService(Context.POWER_SERVICE) as? PowerManager)?.isInteractive ?: true
    )
    val screenOn: StateFlow<Boolean> = _screenOn.asStateFlow()

    private val receiver = object : BroadcastReceiver() {
        override fun onReceive(ctx: Context, intent: Intent) {
            when (intent.action) {
                PlatformIntent.ACTION_SCREEN_ON -> _screenOn.value = true
                PlatformIntent.ACTION_SCREEN_OFF -> _screenOn.value = false
            }
        }
    }

    init {
        val filter = IntentFilter().apply {
            addAction(PlatformIntent.ACTION_SCREEN_ON)
            addAction(PlatformIntent.ACTION_SCREEN_OFF)
        }
        context.registerReceiver(receiver, filter)
    }
}
