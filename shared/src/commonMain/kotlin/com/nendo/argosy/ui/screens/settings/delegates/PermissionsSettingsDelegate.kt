package com.nendo.argosy.ui.screens.settings.delegates

import com.nendo.argosy.data.model.SandboxPermission
import com.nendo.argosy.util.SafeCoroutineScope
import com.nendo.argosy.platform.SandboxPermissions
import com.nendo.argosy.platform.PlatformManifest as Manifest
import com.nendo.argosy.platform.PlatformApplication as Application
import com.nendo.argosy.platform.applicationContext
import com.nendo.argosy.platform.cacheDir
import com.nendo.argosy.platform.contentResolver
import com.nendo.argosy.platform.filesDir
import com.nendo.argosy.platform.getSharedPreferences
import com.nendo.argosy.platform.getString
import com.nendo.argosy.platform.packageName
import com.nendo.argosy.platform.resources
import com.nendo.argosy.platform.startActivity
import com.nendo.argosy.platform.PlatformIntentType as Intent
import com.nendo.argosy.platform.action
import com.nendo.argosy.platform.addFlags
import com.nendo.argosy.platform.data
import com.nendo.argosy.platform.flags
import com.nendo.argosy.platform.putExtra
import com.nendo.argosy.platform.component
import com.nendo.argosy.platform.`package`
import com.nendo.argosy.platform.getStringExtra
import com.nendo.argosy.platform.className
import com.nendo.argosy.platform.PlatformIntent
import com.nendo.argosy.platform.PlatformPackageManagerConstants as PackageManager
import com.nendo.argosy.platform.PlatformUri as Uri
import com.nendo.argosy.platform.authority
import com.nendo.argosy.platform.encodedPath
import com.nendo.argosy.platform.getQueryParameter
import com.nendo.argosy.platform.host
import com.nendo.argosy.platform.lastPathSegment
import com.nendo.argosy.platform.path
import com.nendo.argosy.platform.pathSegments
import com.nendo.argosy.platform.queryParameterNames
import com.nendo.argosy.platform.scheme
import com.nendo.argosy.platform.PlatformUris
import com.nendo.argosy.platform.PlatformBuild as Build
import com.nendo.argosy.platform.PlatformSettings as Settings
import com.nendo.argosy.platform.PlatformContextCompat as ContextCompat
import com.nendo.argosy.platform.displayId
import com.nendo.argosy.data.access.PrivilegedAccess
import com.nendo.argosy.data.wallpaper.LockScreenScenes
import com.nendo.argosy.hardware.FanController
import com.nendo.argosy.platform.AccessibilityServiceState
import com.nendo.argosy.hardware.LEDController
import com.nendo.argosy.data.permissions.PermissionGrant
import com.nendo.argosy.data.permissions.PermissionRegistry
import com.nendo.argosy.data.permissions.PermissionWatch
import com.nendo.argosy.data.preferences.DisplayPreferencesRepository
import com.nendo.argosy.data.preferences.UserPreferencesRepository
import com.nendo.argosy.domain.model.ArgosyPermission
import com.nendo.argosy.domain.model.PermissionAvailability
import com.nendo.argosy.hardware.ScreenCaptureManager
import com.nendo.argosy.ui.screens.settings.PermissionsState
import com.nendo.argosy.util.Logger
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import javax.inject.Inject

