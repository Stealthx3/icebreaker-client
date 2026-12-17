package com.nendo.argosy.data.permissions

import com.nendo.argosy.domain.model.ArgosyPermission

expect class PermissionWatch {
    fun expectChange(permission: ArgosyPermission)

    suspend fun clearForLaunch(): Boolean
}
