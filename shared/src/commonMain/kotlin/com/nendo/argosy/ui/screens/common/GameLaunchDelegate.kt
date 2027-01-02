package com.nendo.argosy.ui.screens.common

import com.nendo.argosy.platform.PlatformApplication as Application
import com.nendo.argosy.platform.startActivity
import com.nendo.argosy.platform.applicationContext
import com.nendo.argosy.platform.cacheDir
import com.nendo.argosy.platform.contentResolver
import com.nendo.argosy.platform.filesDir
import com.nendo.argosy.platform.getSharedPreferences
import com.nendo.argosy.platform.getString
import com.nendo.argosy.platform.packageName
import com.nendo.argosy.platform.resources
import com.nendo.argosy.platform.PlatformIntentType as Intent
import com.nendo.argosy.platform.className
import com.nendo.argosy.platform.action
import com.nendo.argosy.platform.addFlags
import com.nendo.argosy.platform.data
import com.nendo.argosy.platform.flags
import com.nendo.argosy.platform.putExtra
import com.nendo.argosy.platform.component
import com.nendo.argosy.platform.`package`
import com.nendo.argosy.platform.getStringExtra
import com.nendo.argosy.platform.PlatformIntent
import com.nendo.argosy.data.emulator.EmulatorRegistry
import com.nendo.argosy.data.emulator.EmulatorResolver
import com.nendo.argosy.data.emulator.GameLauncher
import com.nendo.argosy.data.emulator.LaunchOrigin
import com.nendo.argosy.data.emulator.LaunchProgressTracker
import com.nendo.argosy.data.emulator.LaunchResult
import com.nendo.argosy.data.emulator.PlaySessionTracker
import com.nendo.argosy.data.emulator.SavePathRegistry
import com.nendo.argosy.data.emulator.SessionEndResult
import com.nendo.argosy.data.preferences.UserPreferencesRepository
import com.nendo.argosy.data.repository.GameRepository
import com.nendo.argosy.data.repository.HardcoreResolutionChoice
import com.nendo.argosy.data.repository.SaveCacheManager
import com.nendo.argosy.data.repository.SaveSyncRepository
import com.nendo.argosy.data.repository.SaveSyncResult
import com.nendo.argosy.data.sync.Gated
import com.nendo.argosy.data.sync.SaveSendGate
import com.nendo.argosy.domain.model.LaunchPromptOption
import com.nendo.argosy.domain.model.LaunchStep
import com.nendo.argosy.domain.model.SnapshotConflictChoice
import com.nendo.argosy.domain.model.SyncProgress
import com.nendo.argosy.domain.usecase.game.LaunchGameUseCase
import com.nendo.argosy.domain.usecase.game.LaunchWithSyncUseCase
import com.nendo.argosy.ui.input.HapticFeedbackManager
import com.nendo.argosy.ui.input.HapticPattern
import com.nendo.argosy.libretro.LaunchMode
import com.nendo.argosy.libretro.LibretroActivity
import com.nendo.argosy.core.input.controllerIdOf
import com.nendo.argosy.core.input.isPhysicalGamepad
import com.nendo.argosy.res.ArgosyR as R
import com.nendo.argosy.core.notification.NotificationManager
import com.nendo.argosy.core.notification.NotificationText
import com.nendo.argosy.core.notification.showError
import com.nendo.argosy.util.RootShell
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import javax.inject.Inject

