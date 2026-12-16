package com.nendo.argosy.ui.screens.setup

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.SportsEsports
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontFamily
import com.nendo.argosy.data.model.EmulatorFolderAccess
import com.nendo.argosy.data.model.SandboxPermission
import com.nendo.argosy.data.preferences.DisplayProfile
import com.nendo.argosy.res.ArgosyR as R
import com.nendo.argosy.res.stringResource
import com.nendo.argosy.ui.common.FlatpakOverrideCommand
import com.nendo.argosy.ui.common.descriptionRes
import com.nendo.argosy.ui.common.icon
import com.nendo.argosy.ui.common.titleRes
import com.nendo.argosy.ui.components.DisplayProfileCards
import com.nendo.argosy.ui.components.FocusedScroll
import com.nendo.argosy.ui.components.FooterHints
import com.nendo.argosy.ui.components.FooterSpacer
import com.nendo.argosy.ui.components.InputButton
import com.nendo.argosy.ui.components.PermissionRow
import com.nendo.argosy.ui.components.PermissionRowState
import com.nendo.argosy.ui.components.SliderPreference
import com.nendo.argosy.ui.components.SpindleScrollIndicator
import com.nendo.argosy.ui.components.SwitchPreference
import com.nendo.argosy.ui.primitives.ArgosyConfirmModalHost
import com.nendo.argosy.ui.primitives.ArgosyIndeterminateProgressBar
import com.nendo.argosy.ui.theme.Dimens
import com.nendo.argosy.ui.theme.LocalArgosyTheme

@Composable
private fun ColumnScope.IndicatedList(focusedIndex: Int, content: LazyListScope.() -> Unit) {
    val listState = rememberLazyListState()
    FocusedScroll(listState = listState, focusedIndex = focusedIndex)
    Row(modifier = Modifier.fillMaxWidth().weight(1f)) {
        SpindleScrollIndicator(listState, Modifier.padding(end = Dimens.spacingXs))
        LazyColumn(
            state = listState,
            modifier = Modifier.weight(1f),
            verticalArrangement = Arrangement.spacedBy(Dimens.listGap),
            content = content,
        )
    }
}

@Composable
private fun PageNote(text: String) {
    Text(
        text = text,
        style = MaterialTheme.typography.bodyMedium,
        color = LocalArgosyTheme.current.textDim,
        modifier = Modifier.padding(bottom = Dimens.spacingMd),
    )
}

@Composable
internal fun DisplayProfilePage(state: SetupUiState, viewModel: SetupViewModel) {
    val display = state.desktop.display
    val focus = focusedTarget(state)
    val focusedOption = (focus as? SetupTarget.DisplayRow)?.option
    SetupPageBody(state = state, viewModel = viewModel) {
        val focusedIndex = when (focus) {
            is SetupTarget.DisplayCard -> 0
            is SetupTarget.DisplayRow -> display.options.indexOf(focus.option) + 1
            else -> -1
        }
        IndicatedList(focusedIndex = focusedIndex) {
            item(key = "cards") {
                DisplayProfileCards(
                    selected = display.selected,
                    focused = (focus as? SetupTarget.DisplayCard)?.profile,
                    recommended = display.recommended,
                    onChoose = { viewModel.tap(SetupTarget.DisplayCard(it)) },
                    modifier = Modifier.fillMaxWidth().padding(bottom = Dimens.spacingMd),
                    options = display.choices,
                )
            }
            items(display.options, key = { it.name }) { option ->
                DisplayOptionRow(
                    option = option,
                    display = display,
                    focused = focusedOption == option,
                    onToggle = { viewModel.tap(SetupTarget.DisplayRow(option)) },
                    onAdjust = { viewModel.stepDisplayOption(option, it) },
                )
            }
        }
    }
}

