package com.nendo.argosy.ui.screens.settings.sections

import com.nendo.argosy.ui.common.FlatpakOverrideCommand
import com.nendo.argosy.ui.common.descriptionRes
import com.nendo.argosy.data.model.SandboxPermission
import androidx.compose.foundation.background
import com.nendo.argosy.ui.util.clickableNoFocus
import androidx.annotation.StringRes
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.vector.ImageVector
import com.nendo.argosy.res.stringResource
import com.nendo.argosy.res.ArgosyR as R
import com.nendo.argosy.domain.model.ArgosyPermission
import com.nendo.argosy.domain.model.PermissionTier
import com.nendo.argosy.ui.common.androidNameRes
import com.nendo.argosy.ui.common.cardDescriptionRes
import com.nendo.argosy.ui.common.icon
import com.nendo.argosy.ui.common.rowState
import com.nendo.argosy.ui.common.titleRes
import com.nendo.argosy.ui.components.FocusedScroll
import com.nendo.argosy.ui.components.PermissionRow
import com.nendo.argosy.ui.components.PermissionTierHeader
import com.nendo.argosy.ui.screens.settings.PermissionsState
import com.nendo.argosy.ui.screens.settings.SettingsUiState
import com.nendo.argosy.ui.screens.settings.SettingsViewModel
import com.nendo.argosy.ui.screens.settings.components.LocalSettingsTouchFocus
import com.nendo.argosy.ui.screens.settings.components.settingsRowItems
import com.nendo.argosy.ui.screens.settings.menu.SettingsLayout
import com.nendo.argosy.ui.screens.settings.search.SearchableSetting
import com.nendo.argosy.ui.theme.Dimens
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.height
import com.nendo.argosy.ui.components.PermissionRowState
import com.nendo.argosy.ui.theme.LocalArgosyTheme

internal sealed class PermissionsItem(val key: String, val section: String? = null) {
    data object Intro : PermissionsItem("intro")
    data class Header(val tier: PermissionTier) : PermissionsItem("header_${tier.name}", tier.name)
    class Sandbox(val permission: SandboxPermission) : PermissionsItem("sandbox_${permission.name}"), SearchableSetting {
        @get:StringRes
        override val labelRes: Int get() = permission.titleRes
    }
    data object StatusFooter : PermissionsItem("statusFooter")
    data class Row(val permission: ArgosyPermission) :
        PermissionsItem("row_${permission.token}", permission.tier.name), SearchableSetting {
        @get:StringRes
        override val labelRes: Int
            get() = if (permission == ArgosyPermission.PRIVILEGED_ACCESS) {
                R.string.settings_search_label_privileged_access
            } else {
                permission.titleRes
            }
    }
}

private val permissionsItems: List<PermissionsItem> =
    listOf(PermissionsItem.Intro) + PermissionTier.entries.flatMap { tier ->
        listOf(PermissionsItem.Header(tier)) + ArgosyPermission.inTier(tier).map { PermissionsItem.Row(it) }
    } + SandboxPermission.entries.map { PermissionsItem.Sandbox(it) } + PermissionsItem.StatusFooter

internal val permissionsLayout = SettingsLayout<PermissionsItem, PermissionsState>(
    allItems = permissionsItems,
    isFocusable = { it is SearchableSetting },
    visibleWhen = { item, state ->
        when (item) {
            is PermissionsItem.Row -> !state.sandboxSupported && item.permission in state.snapshot.relevant
            is PermissionsItem.Header -> !state.sandboxSupported
            is PermissionsItem.Sandbox, PermissionsItem.StatusFooter -> state.sandboxSupported
            PermissionsItem.Intro -> true
        }
    },
    sectionOf = { it.section }
)

internal fun permissionsItemAt(focusIndex: Int, permissions: PermissionsState): PermissionsItem? =
    permissionsLayout.itemAtFocusIndex(focusIndex, permissions)

internal fun permissionsMaxFocusIndex(permissions: PermissionsState): Int =
    permissionsLayout.maxFocusIndex(permissions)

internal fun PermissionsItem.confirm(viewModel: SettingsViewModel) {
    when (this) {
        is PermissionsItem.Row -> viewModel.actOnPermission(permission)
        is PermissionsItem.Sandbox -> viewModel.requestSandboxGrant(permission)
        else -> Unit
    }
}