class GameLaunchDelegate @Inject constructor(
    private val application: Application,
    private val gameRepository: GameRepository,
    private val emulatorResolver: EmulatorResolver,
    private val preferencesRepository: UserPreferencesRepository,
    private val launchGameUseCase: LaunchGameUseCase,
    private val launchWithSyncUseCase: LaunchWithSyncUseCase,
    private val playSessionTracker: PlaySessionTracker,
    private val gameLauncher: GameLauncher,
    private val hapticManager: HapticFeedbackManager,
    private val notificationManager: NotificationManager,
    private val sessionEndCoordinator: SessionEndCoordinator,
    private val saveSyncRepository: SaveSyncRepository,
    private val saveCacheManager: SaveCacheManager,
    private val activeSaveRepository: com.nendo.argosy.data.repository.ActiveSaveRepository,
    private val variantResolver: com.nendo.argosy.data.emulator.VariantResolver,
    private val emulatorSaveConfigRepository: com.nendo.argosy.data.repository.EmulatorSaveConfigRepository,
    private val retroAchievementsRepository: com.nendo.argosy.data.repository.RetroAchievementsRepository,
    private val getUnifiedSavesUseCase: com.nendo.argosy.domain.usecase.save.GetUnifiedSavesUseCase,
    private val launchProgressTracker: LaunchProgressTracker,
    private val launchHandoff: LaunchHandoff,
    private val resolveSnapshotConflict: com.nendo.argosy.domain.usecase.savechannel.ResolveSnapshotConflictUseCase,
    private val connectedControllerTracker: com.nendo.argosy.core.input.ConnectedControllerTracker,
    private val preLaunchRecapStep: PreLaunchRecapStep,
    private val backgroundGameLaunch: BackgroundGameLaunch
) {
    companion object {
        private const val EMULATOR_KILL_DELAY_MS = 500L
        private const val SESSION_END_WAIT_MS = 30_000L
        private val HARDCORE_CONFLICT_OPTIONS = listOf(
            LaunchPromptOption.KEEP_HARDCORE,
            LaunchPromptOption.DOWNGRADE_TO_CASUAL,
            LaunchPromptOption.SKIP_HARDCORE_SAVE
        )
        private val LOCAL_MODIFIED_OPTIONS = listOf(
            LaunchPromptOption.APPLY_LOCAL,
            LaunchPromptOption.RESTORE_SERVER
        )
        private val RESTORE_FAILED_OPTIONS = listOf(
            LaunchPromptOption.RESTORE_SERVER,
            LaunchPromptOption.LAUNCH_WITHOUT_SYNC
        )
        private val STILL_SENDING_OPTIONS = listOf(
            LaunchPromptOption.TRY_AGAIN,
            LaunchPromptOption.LAUNCH_WITHOUT_SYNC
        )
        private val SNAPSHOT_CONFLICT_OPTIONS = listOf(
            LaunchPromptOption.KEEP_MINE,
            LaunchPromptOption.TAKE_THEIRS,
            LaunchPromptOption.BRANCH_LOCAL,
            LaunchPromptOption.REVERT_LOCAL
        )
    }

    /**
     * Whether the active save is hardcore, resolved over the unified cache+server view so a
     * server-only cloud save (the common freshly-synced case) is not missed. Requires an active row
     * for the current owner: the unified entry pool is not owner-scoped, so resolving with no
     * coordinates would fall through to the newest save across all owners. Feeds the launch-mode
     * [LaunchMode.RESUME_HARDCORE] decision.
     */
    private suspend fun isActiveSaveHardcore(gameId: Long): Boolean {
        val activeRow = activeSaveRepository.getActiveRow(gameId) ?: return false
        return getUnifiedSavesUseCase.resolveActive(
            gameId = gameId,
            activeChannel = activeRow.channelName,
            activeSaveTimestamp = activeRow.cachedAt.toEpochMilli(),
            includeServer = com.nendo.argosy.util.NetworkUtils.isOnline(application)
        )?.isHardcore == true
    }

    /**
     * "Default to Hardcore": a built-in game resumes in hardcore by default when the setting is on
     * and RetroAchievements is signed in. Centralized here so every launch entry point (home,
     * library, game detail, dual-screen) honors it uniformly. Requires the game to actually have
     * achievements: hardcore mode disables save states, rewind, and cheats regardless of whether an
     * RA session resolves, so forcing it on an achievement-less game only removes features (and its
     * hardcore-tagged save would then ratchet future resumes into hardcore).
     */
    private suspend fun shouldDefaultToHardcore(
        emulatorPackage: String?,
        game: com.nendo.argosy.data.local.entity.GameEntity
    ): Boolean =
        emulatorPackage == EmulatorRegistry.BUILTIN_PACKAGE &&
            game.achievementCount > 0 &&
            preferencesRepository.getBuiltinEmulatorSettings().first().defaultToHardcore == "hardcore" &&
            retroAchievementsRepository.isLoggedIn()

    val syncOverlayState: StateFlow<SyncOverlayState?> = sessionEndCoordinator.syncOverlayState

    val sessionEndRunning: Flow<Boolean> = combine(
        sessionEndCoordinator.sessionEndRunning,
        playSessionTracker.sessionEnding
    ) { coordinating, ending -> coordinating || ending }

    private val _discPickerState = MutableStateFlow<DiscPickerState?>(null)
    val discPickerState: StateFlow<DiscPickerState?> = _discPickerState.asStateFlow()

    private val _variantPickerState = MutableStateFlow<VariantPickerState?>(null)
    val variantPickerState: StateFlow<VariantPickerState?> = _variantPickerState.asStateFlow()


    private val _memcardPickerState = MutableStateFlow<MemcardPickerState?>(null)
    val memcardPickerState: StateFlow<MemcardPickerState?> = _memcardPickerState.asStateFlow()

    val isSyncing: Boolean get() = syncOverlayState.value != null

    private val isSessionEnding: Boolean
        get() = sessionEndCoordinator.sessionEndRunning.value || playSessionTracker.sessionEnding.value

    val isSessionEndBusy: Boolean get() = isSyncing || isSessionEnding

    private var _onLaunchFailed: (() -> Unit)? = null

    private suspend fun emulatorClearedForLaunch(
        ticket: LaunchProgressTracker.Ticket,
        emulatorPackage: String?,
        alreadyStopped: String?,
        noTrackedSession: Boolean
    ): Boolean {
        if (emulatorPackage == null || emulatorPackage == alreadyStopped) return true
        if (emulatorPackage == application.packageName) return true
        if (emulatorPackage == EmulatorRegistry.BUILTIN_PACKAGE) {
            return when (backgroundGameLaunch.clearForLaunch(ticket, emulatorPackage)) {
                BackgroundGameLaunch.Clear.CANCELLED -> false
                BackgroundGameLaunch.Clear.CLOSED -> {
                    delay(EMULATOR_KILL_DELAY_MS)
                    true
                }
                BackgroundGameLaunch.Clear.NOT_RUNNING -> true
            }
        }
        val requiresKill = noTrackedSession && emulatorResolver.resolveEmulatorId(emulatorPackage)
            ?.let { EmulatorRegistry.getById(it) }?.launchConfig?.requiresEmulatorKill == true
        if (!requiresKill && !withContext(Dispatchers.IO) { RootShell.isAvailable }) return true
        if (!requiresKill) {
            when (backgroundGameLaunch.clearForLaunch(ticket, emulatorPackage)) {
                BackgroundGameLaunch.Clear.CANCELLED -> return false
                BackgroundGameLaunch.Clear.CLOSED -> {
                    delay(EMULATOR_KILL_DELAY_MS)
                    return true
                }
                BackgroundGameLaunch.Clear.NOT_RUNNING -> Unit
            }
        }
        com.nendo.argosy.util.PlatformLog.d("GameLaunchDelegate", "Force-stopping $emulatorPackage before launch (requiresKill=$requiresKill)")
        gameLauncher.forceStopEmulator(emulatorPackage)
        delay(EMULATOR_KILL_DELAY_MS)
        return true
    }

    private suspend fun evictSessionReturningStopped(session: com.nendo.argosy.data.emulator.ActiveSession): String? {
        endSessionAndAwaitConflictAnswer()
        if (backgroundGameLaunch.keepsAlive(session.emulatorPackage)) {
            backgroundGameLaunch.remember(session)
            return null
        }
        gameLauncher.forceStopEmulator(session.emulatorPackage)
        delay(EMULATOR_KILL_DELAY_MS)
        return session.emulatorPackage
    }

    private suspend fun tellAboutTwinnedCard(gameId: Long) {
        if (!saveSyncRepository.holdsTwinnedCard(gameId)) return
        com.nendo.argosy.ui.components.TwinnedCardNotice.tellOnce(gameId) { saveSyncRepository.twinnedCard(gameId) }
    }

    private suspend fun awaitSessionEndSettled(ticket: LaunchProgressTracker.Ticket, channelName: String?): Boolean {
        ticket.step(LaunchStep.Save(SyncProgress.PreLaunch.CheckingSave(channelName)))
        combine(
            sessionEndRunning,
            playSessionTracker.pendingSessionConflict,
            launchProgressTracker.progress
        ) { running, conflict, shown ->
            (!running && conflict == null) || shown == null
        }.first { it }
        return !ticket.isCancelled
    }

    private suspend fun closeRunningGameFirst(ticket: LaunchProgressTracker.Ticket, channelName: String?): Boolean =
        when (gameLauncher.closeRunningGame()) {
            com.nendo.argosy.data.emulator.RunningGameClose.NOTHING_RUNNING -> true
            com.nendo.argosy.data.emulator.RunningGameClose.CLOSED -> {
                kotlinx.coroutines.withTimeoutOrNull(SESSION_END_WAIT_MS) { playSessionTracker.activeSession.first { it == null } }
                awaitSessionEndSettled(ticket, channelName)
            }
            com.nendo.argosy.data.emulator.RunningGameClose.STILL_RUNNING -> {
                com.nendo.argosy.util.PlatformLog.w("GameLaunchDelegate", "The running game did not close; the new launch is cancelled")
                notificationManager.showError(NotificationText.Res(R.string.notif_gamelaunch_close_running_game))
                false
            }
        }

    private suspend fun endSessionAndAwaitConflictAnswer(): SessionEndResult {
        val result = playSessionTracker.endSession()
        playSessionTracker.pendingSessionConflict.first { it == null }
        return result
    }

    fun launchGame(
        scope: CoroutineScope,
        gameId: Long,
        discId: Long? = null,
        channelName: String? = null,
        skipPreLaunchSync: Boolean = false,
        overrideLaunchMode: LaunchMode? = null,
        allowVariantPrompt: Boolean = true,
        origin: LaunchOrigin = LaunchOrigin.INTERNAL,
        start: GameStart,
        onLaunchFailed: () -> Unit = {}
    ) {
        if (isSyncing) {
            notificationManager.showError(NotificationText.Res(R.string.notif_gamelaunch_busy_syncing))
            onLaunchFailed()
            return
        }
        _onLaunchFailed = onLaunchFailed

        scope.launch {
            val game = gameRepository.getById(gameId) ?: run {
                onLaunchFailed()
                return@launch
            }
            val ticket = launchProgressTracker.begin(gameId, game.title) ?: run {
                com.nendo.argosy.util.PlatformLog.d("GameLaunchDelegate", "launchGame: another launch is in progress")
                notificationManager.showError(NotificationText.Res(R.string.notif_gamelaunch_busy_launching))
                onLaunchFailed()
                return@launch
            }
            try {
                if (isSessionEnding || playSessionTracker.pendingSessionConflict.value != null) {
                    if (!awaitSessionEndSettled(ticket, channelName) || isSyncing) {
                        onLaunchFailed()
                        return@launch
                    }
                }

                val activeSession = playSessionTracker.activeSession.value
                val sessionRequiresKill = activeSession?.let { session ->
                    val emuId = emulatorResolver.resolveEmulatorId(session.emulatorPackage)
                    emuId?.let { EmulatorRegistry.getById(it) }?.launchConfig?.requiresEmulatorKill == true
                } ?: false

                val resolvedVariantId = variantResolver.resolveVariant(game)?.id

                val canResume = !sessionRequiresKill && playSessionTracker.canResumeSession(gameId, resolvedVariantId)
                val emulatorPackage = emulatorResolver.getEmulatorPackageForGame(gameId, game.platformId, game.platformSlug)
                val evictsOwnSessionAlive = !canResume && !sessionRequiresKill && activeSession != null &&
                    activeSession.gameId == gameId && activeSession.emulatorPackage == emulatorPackage &&
                    backgroundGameLaunch.keepsAlive(activeSession.emulatorPackage)
                var liveInBackground = if (canResume || evictsOwnSessionAlive) null
                else backgroundGameLaunch.findLive(gameId, resolvedVariantId, emulatorPackage)

                if (!canResume && !evictsOwnSessionAlive && liveInBackground == null &&
                    !preLaunchRecapStep.run(ticket, gameId, game.title)
                ) {
                    onLaunchFailed()
                    return@launch
                }

                if ((sessionRequiresKill || (!canResume && activeSession != null)) && !closeRunningGameFirst(ticket, channelName)) {
                    onLaunchFailed()
                    return@launch
                }

                if (sessionRequiresKill) {
                    com.nendo.argosy.util.PlatformLog.d("GameLaunchDelegate", "Session requires emulator kill, ending before fresh launch")
                    endSessionAndAwaitConflictAnswer()
                    delay(EMULATOR_KILL_DELAY_MS)
                }

                var stoppedPackage: String? = null
                if (!canResume && activeSession != null && !sessionRequiresKill) {
                    com.nendo.argosy.util.PlatformLog.d("GameLaunchDelegate", "Evicting stale session for game ${activeSession.gameId} in ${activeSession.emulatorPackage}")
                    stoppedPackage = evictSessionReturningStopped(activeSession)
                }
                if (evictsOwnSessionAlive) {
                    liveInBackground = backgroundGameLaunch.findLive(gameId, resolvedVariantId, emulatorPackage)
                }

                if (canResume) {
                    val result = launchGameUseCase(gameId, discId, forResume = true, variantFileId = resolvedVariantId, allowVariantPrompt = false, prefetchedGame = game, sessionAtWindow = true)
                    dispatchPrimaryLaunchResult(result, ticket, channelName, discId, overrideLaunchMode, origin, start, onLaunchFailed)
                    return@launch
                }

                if (liveInBackground != null) {
                    when (backgroundGameLaunch.resume(ticket, game, liveInBackground, origin)) {
                        BackgroundGameLaunch.Resume.RESUMED -> return@launch
                        BackgroundGameLaunch.Resume.CANCELLED -> {
                            onLaunchFailed()
                            return@launch
                        }
                        BackgroundGameLaunch.Resume.FRESH_LAUNCH -> delay(EMULATOR_KILL_DELAY_MS)
                    }
                }

                val emulatorId = emulatorPackage?.let { emulatorResolver.resolveEmulatorId(it) }
                if (!emulatorClearedForLaunch(ticket, emulatorPackage, stoppedPackage, noTrackedSession = activeSession == null)) {
                    onLaunchFailed()
                    return@launch
                }
                tellAboutTwinnedCard(gameId)
                val prefs = preferencesRepository.preferences.first()
                val canSync = resolvedVariantId == null && emulatorId != null && SavePathRegistry.canSyncWithSettings(
                    emulatorId,
                    prefs.saveSyncEnabled
                )
                com.nendo.argosy.util.PlatformLog.d("GameLaunchDelegate", "launchGame: emulatorPackage=$emulatorPackage, emulatorId=$emulatorId, canSync=$canSync")

                if (canSync) {
                    ticket.step(LaunchStep.Save(SyncProgress.PreLaunch.CheckingSave(channelName)))
                }

                var hardcoreConflictInfo: SyncProgress.HardcoreConflict? = null
                var hardcoreConflictChoice: HardcoreConflictChoice? = null
                var localModifiedInfo: SyncProgress.LocalModified? = null
                var localModifiedChoice: LocalModifiedChoice? = null
                var snapshotConflictChoice: SnapshotConflictChoice? = null

                launchWithSyncUseCase.invokeWithProgress(gameId, channelName, skipPreLaunchSync || resolvedVariantId != null).collect { progress ->
                    if (canSync && progress != SyncProgress.Skipped && progress != SyncProgress.Idle) {
                        when (progress) {
                            is SyncProgress.HardcoreConflict -> {
                                hardcoreConflictInfo = progress
                                hardcoreConflictChoice = when (ticket.ask(progress, HARDCORE_CONFLICT_OPTIONS)) {
                                    LaunchPromptOption.KEEP_HARDCORE -> HardcoreConflictChoice.KEEP_HARDCORE
                                    LaunchPromptOption.DOWNGRADE_TO_CASUAL -> HardcoreConflictChoice.DOWNGRADE_TO_CASUAL
                                    LaunchPromptOption.SKIP_HARDCORE_SAVE -> HardcoreConflictChoice.KEEP_LOCAL
                                    else -> null
                                }
                                com.nendo.argosy.util.PlatformLog.d("GameLaunchDelegate", "Hardcore conflict resolved: $hardcoreConflictChoice")
                            }
                            is SyncProgress.LocalModified -> if (progress.snapshotConflict) {
                                localModifiedInfo = progress
                                snapshotConflictChoice = when (ticket.ask(progress, SNAPSHOT_CONFLICT_OPTIONS)) {
                                    LaunchPromptOption.KEEP_MINE -> SnapshotConflictChoice.MINE
                                    LaunchPromptOption.TAKE_THEIRS -> SnapshotConflictChoice.THEIRS
                                    LaunchPromptOption.BRANCH_LOCAL -> SnapshotConflictChoice.BRANCH
                                    LaunchPromptOption.REVERT_LOCAL -> SnapshotConflictChoice.REVERT
                                    else -> null
                                }
                            } else {
                                val rommId = game.rommId
                                val options = if (progress.restoreFailed) RESTORE_FAILED_OPTIONS else LOCAL_MODIFIED_OPTIONS
                                var shown = rommId?.let { saveSyncRepository.offeringNewest(it, progress) } ?: progress
                                while (true) {
                                    localModifiedInfo = shown
                                    localModifiedChoice = when (ticket.ask(shown, options)) {
                                        LaunchPromptOption.APPLY_LOCAL -> LocalModifiedChoice.KEEP_LOCAL
                                        LaunchPromptOption.RESTORE_SERVER -> LocalModifiedChoice.RESTORE_SELECTED
                                        LaunchPromptOption.LAUNCH_WITHOUT_SYNC -> LocalModifiedChoice.LAUNCH_WITHOUT_SYNC
                                        else -> null
                                    }
                                    if (localModifiedChoice != LocalModifiedChoice.KEEP_LOCAL || rommId == null) break
                                    val newer = saveSyncRepository.offeringNewest(rommId, shown, afterKeepingLocal = true)
                                    if (newer == shown) break
                                    shown = newer
                                }
                                com.nendo.argosy.util.PlatformLog.d("GameLaunchDelegate", "LocalModified resolved: $localModifiedChoice")
                            }
                            else -> ticket.step(LaunchStep.Save(progress))
                        }
                    }
                }
                if (ticket.isCancelled) {
                    onLaunchFailed()
                    return@launch
                }

                if (hardcoreConflictInfo != null && hardcoreConflictChoice != null) {
                    val resolution = SaveSyncResult.NeedsHardcoreResolution(
                        tempFilePath = hardcoreConflictInfo!!.tempFilePath,
                        gameId = hardcoreConflictInfo!!.gameId,
                        gameName = hardcoreConflictInfo!!.gameName,
                        emulatorId = hardcoreConflictInfo!!.emulatorId,
                        targetPath = hardcoreConflictInfo!!.targetPath,
                        isFolderBased = hardcoreConflictInfo!!.isFolderBased,
                        channelName = hardcoreConflictInfo!!.channelName,
                        serverSaveId = hardcoreConflictInfo!!.serverSaveId
                    )
                    val repoChoice = when (hardcoreConflictChoice!!) {
                        HardcoreConflictChoice.KEEP_HARDCORE -> HardcoreResolutionChoice.KEEP_HARDCORE
                        HardcoreConflictChoice.DOWNGRADE_TO_CASUAL -> HardcoreResolutionChoice.DOWNGRADE_TO_CASUAL
                        HardcoreConflictChoice.KEEP_LOCAL -> HardcoreResolutionChoice.KEEP_LOCAL
                    }
                    when (carryOutHardcoreAnswer(ticket, resolution, repoChoice)) {
                        HardcoreAnswer.CARRIED_OUT -> Unit
                        HardcoreAnswer.PLAY_NOW -> hardcoreConflictChoice = HardcoreConflictChoice.KEEP_LOCAL
                        HardcoreAnswer.CANCELLED -> {
                            onLaunchFailed()
                            return@launch
                        }
                    }
                }

                val snapshotChoice = snapshotConflictChoice
                if (localModifiedInfo != null && snapshotChoice != null && emulatorId != null) {
                    resolveSnapshotConflict(gameId, emulatorId, localModifiedInfo!!.channelName, snapshotChoice)
                }

                val answeredInfo = localModifiedInfo
                val answer = localModifiedChoice
                if (answeredInfo != null && answer != null && emulatorId != null &&
                    !carryOutAnswer(ticket, game, emulatorId, answeredInfo, answer)
                ) {
                    onLaunchFailed()
                    return@launch
                }

                if (ticket.isCancelled) {
                    onLaunchFailed()
                    return@launch
                }

                val launchMode = when {
                    !prefs.secureSaves -> overrideLaunchMode?.takeUnless { it.isHardcore }
                    hardcoreConflictChoice == HardcoreConflictChoice.KEEP_HARDCORE -> LaunchMode.RESUME_HARDCORE
                    overrideLaunchMode != null -> overrideLaunchMode
                    isActiveSaveHardcore(gameId) -> LaunchMode.RESUME_HARDCORE
                    shouldDefaultToHardcore(emulatorPackage, game) -> LaunchMode.RESUME_HARDCORE
                    else -> null
                }

                val result = launchGameUseCase(gameId, discId, variantFileId = resolvedVariantId, allowVariantPrompt = allowVariantPrompt, prefetchedGame = game, origin = origin, savesPrepared = true, sessionAtWindow = true)
                dispatchPrimaryLaunchResult(result, ticket, channelName, discId, launchMode, origin, start, onLaunchFailed)
            } finally {
                if (!ticket.isFinished) launchProgressTracker.finish(ticket, launched = false)
            }
        }
    }

    private enum class HardcoreAnswer { CARRIED_OUT, PLAY_NOW, CANCELLED }

    private suspend fun carryOutHardcoreAnswer(
        ticket: LaunchProgressTracker.Ticket,
        resolution: SaveSyncResult.NeedsHardcoreResolution,
        choice: HardcoreResolutionChoice
    ): HardcoreAnswer {
        while (true) {
            val outcome = SaveSendGate.answer(
                resolution.gameId,
                onWait = { ticket.step(LaunchStep.Save(SyncProgress.PreLaunch.WaitingForUpload(resolution.channelName))) }
            ) {
                val result = saveSyncRepository.resolveHardcoreConflict(resolution, choice)
                com.nendo.argosy.util.PlatformLog.d("GameLaunchDelegate", "Resolution result: $result")
                if (result is SaveSyncResult.Success) settleHardcoreAnswer(resolution, choice)
            }
            if (outcome is Gated.Done) return HardcoreAnswer.CARRIED_OUT
            val busy = SyncProgress.LocalModified(
                gameId = resolution.gameId,
                localSavePath = resolution.targetPath,
                channelName = resolution.channelName,
                serverSaveId = resolution.serverSaveId,
                stillSending = true
            )
            when (ticket.ask(busy, STILL_SENDING_OPTIONS)) {
                LaunchPromptOption.TRY_AGAIN -> Unit
                LaunchPromptOption.LAUNCH_WITHOUT_SYNC -> {
                    java.io.File(resolution.tempFilePath).delete()
                    return HardcoreAnswer.PLAY_NOW
                }
                else -> {
                    java.io.File(resolution.tempFilePath).delete()
                    return HardcoreAnswer.CANCELLED
                }
            }
        }
    }

    private suspend fun settleHardcoreAnswer(resolution: SaveSyncResult.NeedsHardcoreResolution, choice: HardcoreResolutionChoice) =
        when (choice) {
            HardcoreResolutionChoice.DOWNGRADE_TO_CASUAL -> saveSyncRepository.settleChosenServer(
                resolution.gameId, resolution.channelName, resolution.emulatorId, resolution.serverSaveId
            )
            HardcoreResolutionChoice.KEEP_HARDCORE -> saveSyncRepository.takeBackWaiting(resolution.gameId, resolution.channelName)
            HardcoreResolutionChoice.KEEP_LOCAL -> Unit
        }

    private sealed interface LaunchAnswer {
        data class Settled(val launches: Boolean) : LaunchAnswer
        data class AskAgain(val info: SyncProgress.LocalModified) : LaunchAnswer
    }

    private suspend fun useServerUnlessNewer(
        game: com.nendo.argosy.data.local.entity.GameEntity,
        emulatorId: String,
        info: SyncProgress.LocalModified
    ): LaunchAnswer {
        val rommId = game.rommId
        val own = if (rommId == null || info.serverSaveId == null) null else saveSyncRepository.ownUploadUnshown(
            info.gameId, rommId, emulatorId, info.channelName, info.serverSaveId,
            shownAt = info.ownUploadShownAt ?: info.localSave?.savedAt,
            shownPath = info.localSavePath
        )
        if (own == null) return LaunchAnswer.Settled(useOfferedSave(game, emulatorId, info))
        val uploadedAt = com.nendo.argosy.data.repository.SaveSyncApiClient.parseTimestamp(own.updatedAt)
        return LaunchAnswer.AskAgain(
            info.copy(ownUploadShownAt = uploadedAt, localSave = info.localSave?.copy(savedAt = uploadedAt))
        )
    }

    private suspend fun carryOutAnswer(
        ticket: LaunchProgressTracker.Ticket,
        game: com.nendo.argosy.data.local.entity.GameEntity,
        emulatorId: String,
        asked: SyncProgress.LocalModified,
        chosen: LocalModifiedChoice
    ): Boolean {
        var info = asked
        var choice = chosen
        while (true) {
            if (choice == LocalModifiedChoice.LAUNCH_WITHOUT_SYNC) {
                com.nendo.argosy.util.PlatformLog.d("GameLaunchDelegate", "User chose to launch with the save on disk; nothing uploaded")
                return true
            }
            val outcome = SaveSendGate.answer(
                info.gameId,
                onWait = { ticket.step(LaunchStep.Save(SyncProgress.PreLaunch.WaitingForUpload(info.channelName))) }
            ) {
                if (choice == LocalModifiedChoice.KEEP_LOCAL) LaunchAnswer.Settled(keepThisSave(game, emulatorId, info))
                else useServerUnlessNewer(game, emulatorId, info)
            }
            when (val answer = (outcome as? Gated.Done)?.value) {
                is LaunchAnswer.Settled -> return answer.launches
                is LaunchAnswer.AskAgain -> {
                    com.nendo.argosy.util.PlatformLog.d("GameLaunchDelegate", "This device uploaded a newer save of game ${info.gameId} than the question showed; asking again")
                    info = answer.info
                    choice = when (ticket.ask(info, LOCAL_MODIFIED_OPTIONS)) {
                        LaunchPromptOption.APPLY_LOCAL -> LocalModifiedChoice.KEEP_LOCAL
                        LaunchPromptOption.RESTORE_SERVER -> LocalModifiedChoice.RESTORE_SELECTED
                        LaunchPromptOption.LAUNCH_WITHOUT_SYNC -> LocalModifiedChoice.LAUNCH_WITHOUT_SYNC
                        else -> return false
                    }
                    continue
                }
                null -> Unit
            }
            com.nendo.argosy.util.PlatformLog.d("GameLaunchDelegate", "An earlier save of game ${info.gameId} is still being sent; $choice changed nothing")
            game.rommId?.let { rommId ->
                saveSyncRepository.keepChoiceOpen(info.gameId, rommId, emulatorId, info.channelName, info.localSavePath, info.serverSaveId)
            }
            when (ticket.ask(info.copy(stillSending = true), STILL_SENDING_OPTIONS)) {
                LaunchPromptOption.TRY_AGAIN -> Unit
                LaunchPromptOption.LAUNCH_WITHOUT_SYNC -> return true
                else -> return false
            }
        }
    }

    private fun chosenPath(info: SyncProgress.LocalModified): String? = info.localSavePath.takeIf {
        com.nendo.argosy.platform.PlatformFeatures.asksBeforeReplacingSaves && it.isNotEmpty()
    }

    private suspend fun keepThisSave(
        game: com.nendo.argosy.data.local.entity.GameEntity,
        emulatorId: String,
        info: SyncProgress.LocalModified
    ): Boolean {
        val gameId = info.gameId
        val chosenPath = chosenPath(info)
        com.nendo.argosy.util.PlatformLog.d("GameLaunchDelegate", "User chose to keep local save - caching and uploading as new authoritative version")
        val cacheResult = saveCacheManager.cacheCurrentSave(
            gameId = gameId,
            emulatorId = emulatorId,
            savePath = info.localSavePath,
            channelName = info.channelName
        )
        com.nendo.argosy.util.PlatformLog.d("GameLaunchDelegate", "Cache result after LocalModified keep: $cacheResult")
        when (cacheResult) {
            is SaveCacheManager.CacheResult.Created -> activeSaveRepository.activateCache(gameId, cacheResult.cacheId)
            is SaveCacheManager.CacheResult.Duplicate -> activeSaveRepository.activateCache(gameId, cacheResult.cacheId)
            else -> Unit
        }
        activeSaveRepository.setActiveSaveApplied(gameId, true)
        val rommId = game.rommId
        val uploadResult = if (rommId != null) {
            saveSyncRepository.uploadKeptLocal(
                gameId, rommId, emulatorId, info.channelName, info.localSavePath, chosenPath, info.serverSaveId
            )
        } else {
            saveSyncRepository.uploadSave(
                gameId = gameId,
                emulatorId = emulatorId,
                channelName = info.channelName,
                forceOverwrite = true,
                savePath = chosenPath
            ).also { saveSyncRepository.settleKeptLocal(gameId, emulatorId, info.channelName, info.serverSaveId) }
        }
        com.nendo.argosy.util.PlatformLog.d("GameLaunchDelegate", "Upload after LocalModified keep: $uploadResult")
        if (uploadResult is SaveSyncRepository.KeptLocalUpload.NewerOnServer && rommId != null) {
            saveSyncRepository.keepChoiceOpen(
                gameId, rommId, emulatorId, info.channelName, info.localSavePath, uploadResult.save.id
            )
            return false
        }
        chosenPath?.let { saveSyncRepository.alignCoreFolder(game, emulatorId, it) }
        return true
    }

    private suspend fun useOfferedSave(
        game: com.nendo.argosy.data.local.entity.GameEntity,
        emulatorId: String,
        info: SyncProgress.LocalModified
    ): Boolean {
        val gameId = info.gameId
        val chosenPath = chosenPath(info)
        com.nendo.argosy.util.PlatformLog.d("GameLaunchDelegate", "User chose to restore selected save - backing up local first")
        val offeredId = info.serverSaveId
        val usedKeptCopy = offeredId != null &&
            saveSyncRepository.useKeptCopy(game, emulatorId, info.channelName, info.localSavePath, offeredId)
        val backedUp = usedKeptCopy || saveCacheManager.cacheAsRollback(gameId, emulatorId, info.localSavePath).success ||
            !java.io.File(info.localSavePath).exists()
        val unsentActive = activeSaveRepository.getActiveRow(gameId)?.takeIf { info.serverSaveId == null && it.rommSaveId == null }
        val downloadResult = if (usedKeptCopy) {
            SaveSyncResult.Success()
        } else if (!backedUp) {
            SaveSyncResult.Error("The save on this computer could not be backed up")
        } else if (unsentActive != null) {
            if (saveSyncRepository.placeVersion(game, emulatorId, unsentActive, info.localSavePath)) SaveSyncResult.Success()
            else SaveSyncResult.Error("The kept save could not be put in place")
        } else {
            saveSyncRepository.downloadSave(
                gameId, emulatorId, info.channelName,
                knownServerSaveId = info.serverSaveId,
                targetPath = chosenPath
            )
        }
        com.nendo.argosy.util.PlatformLog.d("GameLaunchDelegate", "Download result after LocalModified restore: $downloadResult")
        if (downloadResult !is SaveSyncResult.Success) {
            game.rommId?.let { rommId ->
                saveSyncRepository.keepChoiceOpen(
                    gameId, rommId, emulatorId, info.channelName, info.localSavePath, info.serverSaveId
                )
            }
            com.nendo.argosy.data.sync.SaveFolderEvents.report(
                com.nendo.argosy.data.sync.SaveFolderEvent.NotFetched(game.title)
            )
            return false
        }
        if (unsentActive == null) saveSyncRepository.settleChosenServer(gameId, info.channelName)
        val rommId = game.rommId
        if (offeredId != null && rommId != null) {
            saveSyncRepository.makeChosenNewest(
                gameId, rommId, emulatorId, info.channelName, info.localSavePath, offeredId
            )
        }
        chosenPath?.let { saveSyncRepository.alignCoreFolder(game, emulatorId, it) }
        activeSaveRepository.setActiveSaveApplied(gameId, true)
        return true
    }

    private suspend fun dispatchPrimaryLaunchResult(
        result: LaunchResult,
        ticket: LaunchProgressTracker.Ticket,
        channelName: String?,
        discId: Long?,
        launchMode: LaunchMode?,
        origin: LaunchOrigin,
        start: GameStart,
        onLaunchFailed: () -> Unit
    ) {
        when (result) {
            is LaunchResult.Success -> launchHandoff.handOff(
                ticket,
                applyLaunchExtras(result.intent, launchMode, origin),
                start,
                result.session
            )
            is LaunchResult.SelectDisc -> {
                _discPickerState.value = DiscPickerState(
                    gameId = result.gameId,
                    discs = result.discs,
                    channelName = channelName,
                    launchMode = launchMode,
                    origin = origin,
                    start = start
                )
            }
            is LaunchResult.SelectVariant -> {
                val launchable = result.variants
                    .filter { it.fileId == null || it.isDownloaded }
                    .sortedBy { com.nendo.argosy.data.model.VariantCategory.fromKey(it.category).sortOrder }
                if (launchable.size <= 1) {
                    val retry = launchGameUseCase(result.gameId, discId, allowVariantPrompt = false, origin = origin, savesPrepared = true, sessionAtWindow = true)
                    dispatchPrimaryLaunchResult(retry, ticket, channelName, discId, launchMode, origin, start, onLaunchFailed)
                } else {
                    _variantPickerState.value = VariantPickerState(
                        gameId = result.gameId,
                        variants = launchable,
                        channelName = channelName,
                        launchMode = launchMode,
                        origin = origin,
                        start = start
                    )
                }
            }
            is LaunchResult.SelectMemcard -> {
                _memcardPickerState.value = MemcardPickerState(
                    gameId = result.gameId,
                    emulatorId = result.emulatorId,
                    platformName = result.platformName,
                    cards = result.cards,
                    channelName = channelName,
                    launchMode = launchMode,
                    origin = origin,
                    start = start
                )
            }
            else -> dispatchErrorResult(result, onLaunchFailed)
        }
    }

    private fun dispatchErrorResult(result: LaunchResult, onLaunchFailed: () -> Unit) {
        if (result is LaunchResult.Cancelled) {
            onLaunchFailed()
            return
        }
        hapticManager.vibrate(HapticPattern.ERROR)
        when (result) {
            is LaunchResult.NoEmulator -> notificationManager.showError(
                NotificationText.Res(R.string.notif_gamelaunch_no_emulator)
            )
            is LaunchResult.NoRomFile -> notificationManager.showError(
                NotificationText.Res(R.string.notif_gamelaunch_no_rom_file)
            )
            is LaunchResult.NoSteamLauncher -> notificationManager.showError(
                NotificationText.Res(when (result.reason) {
                    LaunchResult.NoSteamLauncher.Reason.CONFIGURED_MISSING -> R.string.notif_gamelaunch_no_steam_launcher
                    LaunchResult.NoSteamLauncher.Reason.NONE_INSTALLED -> R.string.notif_gamelaunch_no_steam_launcher_installed
                    LaunchResult.NoSteamLauncher.Reason.NO_REPORTED_REPLACEMENT -> R.string.notif_gamelaunch_steam_launcher_unavailable
                    LaunchResult.NoSteamLauncher.Reason.UPDATING -> R.string.notif_gamelaunch_steam_launcher_updating
                })
            )
            is LaunchResult.NoCore -> {
                val message = result.reason?.let {
                    NotificationText.Res(R.string.notif_gamelaunch_no_core_with_reason, listOf(result.platformSlug, it))
                } ?: NotificationText.Res(R.string.notif_gamelaunch_no_core_base, listOf(result.platformSlug))
                notificationManager.showError(message)
            }
            is LaunchResult.MissingDiscs -> {
                val discText = result.missingDiscNumbers.joinToString(", ")
                notificationManager.showError(
                    NotificationText.Res(R.string.notif_gamelaunch_missing_discs, listOf(discText))
                )
            }
            is LaunchResult.MissingBios -> notificationManager.showError(
                if (result.missingFileGroups.isNotEmpty()) {
                    NotificationText.Res(
                        R.string.notif_gamelaunch_missing_bios_files,
                        listOf(
                            result.platformName,
                            result.missingFileGroups.joinToString(", ") { it.joinToString(" / ") }
                        )
                    )
                } else {
                    NotificationText.Res(
                        R.string.notif_gamelaunch_missing_bios_folder,
                        listOf(result.platformName, result.missingFolder.orEmpty())
                    )
                }
            )
            is LaunchResult.NoScummVMGameId -> notificationManager.showError(
                NotificationText.Res(R.string.notif_gamelaunch_no_scummvm_id, listOf(result.gameName))
            )
            is LaunchResult.NoAndroidApp -> notificationManager.showError(
                NotificationText.Res(R.string.notif_gamelaunch_no_android_app, listOf(result.packageName))
            )
            is LaunchResult.Error -> notificationManager.showError(NotificationText.Raw(result.message))
            else -> { /* Success/SelectDisc/SelectVariant handled elsewhere */ }
        }
        onLaunchFailed()
    }

    private fun applyLaunchExtras(intent: Intent, launchMode: LaunchMode?, origin: LaunchOrigin): Intent {
        if (launchMode != null) intent.putExtra(LaunchMode.EXTRA_LAUNCH_MODE, launchMode.name)
        if (origin != LaunchOrigin.INTERNAL) intent.putExtra(LaunchOrigin.EXTRA_LAUNCH_ORIGIN, origin.name)
        if (intent.component?.className == LibretroActivity::class.java.name) {
            connectedControllerTracker.activeDevice()
                ?.takeIf { it.isPhysicalGamepad() }
                ?.let { pad ->
                    intent.putExtra(LibretroActivity.EXTRA_LAUNCH_CONTROLLER_ID, controllerIdOf(pad))
                }
        }
        return intent
    }

    fun selectDisc(scope: CoroutineScope, discPath: String) {
        val state = _discPickerState.value ?: return
        _discPickerState.value = null
        val onRefused = _onLaunchFailed ?: {}
        _onLaunchFailed = null

        scope.launch {
            continuePickedLaunch(state.gameId, onRefused = onRefused) { ticket ->
                val result = launchGameUseCase(
                    gameId = state.gameId,
                    selectedDiscPath = discPath,
                    origin = state.origin,
                    savesPrepared = true,
                    sessionAtWindow = true
                )
                when (result) {
                    is LaunchResult.Success -> launchHandoff.handOff(
                        ticket,
                        applyLaunchExtras(result.intent, state.launchMode, state.origin),
                        state.start,
                        result.session
                    )
                    LaunchResult.Cancelled -> Unit
                    is LaunchResult.Error -> notificationManager.showError(NotificationText.Raw(result.message))
                    else -> notificationManager.showError(NotificationText.Res(R.string.notif_gamelaunch_disc_launch_failed))
                }
            }
        }
    }

    private suspend fun continuePickedLaunch(
        gameId: Long,
        onRefused: () -> Unit,
        block: suspend (LaunchProgressTracker.Ticket) -> Unit
    ) {
        val ticket = launchProgressTracker.begin(gameId, gameRepository.getById(gameId)?.title) ?: run {
            onRefused()
            return
        }
        try {
            block(ticket)
        } finally {
            if (!ticket.isFinished) launchProgressTracker.finish(ticket, launched = false)
        }
    }

    fun dismissDiscPicker() {
        _discPickerState.value = null
        _onLaunchFailed?.invoke()
        _onLaunchFailed = null
    }

    fun selectVariant(scope: CoroutineScope, variantFileId: Long?) {
        val state = _variantPickerState.value ?: return
        _variantPickerState.value = null
        val onFailed = _onLaunchFailed ?: {}
        _onLaunchFailed = null

        scope.launch {
            continuePickedLaunch(state.gameId, onRefused = onFailed) { ticket ->
                val result = if (variantFileId != null) {
                    launchGameUseCase(gameId = state.gameId, variantFileId = variantFileId, origin = state.origin, savesPrepared = true, sessionAtWindow = true)
                } else {
                    launchGameUseCase(gameId = state.gameId, skipVariantPrompt = true, origin = state.origin, savesPrepared = true, sessionAtWindow = true)
                }
                dispatchPrimaryLaunchResult(result, ticket, state.channelName, null, state.launchMode, state.origin, state.start, onFailed)
            }
        }
    }

    fun dismissVariantPicker() {
        _variantPickerState.value = null
        _onLaunchFailed?.invoke()
        _onLaunchFailed = null
    }

    fun selectMemcard(scope: CoroutineScope, cardPath: String) {
        val state = _memcardPickerState.value ?: return
        _memcardPickerState.value = null
        val onRefused = _onLaunchFailed ?: {}
        _onLaunchFailed = null

        scope.launch {
            emulatorSaveConfigRepository.setMemcardPath(state.emulatorId, cardPath)
            continuePickedLaunch(state.gameId, onRefused = onRefused) { ticket ->
                val result = launchGameUseCase(
                    gameId = state.gameId,
                    origin = state.origin,
                    savesPrepared = true,
                    sessionAtWindow = true
                )
                when (result) {
                    is LaunchResult.Success -> launchHandoff.handOff(
                        ticket,
                        applyLaunchExtras(result.intent, state.launchMode, state.origin),
                        state.start,
                        result.session
                    )
                    LaunchResult.Cancelled -> Unit
                    is LaunchResult.Error -> notificationManager.showError(NotificationText.Raw(result.message))
                    else -> notificationManager.showError(NotificationText.Res(R.string.notif_gamelaunch_launch_failed))
                }
            }
        }
    }

    fun dismissMemcardPicker() {
        _memcardPickerState.value = null
        _onLaunchFailed?.invoke()
        _onLaunchFailed = null
    }

    fun launchSimple(
        scope: CoroutineScope,
        gameId: Long,
        discId: Long? = null,
        selectedDiscPath: String? = null,
        variantFileId: Long? = null,
        skipVariantPrompt: Boolean = false,
        allowVariantPrompt: Boolean = true,
        launchMode: LaunchMode? = null,
        origin: LaunchOrigin = LaunchOrigin.INTERNAL,
        callbacks: LaunchResultCallbacks
    ) {
        scope.launch {
            val game = gameRepository.getById(gameId)
            val ticket = launchProgressTracker.begin(game?.id, game?.title) ?: run {
                com.nendo.argosy.util.PlatformLog.d("GameLaunchDelegate", "launchSimple: another launch is in progress")
                callbacks.onLaunchFailed()
                return@launch
            }
            try {
                val continuesPickedLaunch = selectedDiscPath != null || variantFileId != null || skipVariantPrompt
                if (game != null && !continuesPickedLaunch && !preLaunchRecapStep.run(ticket, gameId, game.title)) {
                    callbacks.onLaunchFailed()
                    return@launch
                }
                if (playSessionTracker.activeSession.value != null && !closeRunningGameFirst(ticket, null)) {
                    callbacks.onLaunchFailed()
                    return@launch
                }
                val activeSession = playSessionTracker.activeSession.value
                val stoppedPackage = activeSession?.let {
                    com.nendo.argosy.util.PlatformLog.d("GameLaunchDelegate", "launchSimple: ending session for game ${it.gameId} before fresh launch")
                    evictSessionReturningStopped(it)
                }
                val cleared = game == null || emulatorClearedForLaunch(
                    ticket,
                    emulatorResolver.getEmulatorPackageForGame(game.id, game.platformId, game.platformSlug),
                    stoppedPackage,
                    noTrackedSession = activeSession == null
                )
                if (!cleared) {
                    callbacks.onLaunchFailed()
                    return@launch
                }
                val rememberedVariantId = if (variantFileId == null && !allowVariantPrompt) {
                    game?.let { variantResolver.resolveVariant(it)?.id }
                } else {
                    null
                }
                if (ticket.isCancelled) {
                    callbacks.onLaunchFailed()
                    return@launch
                }
                val result = launchGameUseCase(
                    gameId = gameId,
                    discId = discId,
                    selectedDiscPath = selectedDiscPath,
                    variantFileId = variantFileId ?: rememberedVariantId,
                    skipVariantPrompt = skipVariantPrompt,
                    allowVariantPrompt = allowVariantPrompt,
                    prefetchedGame = game,
                    origin = origin,
                    sessionAtWindow = true
                )
                dispatchSimpleResult(result, ticket, launchMode, origin, callbacks)
            } finally {
                if (!ticket.isFinished) launchProgressTracker.finish(ticket, launched = false)
            }
        }
    }

    private suspend fun dispatchSimpleResult(
        result: LaunchResult,
        ticket: LaunchProgressTracker.Ticket,
        launchMode: LaunchMode?,
        origin: LaunchOrigin,
        callbacks: LaunchResultCallbacks
    ) {
        when (result) {
            is LaunchResult.Success -> launchHandoff.handOff(
                ticket,
                applyLaunchExtras(result.intent, launchMode, origin),
                callbacks.start,
                result.session
            )
            is LaunchResult.SelectDisc -> {
                val handler = callbacks.onSelectDisc
                if (handler != null) handler(result.discs)
                else dispatchErrorResult(result, callbacks.onLaunchFailed)
            }
            is LaunchResult.SelectVariant -> {
                val handler = callbacks.onSelectVariant
                if (handler != null) handler(result.variants)
                else dispatchErrorResult(result, callbacks.onLaunchFailed)
            }
            is LaunchResult.SelectMemcard -> {
                _memcardPickerState.value = MemcardPickerState(
                    gameId = result.gameId,
                    emulatorId = result.emulatorId,
                    platformName = result.platformName,
                    cards = result.cards,
                    launchMode = launchMode,
                    origin = origin,
                    start = callbacks.start
                )
            }
            is LaunchResult.NoEmulator -> {
                val handler = callbacks.onNoEmulator
                if (handler != null) handler() else dispatchErrorResult(result, callbacks.onLaunchFailed)
            }
            is LaunchResult.NoCore -> {
                val handler = callbacks.onNoCore
                if (handler != null) handler() else dispatchErrorResult(result, callbacks.onLaunchFailed)
            }
            is LaunchResult.MissingDiscs -> {
                val handler = callbacks.onMissingDiscs
                if (handler != null) handler(result.missingDiscNumbers)
                else dispatchErrorResult(result, callbacks.onLaunchFailed)
            }
            else -> dispatchErrorResult(result, callbacks.onLaunchFailed)
        }
    }
}
