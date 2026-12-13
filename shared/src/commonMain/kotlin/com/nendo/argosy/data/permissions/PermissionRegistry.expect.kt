package com.nendo.argosy.data.permissions

import com.nendo.argosy.domain.model.ArgosyPermission
import com.nendo.argosy.domain.model.PermissionAvailability
import com.nendo.argosy.domain.model.PermissionSnapshot
import com.nendo.argosy.platform.PlatformIntentType as Intent

expect class PermissionRegistry {
    fun snapshot(lockScreenArt: Boolean = true): PermissionSnapshot

    fun availabilityOf(permission: ArgosyPermission): PermissionAvailability

    fun grantFor(permission: ArgosyPermission, availability: PermissionAvailability): PermissionGrant

    fun grantOnRoot(permission: ArgosyPermission)

    fun hasRootRoute(): Boolean

    fun restrictedSettingsApply(): Boolean

    fun accessibilityScreen(): Intent?

    fun appInfoScreen(): Intent?
}
