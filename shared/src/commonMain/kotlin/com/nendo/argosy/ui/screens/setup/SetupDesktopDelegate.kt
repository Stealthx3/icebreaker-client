package com.nendo.argosy.ui.screens.setup

import com.nendo.argosy.data.emulator.HostFolderAccess
import com.nendo.argosy.data.model.SandboxPermission
import com.nendo.argosy.data.model.SteamShortcutAvailability
import com.nendo.argosy.data.model.SteamShortcutOperation
import com.nendo.argosy.data.platform.defaultRomStorageBase
import com.nendo.argosy.data.preferences.DisplayProfile
import com.nendo.argosy.data.preferences.UserPreferencesRepository
import com.nendo.argosy.platform.DisplayProfileDetection
import com.nendo.argosy.platform.SandboxPermissions
import com.nendo.argosy.platform.SteamShortcuts
import com.nendo.argosy.ui.input.HapticFeedbackManager
import com.nendo.argosy.ui.input.HapticPattern
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import javax.inject.Inject

/**
 * The setup pages only a desktop run has: the display profile, the Flatpak permissions, the
 * emulators Argosy manages and the Add to Steam offer. Idle on Android.
 */
class SetupDesktopDelegate @Inject constructor(
    private val preferencesRepository: UserPreferencesRepository,
    private val sandboxPermissions: SandboxPermissions,
    private val hostFolderAccess: HostFolderAccess,
    private val steamShortcuts: SteamShortcuts,
    private val hapticManager: HapticFeedbackManager
) {
    private val _state = MutableStateFlow(SetupDesktopState())
    val state: StateFlow<SetupDesktopState> = _state.asStateFlow()

    private lateinit var scope: CoroutineScope

    fun bind(scope: CoroutineScope) {
        this.scope = scope
        if (sandboxPermissions.isSupported) refreshSandbox()
        if (steamShortcuts.isSupported) loadSteamOffer()
    }

    fun enter(page: SetupPage) {
        if (page == SetupPage.DISPLAY_PROFILE) loadDisplay() else refresh(page)
    }

    fun refresh(page: SetupPage) {
        when {
            page == SetupPage.PERMISSIONS && sandboxPermissions.isSupported -> refreshSandbox()
            page == SetupPage.EMULATORS && hostFolderAccess.isSupported -> refreshEmulators()
        }
    }

    private fun loadDisplay() {
        scope.launch {
            val prefs = preferencesRepository.userPreferences.first()
            val detected = withContext(Dispatchers.IO) { DisplayProfileDetection.detect() }
            val display = setupDisplayFrom(prefs.displayProfile, detected, DisplayProfileDetection.inGameMode()).copy(
                startFullScreen = prefs.startFullScreen,
                storedSafeArea = prefs.safeAreaPercent,
                storedUiScale = prefs.uiScale
            )
            _state.update { it.copy(display = display) }
        }
    }

    private fun refreshSandbox() {
        scope.launch {
            val report = sandboxPermissions.read()
            updateSandbox { it.copy(report = report) }
        }
    }

    private fun refreshEmulators() {
        scope.launch { readEmulators() }
    }

    private suspend fun readEmulators() {
        val folder = preferencesRepository.userPreferences.first().romStoragePath?.takeIf { it.isNotBlank() }
            ?: defaultRomStorageBase()?.absolutePath.orEmpty()
        val emulators = hostFolderAccess.emulators(folder)
        _state.update {
            it.copy(emulators = it.emulators.copy(gamesFolder = folder, emulators = emulators, loaded = true))
        }
    }

    private fun loadSteamOffer() {
        scope.launch {
            val status = withContext(Dispatchers.IO) { steamShortcuts.status() }
            val offered = status.availability == SteamShortcutAvailability.FOUND && !status.present
            updateSteam { it.copy(offered = offered) }
        }
    }

    /**
     * Confirm or tap on a desktop target. False when there is nothing to do.
     */
    fun activate(target: SetupTarget): Boolean = when (target) {
        is SetupTarget.DisplayCard -> {
            updateDisplay { it.copy(selected = target.profile) }
            true
        }
        is SetupTarget.DisplayRow -> {
            if (target.option == DisplayOption.FULL_SCREEN) setStartFullScreen(!_state.value.display.startFullScreen)
            target.option == DisplayOption.FULL_SCREEN
        }
        is SetupTarget.Sandbox -> requestSandboxGrant(target.permission)
        is SetupTarget.EmulatorAccess -> grantEmulator(target.appId)
        else -> false
    }

    /**
     * Moves [option] one step, [direction] being -1 or 1. False at the end of its range.
     */
    fun stepDisplay(option: DisplayOption, direction: Int): Boolean {
        val display = _state.value.display
        when (option) {
            DisplayOption.FULL_SCREEN -> {
                if (display.startFullScreen == direction > 0) return false
                setStartFullScreen(direction > 0)
            }
            DisplayOption.SAFE_AREA -> {
                val next = (display.safeAreaPercent + direction).coerceIn(0, DisplayProfile.MAX_SAFE_AREA_PERCENT)
                if (next == display.safeAreaPercent) return false
                updateDisplay { it.copy(safeAreaEdit = next) }
            }
            DisplayOption.UI_SCALE -> {
                val next = (display.uiScale + direction * SETUP_UI_SCALE_STEP)
                    .coerceIn(SETUP_UI_SCALE_MIN, SETUP_UI_SCALE_MAX)
                if (next == display.uiScale) return false
                updateDisplay { it.copy(uiScaleEdit = next) }
                scope.launch { preferencesRepository.setUiScale(next) }
            }
        }
        return true
    }

    private fun setStartFullScreen(fullScreen: Boolean) {
        updateDisplay { it.copy(startFullScreen = fullScreen) }
        scope.launch { preferencesRepository.setStartFullScreen(fullScreen) }
    }

    /**
     * Saves the selected profile, then what the person changed on the page: choosing a profile
     * writes its starting values. A profile that was already saved keeps its values.
     */
    suspend fun confirmDisplay() {
        val display = _state.value.display
        if (display.selected != display.stored) preferencesRepository.setDisplayProfile(display.selected)
        display.uiScaleEdit?.let { preferencesRepository.setUiScale(it) }
        if (display.selected == DisplayProfile.TV) {
            display.safeAreaEdit?.let { preferencesRepository.setSafeAreaPercent(it) }
        }
    }

    private fun requestSandboxGrant(permission: SandboxPermission): Boolean {
        val sandbox = _state.value.sandbox
        val grantable = sandbox.canGrant && permission !in sandbox.granted && sandbox.granting == null &&
            !sandbox.report.missingFlags[permission].isNullOrEmpty()
        if (grantable) updateSandbox { it.copy(confirming = permission, failed = false) }
        return grantable
    }

    fun cancelSandboxGrant() = updateSandbox { it.copy(confirming = null) }

    fun confirmSandboxGrant() {
        val sandbox = _state.value.sandbox
        val permission = sandbox.confirming ?: return
        val flags = sandbox.report.missingFlags[permission].orEmpty()
        updateSandbox { it.copy(confirming = null, granting = permission) }
        scope.launch {
            val success = sandboxPermissions.grant(permission, flags)
            updateSandbox {
                it.copy(
                    granted = if (success) it.granted + permission else it.granted,
                    granting = null,
                    failed = !success
                )
            }
        }
    }

    private fun grantEmulator(appId: String): Boolean {
        val current = _state.value.emulators
        val emulator = current.emulators.firstOrNull { it.appId == appId } ?: return false
        if (emulator.granted || current.granting != null) return false
        _state.update { it.copy(emulators = it.emulators.copy(granting = appId)) }
        scope.launch {
            if (!hostFolderAccess.grant(appId, current.gamesFolder)) hapticManager.vibrate(HapticPattern.BOUNDARY_HIT)
            readEmulators()
            _state.update { it.copy(emulators = it.emulators.copy(granting = null)) }
        }
        return true
    }

    /**
     * The first press asks the person to quit Steam, the second adds the shortcut.
     */
    fun pressSteamOffer() {
        val steam = _state.value.steam
        if (!steam.open || steam.busy) return
        if (!steam.confirming) {
            updateSteam { it.copy(confirming = true, result = null) }
            return
        }
        updateSteam { it.copy(busy = true) }
        scope.launch {
            val outcome = withContext(Dispatchers.IO) { steamShortcuts.run(SteamShortcutOperation.ADD) }
            updateSteam { it.copy(busy = false, confirming = false, result = outcome.success) }
        }
    }

    private fun updateDisplay(change: (SetupDisplayState) -> SetupDisplayState) =
        _state.update { it.copy(display = change(it.display)) }

    private fun updateSandbox(change: (SetupSandboxState) -> SetupSandboxState) =
        _state.update { it.copy(sandbox = change(it.sandbox)) }

    private fun updateSteam(change: (SetupSteamState) -> SetupSteamState) =
        _state.update { it.copy(steam = change(it.steam)) }
}
