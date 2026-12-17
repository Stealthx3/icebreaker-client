package com.nendo.argosy.ui.components.permissions

import androidx.compose.runtime.Composable
import com.nendo.argosy.data.permissions.PermissionGrant
import com.nendo.argosy.domain.model.ArgosyPermission

@Composable
actual fun rememberPermissionGrantLauncher(
    grantFor: (ArgosyPermission) -> PermissionGrant,
    onRootGrant: (ArgosyPermission) -> Unit,
    onPrivilegedEnable: () -> Unit,
    onResult: () -> Unit
): (ArgosyPermission) -> Unit = {}
