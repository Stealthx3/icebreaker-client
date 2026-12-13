package com.nendo.argosy.data.download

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
import com.nendo.argosy.platform.PlatformConnectivityManager as ConnectivityManager
import com.nendo.argosy.platform.activeNetwork
import com.nendo.argosy.platform.getNetworkCapabilities
import com.nendo.argosy.platform.registerDefaultNetworkCallback
import com.nendo.argosy.platform.unregisterNetworkCallback
import com.nendo.argosy.platform.hasCapability
import com.nendo.argosy.platform.PlatformNetworkCallback
import com.nendo.argosy.platform.PlatformNetwork as Network
import com.nendo.argosy.platform.PlatformNetworkCapabilities as NetworkCapabilities
import android.net.NetworkRequest
import com.nendo.argosy.platform.PlatformBuild as Build
import kotlinx.coroutines.channels.awaitClose
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.callbackFlow
import kotlinx.coroutines.flow.flowOf

internal fun interface DownloadConnectivity {
    fun availability(): Flow<Boolean>

    companion object {
        val AlwaysAvailable = DownloadConnectivity { flowOf(true) }
    }
}

internal class AndroidDownloadConnectivity(context: Context) : DownloadConnectivity {
    private val manager = context.getSystemService(ConnectivityManager::class.java)

    override fun availability(): Flow<Boolean> = callbackFlow {
        val callback = object : PlatformNetworkCallback() {
            override fun onAvailable(network: Network) {
                trySend(true)
            }

            override fun onLost(network: Network) {
                trySend(manager.activeNetwork != null)
            }
        }
        val request = NetworkRequest.Builder().apply {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                clearCapabilities()
            } else {
                removeCapability(NetworkCapabilities.NET_CAPABILITY_NOT_RESTRICTED)
                removeCapability(NetworkCapabilities.NET_CAPABILITY_TRUSTED)
                removeCapability(NetworkCapabilities.NET_CAPABILITY_NOT_VPN)
            }
        }.build()
        manager.registerNetworkCallback(request, callback)
        trySend(manager.activeNetwork != null)
        awaitClose { manager.unregisterNetworkCallback(callback) }
    }
}
