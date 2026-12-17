package com.nendo.argosy.data.permissions

import com.nendo.argosy.domain.model.ArgosyPermission
import com.nendo.argosy.domain.model.PermissionAvailability
import com.nendo.argosy.domain.model.PermissionSnapshot
import com.nendo.argosy.platform.PlatformIntentType as Intent
import javax.inject.Inject
import javax.inject.Singleton

@Singleton
actual class PermissionRegistry @Inject constructor() {
    actual fun snapshot(lockScreenArt: Boolean): PermissionSnapshot = PermissionSnapshot(
        availability = ArgosyPermission.entries.associateWith { PermissionAvailability.UNAVAILABLE },
        relevant = emptySet()
    )

    actual fun availabilityOf(permission: ArgosyPermission): PermissionAvailability = PermissionAvailability.UNAVAILABLE

    actual fun grantFor(permission: ArgosyPermission, availability: PermissionAvailability): PermissionGrant = PermissionGrant.None

    actual fun grantOnRoot(permission: ArgosyPermission) = Unit

    actual fun hasRootRoute(): Boolean = false

    actual fun restrictedSettingsApply(): Boolean = false

    actual fun accessibilityScreen(): Intent? = null

    actual fun appInfoScreen(): Intent? = null
}
