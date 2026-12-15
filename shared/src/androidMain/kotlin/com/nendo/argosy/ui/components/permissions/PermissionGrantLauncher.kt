package com.nendo.argosy.ui.components.permissions

import android.app.Activity
import com.nendo.argosy.platform.PlatformActivityNotFoundException as ActivityNotFoundException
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
import android.content.ContextWrapper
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
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import com.nendo.argosy.platform.LocalPlatformContext as LocalContext
import com.nendo.argosy.ArgosyActivity
import com.nendo.argosy.data.permissions.PermissionGrant
import com.nendo.argosy.domain.model.ArgosyPermission
import com.nendo.argosy.ui.common.rememberNotificationPermissionRequest
import com.nendo.argosy.ui.common.rememberStorageAccessRequest
import com.nendo.argosy.util.Logger

/**
 * Runs the grant action [grantFor] names for a permission. [onRootGrant] and [onPrivilegedEnable]
 * carry the routes that need the caller's state; [onResult] runs once a runtime prompt answers.
 */
@Composable
actual fun rememberPermissionGrantLauncher(
    grantFor: (ArgosyPermission) -> PermissionGrant,
    onRootGrant: (ArgosyPermission) -> Unit,
    onPrivilegedEnable: () -> Unit,
    onResult: () -> Unit
): (ArgosyPermission) -> Unit {
    val context = LocalContext.current
    val currentGrantFor by rememberUpdatedState(grantFor)
    val currentOnRootGrant by rememberUpdatedState(onRootGrant)
    val currentOnPrivilegedEnable by rememberUpdatedState(onPrivilegedEnable)
    val requestStorage = rememberStorageAccessRequest(onResult = onResult)
    val requestNotifications = rememberNotificationPermissionRequest(onResult = onResult)
    return remember(context, requestStorage, requestNotifications) {
        { permission ->
            when (val grant = currentGrantFor(permission)) {
                is PermissionGrant.Screen -> context.openGrantScreen(grant.intent)
                PermissionGrant.StorageRequest -> requestStorage()
                PermissionGrant.NotificationRequest -> requestNotifications()
                PermissionGrant.ScreenCaptureRequest ->
                    (context.findActivity() as? ArgosyActivity)?.requestScreenCapturePermission()
                PermissionGrant.RootGrant -> currentOnRootGrant(permission)
                PermissionGrant.PrivilegedEnable -> currentOnPrivilegedEnable()
                PermissionGrant.None -> Unit
            }
        }
    }
}

private fun Context.openGrantScreen(intent: Intent) {
    try {
        startActivity(Intent(intent).addFlags(PlatformIntent.FLAG_ACTIVITY_NEW_TASK))
    } catch (e: ActivityNotFoundException) {
        Logger.warn(TAG, "Permission screen did not open", e)
    } catch (e: SecurityException) {
        Logger.warn(TAG, "Permission screen refused to open", e)
    }
}

private tailrec fun Context.findActivity(): Activity? = when (this) {
    is Activity -> this
    is ContextWrapper -> baseContext.findActivity()
    else -> null
}

private const val TAG = "PermissionGrant"
