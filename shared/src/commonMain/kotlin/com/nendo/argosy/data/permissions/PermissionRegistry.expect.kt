package com.nendo.argosy.data.permissions

import com.nendo.argosy.domain.model.ArgosyPermission
import com.nendo.argosy.domain.model.PermissionAvailability
import com.nendo.argosy.domain.model.PermissionSnapshot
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