@Composable
fun PermissionsSection(uiState: SettingsUiState, viewModel: SettingsViewModel) {
    val listState = rememberLazyListState()
    val permissions = uiState.permissions
    val visibleItems = remember(permissions) { permissionsLayout.visibleItems(permissions) }

    FocusedScroll(
        listState = listState,
        focusedIndex = permissionsLayout.focusToListIndex(uiState.focusedIndex, permissions),
        isTouchMode = LocalSettingsTouchFocus.current.isTouchMode
    )

    LazyColumn(
        state = listState,
        modifier = Modifier.fillMaxSize().padding(Dimens.spacingMd),
        verticalArrangement = Arrangement.spacedBy(Dimens.spacingSm)
    ) {
        settingsRowItems(
            visibleItems,
            key = { it.key },
            focusIndexOf = { permissionsLayout.focusIndexOf(it, permissions) }
        ) { item ->
            when (item) {
                PermissionsItem.Intro -> Text(
                    text = stringResource(
                        when {
                            !permissions.sandboxSupported -> R.string.permissions_settings_intro
                            permissions.sandboxGrantFailed -> R.string.settings_permissions_sandbox_grant_failed
                            permissions.sandboxRestartNeeded -> R.string.settings_permissions_sandbox_restart
                            permissions.sandbox.sandboxed -> R.string.settings_permissions_sandbox_intro
                            else -> R.string.settings_permissions_sandbox_unsandboxed
                        }
                    ),
                    style = MaterialTheme.typography.bodyMedium,
                    color = LocalArgosyTheme.current.textDim,
                    modifier = Modifier.padding(bottom = Dimens.spacingSm)
                )
                is PermissionsItem.Header -> PermissionTierHeader(
                    tier = item.tier,
                    modifier = Modifier.padding(top = Dimens.spacingSm)
                )
                is PermissionsItem.Row -> PermissionSettingsRow(
                    permission = item.permission,
                    permissions = permissions,
                    isFocused = uiState.focusedIndex == permissionsLayout.focusIndexOf(item, permissions),
                    onClick = { item.confirm(viewModel) }
                )
                is PermissionsItem.Sandbox -> {
                    val permission = item.permission
                    val missing = permissions.sandbox.missingFlags[permission]
                    val purpose = stringResource(permission.descriptionRes)
                    PermissionRow(
                        icon = permission.icon,
                        title = stringResource(permission.titleRes),
                        androidName = if (missing.isNullOrEmpty()) {
                            purpose
                        } else {
                            purpose + "\n" + stringResource(
                                R.string.settings_permissions_sandbox_fix,
                                FlatpakOverrideCommand.of(missing)
                            )
                        },
                        state = if (permissions.sandbox.granted[permission] ?: true) {
                            PermissionRowState.GRANTED
                        } else {
                            PermissionRowState.MISSING
                        },
                        isFocused = uiState.focusedIndex == permissionsLayout.focusIndexOf(item, permissions),
                        onClick = { item.confirm(viewModel) }
                    )
                }
                PermissionsItem.StatusFooter -> Column {
                    Spacer(modifier = Modifier.height(Dimens.spacingMd))
                    Text(
                        text = stringResource(
                            R.string.settings_permissions_status_footer,
                            permissions.grantedCount,
                            permissions.totalCount
                        ),
                        style = MaterialTheme.typography.bodySmall,
                        color = if (permissions.allGranted) {
                            MaterialTheme.colorScheme.primary
                        } else {
                            MaterialTheme.colorScheme.onSurfaceVariant
                        }
                    )
                }
            }
        }
    }
}

@Composable
private fun PermissionSettingsRow(
    permission: ArgosyPermission,
    permissions: PermissionsState,
    isFocused: Boolean,
    onClick: () -> Unit
) {
    val isPrivileged = permission == ArgosyPermission.PRIVILEGED_ACCESS
    val title = if (isPrivileged) {
        stringResource(permission.titleRes, permissions.privilegedRoute?.productName.orEmpty())
    } else {
        stringResource(permission.titleRes)
    }
    val secondLine = permission.androidNameRes?.let { stringResource(it) }
        ?: stringResource(permissions.privilegedReach.cardDescriptionRes)
    PermissionRow(
        icon = permission.icon,
        title = title,
        androidName = secondLine,
        state = permissions.snapshot.of(permission).rowState,
        isFocused = isFocused,
        onClick = onClick
    )
}
