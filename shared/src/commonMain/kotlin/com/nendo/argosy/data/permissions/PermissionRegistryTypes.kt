package com.nendo.argosy.data.permissions

import com.nendo.argosy.platform.PlatformIntentType as Intent

sealed interface PermissionGrant {
    data class Screen(val intent: Intent) : PermissionGrant
    data object StorageRequest : PermissionGrant
    data object NotificationRequest : PermissionGrant
    data object ScreenCaptureRequest : PermissionGrant
    data object RootGrant : PermissionGrant
    data object PrivilegedEnable : PermissionGrant
    data object None : PermissionGrant
}