@Composable
private fun DisplayOptionRow(
    option: DisplayOption,
    display: SetupDisplayState,
    focused: Boolean,
    onToggle: () -> Unit,
    onAdjust: (Int) -> Unit,
) {
    when (option) {
        DisplayOption.FULL_SCREEN -> SwitchPreference(
            title = stringResource(R.string.firstrun_display_setup_full_screen_title),
            subtitle = stringResource(R.string.firstrun_display_setup_full_screen_subtitle),
            isEnabled = display.startFullScreen,
            isFocused = focused,
            onToggle = { onToggle() },
        )
        DisplayOption.SAFE_AREA -> SliderPreference(
            title = stringResource(R.string.firstrun_display_setup_safe_area_title),
            value = display.safeAreaPercent,
            minValue = 0,
            maxValue = DisplayProfile.MAX_SAFE_AREA_PERCENT,
            isFocused = focused,
            suffix = "%",
            onAdjust = onAdjust,
        )
        DisplayOption.UI_SCALE -> SliderPreference(
            title = stringResource(R.string.firstrun_display_setup_ui_scale_title),
            value = display.uiScale,
            minValue = SETUP_UI_SCALE_MIN,
            maxValue = SETUP_UI_SCALE_MAX,
            isFocused = focused,
            step = SETUP_UI_SCALE_STEP,
            suffix = "%",
            onAdjust = onAdjust,
        )
    }
}

@Composable
internal fun SandboxPermissionsPage(state: SetupUiState, viewModel: SetupViewModel) {
    val sandbox = state.desktop.sandbox
    val focused = (focusedTarget(state) as? SetupTarget.Sandbox)?.permission
    val focusedFlags = focused?.takeIf { it !in sandbox.granted }?.let { sandbox.report.missingFlags[it] }
    SetupPageBody(
        state = state,
        viewModel = viewModel,
        context = if (focusedFlags.isNullOrEmpty()) null else ({ SandboxCommand(focusedFlags) }),
    ) {
        when {
            sandbox.failed -> PageNote(stringResource(R.string.settings_permissions_sandbox_grant_failed))
            sandbox.granted.isNotEmpty() -> PageNote(stringResource(R.string.settings_permissions_sandbox_restart))
        }
        IndicatedList(focusedIndex = sandbox.missing.indexOfFirst { it == focused }) {
            items(sandbox.missing, key = { it.name }) { permission ->
                PermissionRow(
                    icon = permission.icon,
                    title = stringResource(permission.titleRes),
                    androidName = stringResource(permission.descriptionRes),
                    state = sandbox.rowStateOf(permission),
                    isFocused = focused == permission,
                    onClick = { viewModel.tap(SetupTarget.Sandbox(permission)) },
                )
            }
        }
    }
}

private fun SetupSandboxState.rowStateOf(permission: SandboxPermission): PermissionRowState = when {
    granting == permission -> PermissionRowState.CHECKING
    permission in granted -> PermissionRowState.GRANTED
    else -> PermissionRowState.MISSING
}

@Composable
private fun SandboxCommand(flags: List<String>) {
    Text(
        text = stringResource(R.string.settings_permissions_sandbox_fix, FlatpakOverrideCommand.of(flags)),
        fontFamily = FontFamily.Monospace,
    )
}

/**
 * Asks before Argosy runs the override command that grants a Flatpak permission.
 */
@Composable
internal fun SandboxGrantModal(state: SetupUiState, viewModel: SetupViewModel) {
    val sandbox = state.desktop.sandbox
    val permission = sandbox.confirming ?: return
    ArgosyConfirmModalHost(
        visible = true,
        title = stringResource(R.string.settings_permissions_sandbox_grant_title, stringResource(permission.titleRes)),
        message = stringResource(
            R.string.settings_permissions_sandbox_grant_message,
            FlatpakOverrideCommand.of(sandbox.report.missingFlags[permission].orEmpty()),
        ),
        confirmLabel = stringResource(R.string.settings_permissions_sandbox_grant_confirm),
        onConfirm = viewModel::confirmSandboxGrant,
        onDismiss = viewModel::cancelSandboxGrant,
    )
}

