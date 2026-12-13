package com.nendo.argosy.data.permissions

import com.nendo.argosy.domain.model.ArgosyPermission
import javax.inject.Inject
import javax.inject.Singleton

@Singleton
actual class PermissionWatch @Inject constructor() {
    actual fun expectChange(permission: ArgosyPermission) = Unit

    actual suspend fun clearForLaunch(): Boolean = true
}
