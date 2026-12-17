package com.nendo.argosy.data.permissions

import com.nendo.argosy.platform.PlatformIntentType as Intent
import com.nendo.argosy.platform.action
import com.nendo.argosy.platform.addFlags
import com.nendo.argosy.platform.data
import com.nendo.argosy.platform.flags
import com.nendo.argosy.platform.putExtra
import com.nendo.argosy.platform.component
import com.nendo.argosy.platform.`package`
import com.nendo.argosy.platform.getStringExtra
import com.nendo.argosy.platform.packageName
import com.nendo.argosy.platform.className

sealed interface PermissionGrant {
    data class Screen(val intent: Intent) : PermissionGrant
    data object StorageRequest : PermissionGrant
    data object NotificationRequest : PermissionGrant
    data object ScreenCaptureRequest : PermissionGrant
    data object RootGrant : PermissionGrant
    data object PrivilegedEnable : PermissionGrant
    data object None : PermissionGrant
}
