package com.nendo.argosy.ui.screens.setup

import com.nendo.argosy.data.model.EmulatorFolderAccess
import com.nendo.argosy.data.model.SandboxPermission
import com.nendo.argosy.data.model.SandboxPermissionReport
import com.nendo.argosy.data.preferences.DisplayProfile
import com.nendo.argosy.res.ArgosyR as R
import com.nendo.argosy.ui.screens.settings.components.PAIRING_CODE_LENGTH

const val SETUP_UI_SCALE_MIN = 50
const val SETUP_UI_SCALE_MAX = 150
const val SETUP_UI_SCALE_STEP = 5

enum class DisplayOption { FULL_SCREEN, SAFE_AREA, UI_SCALE }

/**
 * The Display page: the profile cards and the options under them. [stored] is the profile saved
 * before the page opened. [safeAreaEdit] and [uiScaleEdit] hold what the person set on the page;
 * until then both rows show the value the selected profile starts with, or the saved one while the
 * saved profile is selected.
 */
data class SetupDisplayState(
    val choices: List<DisplayProfile> = DisplayProfile.entries,
    val recommended: DisplayProfile? = null,
    val stored: DisplayProfile? = null,
    val selected: DisplayProfile = DisplayProfile.DESKTOP,
    val startFullScreen: Boolean = false,
    val storedSafeArea: Int? = null,
    val storedUiScale: Int? = null,
    val safeAreaEdit: Int? = null,
    val uiScaleEdit: Int? = null
) {
    val options: List<DisplayOption>
        get() = DisplayOption.entries.filter { it != DisplayOption.SAFE_AREA || selected == DisplayProfile.TV }

    val safeAreaPercent: Int
        get() = DisplayProfile.effectiveSafeArea(safeAreaEdit ?: storedSafeArea.takeIf { selected == stored }, selected)

    val uiScale: Int
        get() = uiScaleEdit ?: storedUiScale.takeIf { selected == stored } ?: selected.defaultUiScale
}

/**
 * The Display page's starting state: the saved profile, else the detected one, else Desktop, and
 * never Desktop in Steam Game Mode.
 */
fun setupDisplayFrom(stored: DisplayProfile?, detected: DisplayProfile?, gameMode: Boolean): SetupDisplayState =
    SetupDisplayState(
        choices = DisplayProfile.choices(gameMode),
        recommended = detected,
        stored = stored,
        selected = DisplayProfile.effective(stored, detected, gameMode)
    )

/**
 * The Flatpak permissions page. The sandbox sees a grant from the next launch only, so [granted]
 * keeps the ones given during this run. [confirming] is the grant waiting for the person's yes.
 */
data class SetupSandboxState(
    val report: SandboxPermissionReport = SandboxPermissionReport(),
    val granted: Set<SandboxPermission> = emptySet(),
    val confirming: SandboxPermission? = null,
    val granting: SandboxPermission? = null,
    val failed: Boolean = false
) {
    val missing: List<SandboxPermission>
        get() = SandboxPermission.entries.filter { report.granted[it] == false }

    val canGrant: Boolean
        get() = report.sandboxed && report.granted[SandboxPermission.HOST_ACCESS] == true
}

data class SetupEmulatorsState(
    val gamesFolder: String = "",
    val emulators: List<EmulatorFolderAccess> = emptyList(),
    val granting: String? = null,
    val loaded: Boolean = false
)

/**
 * The Add to Steam offer on the last page. The first press sets [confirming], the second adds the
 * shortcut; [result] null means it has not run.
 */
data class SetupSteamState(
    val offered: Boolean = false,
    val confirming: Boolean = false,
    val busy: Boolean = false,
    val result: Boolean? = null
) {
    val open: Boolean get() = offered && result != true
}

data class SetupDesktopState(
    val display: SetupDisplayState = SetupDisplayState(),
    val sandbox: SetupSandboxState = SetupSandboxState(),
    val emulators: SetupEmulatorsState = SetupEmulatorsState(),
    val steam: SetupSteamState = SetupSteamState()
)

/**
 * The pages of a desktop run. Games always come from a RomM server there, and no page covers a
 * permission, launcher role or second screen that only Android has.
 */