class PermissionsSettingsDelegate @Inject constructor(
    private val application: Application,
    private val registry: PermissionRegistry,
    private val permissionWatch: PermissionWatch,
    private val screenCaptureManager: ScreenCaptureManager,
    private val displayPreferences: DisplayPreferencesRepository,
    private val sandboxPermissions: SandboxPermissions,
    private val preferencesRepository: UserPreferencesRepository,
    private val privilegedAccess: PrivilegedAccess
) {
    private val _state = MutableStateFlow(PermissionsState(sandboxSupported = sandboxPermissions.isSupported))
    private val sandboxScope = SafeCoroutineScope(Dispatchers.IO, "PermissionsSettingsDelegate")
    val state: StateFlow<PermissionsState> = _state.asStateFlow()

    private val _grantRequests = MutableSharedFlow<ArgosyPermission>(extraBufferCapacity = 1)
    val grantRequests: SharedFlow<ArgosyPermission> = _grantRequests.asSharedFlow()

    @Volatile private var lockScreenArt = true
    private var scope: CoroutineScope? = null

    fun observeLockScreenArt(scope: CoroutineScope) {
        this.scope = scope
        scope.launch {
            combine(
                displayPreferences.preferences.map { it.lockScreenArt }.distinctUntilChanged(),
                screenCaptureManager.hasPermission
            ) { art, _ -> art }.collect {
                lockScreenArt = it
                refreshPermissions()
            }
        }
    }

    fun requestSandboxGrant(permission: SandboxPermission) {
        val current = _state.value
        if (!current.canGrantSandbox || current.sandbox.missingFlags[permission].isNullOrEmpty()) return
        _state.update { it.copy(sandboxGrant = permission, sandboxGrantButtonIndex = 1, sandboxGrantFailed = false) }
    }

    fun moveSandboxGrantFocus(delta: Int) {
        _state.update { it.copy(sandboxGrantButtonIndex = (it.sandboxGrantButtonIndex + delta).coerceIn(0, 1)) }
    }

    fun cancelSandboxGrant() {
        _state.update { it.copy(sandboxGrant = null) }
    }

    fun confirmSandboxGrant() {
        val permission = _state.value.sandboxGrant ?: return
        val flags = _state.value.sandbox.missingFlags[permission].orEmpty()
        _state.update { it.copy(sandboxGrant = null) }
        sandboxScope.launch {
            val granted = sandboxPermissions.grant(permission, flags)
            _state.update {
                it.copy(
                    sandboxRestartNeeded = it.sandboxRestartNeeded || granted,
                    sandboxGrantFailed = !granted
                )
            }
        }
    }
    fun observePrivilegedAccess(scope: CoroutineScope) {
        scope.launch {
            privilegedAccess.state.collect { access ->
                _state.update { it.copy(privilegedRoute = access.route, privilegedReach = access.reach) }
                refreshPermissions()
            }
        }
    }

    fun refreshPermissions() {
        val target = scope ?: return
        val art = lockScreenArt
        if (sandboxPermissions.isSupported) {
            sandboxScope.launch {
                val report = sandboxPermissions.read()
                _state.update { it.copy(sandbox = report) }
            }
        }
        target.launch {
            val snapshot = withContext(Dispatchers.IO) { registry.snapshot(art) }
            _state.update { it.copy(snapshot = snapshot) }
        }
    }

    fun isAccessibilityEnabled(): Boolean =
        registry.availabilityOf(ArgosyPermission.ACCESSIBILITY) == PermissionAvailability.GRANTED

    /**
     * Acting on a permission row. A granted sync-required row while save sync is on raises the
     * save sync warning first; anything else goes straight to its grant action.
     */
    fun act(permission: ArgosyPermission) {
        val target = scope ?: return
        when (_state.value.snapshot.of(permission)) {
            PermissionAvailability.CHECKING, PermissionAvailability.UNAVAILABLE -> return
            PermissionAvailability.MISSING -> grant(permission)
            PermissionAvailability.GRANTED -> target.launch {
                val saveSyncEnabled = preferencesRepository.preferences.first().saveSyncEnabled
                if (permission.syncRequired && saveSyncEnabled) {
                    _state.update { it.copy(saveSyncWarning = permission) }
                } else {
                    grant(permission)
                }
            }
        }
    }

    fun dismissSaveSyncWarning() {
        _state.update { it.copy(saveSyncWarning = null) }
    }

    fun takeSaveSyncWarning(): ArgosyPermission? {
        val permission = _state.value.saveSyncWarning ?: return null
        _state.update { it.copy(saveSyncWarning = null) }
        return permission
    }

    fun grant(permission: ArgosyPermission) {
        if (_state.value.snapshot.isGranted(permission)) permissionWatch.expectChange(permission)
        _grantRequests.tryEmit(permission)
    }

    fun grantFor(permission: ArgosyPermission): PermissionGrant =
        registry.grantFor(permission, _state.value.snapshot.of(permission))

    fun grantOnRoot(permission: ArgosyPermission) {
        val target = scope ?: return
        target.launch {
            withContext(Dispatchers.IO) { registry.grantOnRoot(permission) }
            refreshPermissions()
        }
    }

    fun enablePrivilegedAccess() = privilegedAccess.enableOffered()

    fun openAccessibilitySettings() {
        val intent = registry.accessibilityScreen() ?: return
        try {
            application.startActivity(intent.addFlags(PlatformIntent.FLAG_ACTIVITY_NEW_TASK))
        } catch (e: Exception) {
            Logger.warn(TAG, "Accessibility settings did not open", e)
        }
    }

    private companion object {
        const val TAG = "PermissionsSettings"
    }
}
