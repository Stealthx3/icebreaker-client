package com.nendo.argosy.ui.audio

import com.nendo.argosy.platform.PlatformContext as Context
import com.nendo.argosy.platform.startActivity
import com.nendo.argosy.platform.getApplicationInfo
import com.nendo.argosy.platform.getApplicationLabel
import com.nendo.argosy.platform.applicationContext
import com.nendo.argosy.platform.packageName
import com.nendo.argosy.platform.getSystemService
import com.nendo.argosy.platform.getExternalFilesDir
import com.nendo.argosy.platform.externalCacheDir
import com.nendo.argosy.platform.dataDir
import com.nendo.argosy.platform.packageManager
import com.nendo.argosy.platform.getPackageInfo
import com.nendo.argosy.platform.getLaunchIntentForPackage
import com.nendo.argosy.platform.addFlags
import com.nendo.argosy.platform.versionName
import com.nendo.argosy.platform.assets
import com.nendo.argosy.platform.contentResolver
import com.nendo.argosy.platform.getSharedPreferences
import com.nendo.argosy.platform.list
import com.nendo.argosy.platform.open
import com.nendo.argosy.platform.cacheDir
import com.nendo.argosy.platform.filesDir
import com.nendo.argosy.platform.getQuantityString
import com.nendo.argosy.platform.getString
import com.nendo.argosy.platform.resources
import com.nendo.argosy.data.emulator.ActiveSession
import com.nendo.argosy.data.emulator.EmulatorRegistry
import com.nendo.argosy.data.emulator.setGameSessionMusicPlaying
import com.nendo.argosy.data.emulator.PlaySessionTracker
import com.nendo.argosy.data.permissions.PermissionRegistry
import com.nendo.argosy.data.preferences.UserPreferencesRepository
import com.nendo.argosy.domain.model.ArgosyPermission
import com.nendo.argosy.domain.model.PermissionAvailability
import com.nendo.argosy.di.ApplicationContext
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.time.Instant
import javax.inject.Inject
import javax.inject.Singleton

/**
 * Feeds each game session to [AmbientAudioManager] once, as it opens, and keeps the session
 * notification's mediaPlayback type in step with music playing through the game.
 */
@Singleton
class GameSessionAudioCoordinator @Inject constructor(
    @ApplicationContext private val context: Context,
    private val playSessionTracker: PlaySessionTracker,
    private val preferencesRepository: UserPreferencesRepository,
    private val permissionRegistry: PermissionRegistry,
    private val ambientAudioManager: AmbientAudioManager
) {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private var started = false

    fun start() {
        if (started) return
        started = true
        scope.launch {
            playSessionTracker.activeSession
                .map { session -> session?.let { SessionIdentity(it) } }
                .distinctUntilChanged()
                .collectLatest { identity ->
                    ambientAudioManager.setGameSession(identity?.let { audioFor(it) })
                }
        }
        scope.launch {
            combine(
                playSessionTracker.activeSession.map { it != null },
                ambientAudioManager.playback.map { it.isPlaying }
            ) { inSession, playing -> inSession && playing }
                .distinctUntilChanged()
                .collect { setGameSessionMusicPlaying(context, it) }
        }
    }

    private suspend fun audioFor(identity: SessionIdentity): GameSessionAudio {
        val prefs = preferencesRepository.userPreferences.first()
        return withContext(Dispatchers.IO) {
            GameSessionAudio(
                isBuiltIn = identity.isBuiltIn,
                canDrawOverlays = isGranted(ArgosyPermission.DISPLAY_OVERLAY),
                externalQuickPanelEnabled = prefs.quickPanelInEmulators && !identity.isStream,
                accessibilityServiceEnabled = isGranted(ArgosyPermission.ACCESSIBILITY),
                musicVolumePercent = prefs.ambientAudioGameVolume
            )
        }
    }

    private fun isGranted(permission: ArgosyPermission): Boolean =
        permissionRegistry.availabilityOf(permission) == PermissionAvailability.GRANTED

    private data class SessionIdentity(
        val startTime: Instant,
        val isBuiltIn: Boolean,
        val isStream: Boolean
    ) {
        constructor(session: ActiveSession) : this(
            startTime = session.startTime,
            isBuiltIn = session.emulatorPackage == EmulatorRegistry.BUILTIN_PACKAGE,
            isStream = session.isStream
        )
    }
}