internal fun desktopSetupPlan(offers: SetupOffers): List<SetupPage> = buildList {
    add(SetupPage.WELCOME)
    add(SetupPage.DISPLAY_PROFILE)
    add(SetupPage.LIBRARY)
    if (offers.sandboxGrants) add(SetupPage.PERMISSIONS)
    add(SetupPage.FOLDERS)
    add(SetupPage.SAVE_SYNC)
    if (offers.platforms) add(SetupPage.PLATFORMS)
    add(SetupPage.EMULATORS)
    add(SetupPage.CONTROLLER)
    if (offers.buttonCheck) add(SetupPage.BUTTON_CHECK)
    addAll(CUSTOMIZATION_PAGES)
    add(SetupPage.DONE)
}

internal fun displayTargets(display: SetupDisplayState): List<SetupTarget> =
    display.choices.map<DisplayProfile, SetupTarget> { SetupTarget.DisplayCard(it) } +
        display.options.map { SetupTarget.DisplayRow(it) }

internal fun sandboxTargets(state: SetupUiState): List<SetupTarget>? =
    if (state.offers.desktop) state.desktop.sandbox.missing.map { SetupTarget.Sandbox(it) } else null

internal fun emulatorTargets(state: SetupUiState): List<SetupTarget> =
    state.desktop.emulators.emulators.map { SetupTarget.EmulatorAccess(it.appId) }

/**
 * The first Flatpak permission still to grant, or null when nothing is missing or Argosy cannot
 * grant it from inside the sandbox.
 */
internal fun sandboxFocus(state: SetupUiState): SetupTarget? {
    val sandbox = state.desktop.sandbox
    if (!state.offers.desktop || !sandbox.canGrant) return null
    return sandbox.missing.firstOrNull { it !in sandbox.granted }?.let { SetupTarget.Sandbox(it) }
}

internal fun emulatorFocus(state: SetupUiState): SetupTarget? =
    state.desktop.emulators.emulators.firstOrNull { !it.granted }?.let { SetupTarget.EmulatorAccess(it.appId) }

internal fun steamActions(state: SetupUiState): List<SetupActionSpec> {
    val steam = state.desktop.steam
    if (!steam.open) return emptyList()
    return listOf(
        SetupActionSpec(
            SetupActionId.ADD_TO_STEAM,
            if (steam.confirming) R.string.firstrun_complete_steam_confirm else R.string.firstrun_complete_steam_offer
        )
    )
}

/**
 * Where [move] takes focus on the Display page, or null at a boundary. The cards are one row,
 * entered on the selected card; the options run under it. Left and right on an option change its
 * value and never reach this.
 */
internal fun moveDisplayFocus(state: SetupUiState, move: SetupMove): SetupTarget? {
    val display = state.desktop.display
    return when (val current = focusedTarget(state)) {
        is SetupTarget.DisplayCard -> when (move) {
            SetupMove.UP -> null
            SetupMove.DOWN -> SetupTarget.DisplayRow(display.options.first())
            SetupMove.LEFT, SetupMove.RIGHT ->
                display.choices.getOrNull(display.choices.indexOf(current.profile) + move.dx)
                    ?.let { SetupTarget.DisplayCard(it) }
        }
        is SetupTarget.DisplayRow -> if (move == SetupMove.UP && current.option == display.options.first()) {
            SetupTarget.DisplayCard(display.selected)
        } else {
            moveFocus(state, move)
        }
        else -> moveFocus(state, move)
    }
}

/**
 * What Start activates on a desktop page, whatever is focused: the page's forward action, or null
 * while the page has nothing to continue with.
 */
internal fun setupNextTarget(state: SetupUiState): SetupTarget? {
    val ready = when (state.page) {
        SetupPage.LIBRARY -> librarySubmits(state.signIn)
        SetupPage.FOLDERS -> state.folders.selectedRomPath != null
        SetupPage.PLATFORMS -> !state.platforms.sortMenuOpen && !state.platforms.searchActive
        else -> true
    }
    return if (ready) primaryTarget(state) else null
}

private fun librarySubmits(signIn: RommSignInState): Boolean = when (signIn.view) {
    LibraryView.CHOICE, LibraryView.SIGNED_IN -> true
    LibraryView.ADDRESS -> signIn.url.isNotBlank() && !signIn.isConnecting
    LibraryView.PAIRING ->
        signIn.pairingCode.count { it != '-' && it != ' ' } == PAIRING_CODE_LENGTH && !signIn.isConnecting
    LibraryView.APPROVE -> false
}