@Composable
internal fun EmulatorsPage(state: SetupUiState, viewModel: SetupViewModel) {
    val page = state.desktop.emulators
    val focused = (focusedTarget(state) as? SetupTarget.EmulatorAccess)?.appId
    SetupPageBody(state = state, viewModel = viewModel) {
        when {
            !page.loaded -> ArgosyIndeterminateProgressBar(modifier = Modifier.fillMaxWidth())
            page.emulators.isEmpty() -> PageNote(stringResource(R.string.firstrun_permissions_no_flatpak_emulators))
            else -> {
                PageNote(stringResource(R.string.firstrun_permissions_folder_description, page.gamesFolder))
                IndicatedList(focusedIndex = page.emulators.indexOfFirst { it.appId == focused }) {
                    items(page.emulators, key = { it.appId }) { emulator ->
                        PermissionRow(
                            icon = Icons.Default.SportsEsports,
                            title = emulator.displayName,
                            androidName = emulator.appId,
                            state = page.rowStateOf(emulator),
                            isFocused = focused == emulator.appId,
                            onClick = { viewModel.tap(SetupTarget.EmulatorAccess(emulator.appId)) },
                        )
                    }
                }
            }
        }
    }
}

private fun SetupEmulatorsState.rowStateOf(emulator: EmulatorFolderAccess): PermissionRowState = when {
    granting == emulator.appId -> PermissionRowState.CHECKING
    emulator.granted -> PermissionRowState.GRANTED
    else -> PermissionRowState.MISSING
}

@Composable
internal fun SteamOfferNote(steam: SetupSteamState) {
    if (!steam.offered) return
    Column(modifier = Modifier.padding(top = Dimens.spacingMd)) {
        Text(
            text = stringResource(
                when (steam.result) {
                    true -> R.string.firstrun_complete_steam_added
                    false -> R.string.firstrun_complete_steam_failed
                    null -> R.string.firstrun_complete_steam_hint
                }
            ),
            style = MaterialTheme.typography.bodySmall,
            color = if (steam.result == true) LocalArgosyTheme.current.accentInk else LocalArgosyTheme.current.textDim,
        )
    }
}

/**
 * The hint bar every desktop setup page shows. Hints are clickable and run the same actions as
 * the buttons; the bar is gone while a button test or the keyboard owns the input.
 */
@Composable
internal fun SetupDesktopFooter(state: SetupUiState, viewModel: SetupViewModel) {
    val testing = state.page == SetupPage.BUTTON_CHECK && state.buttonCheck.testing
    if (!state.loaded || testing || state.openField != null) return
    val onPlatforms = state.page == SetupPage.PLATFORMS
    val listMenuOpen = onPlatforms && (state.platforms.sortMenuOpen || state.platforms.searchActive)
    val moveLabel = stringResource(R.string.firstrun_footer_move)
    val selectLabel = stringResource(R.string.firstrun_footer_select)
    val backLabel = stringResource(if (listMenuOpen) R.string.firstrun_footer_close else R.string.firstrun_footer_back)
    val toggleAllLabel = stringResource(R.string.firstrun_footer_toggle_all)
    val nextLabel = stringResource(R.string.firstrun_footer_next)
    val hints = buildList {
        if (state.page == SetupPage.BUTTON_CHECK || targetsFor(state).size > 1) add(InputButton.DPAD to moveLabel)
        add(InputButton.A to selectLabel)
        if (state.page != SetupPage.WELCOME) add(InputButton.B to backLabel)
        if (onPlatforms && !listMenuOpen) add(InputButton.X to toggleAllLabel)
        if (setupNextTarget(state) != null) add(InputButton.START to nextLabel)
    }
    FooterHints(
        hints = hints,
        onHintClick = { button ->
            when (button) {
                InputButton.A -> viewModel.confirm()
                InputButton.B -> viewModel.back()
                InputButton.X -> viewModel.toggleAllPlatforms()
                InputButton.START -> viewModel.startPress()
                else -> Unit
            }
        },
        forced = true,
    )
    FooterSpacer()
}
