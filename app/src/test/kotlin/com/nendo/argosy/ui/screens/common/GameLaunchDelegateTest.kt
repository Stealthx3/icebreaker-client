package com.nendo.argosy.ui.screens.common

import android.content.Context
import android.content.Intent
import android.os.Bundle
import com.nendo.argosy.DualScreenManager
import com.nendo.argosy.DualScreenManagerHolder
import com.nendo.argosy.data.emulator.ExternalSessionStart
import com.nendo.argosy.data.emulator.LaunchOrigin
import com.nendo.argosy.data.emulator.LaunchProgressTracker
import com.nendo.argosy.data.emulator.LaunchResult
import com.nendo.argosy.data.emulator.PlaySessionTracker
import com.nendo.argosy.data.emulator.SaveConflictEvent
import com.nendo.argosy.data.local.entity.GameEntity
import com.nendo.argosy.data.repository.GameRepository
import com.nendo.argosy.domain.model.LaunchProgress
import com.nendo.argosy.domain.model.LaunchStep
import com.nendo.argosy.domain.model.SyncProgress
import com.nendo.argosy.domain.usecase.game.LaunchGameUseCase
import com.nendo.argosy.ui.theme.generated.ComponentDefaults
import io.mockk.coEvery
import io.mockk.coVerify
import io.mockk.coVerifyOrder
import io.mockk.every
import io.mockk.mockk
import io.mockk.spyk
import io.mockk.verify
import io.mockk.verifyOrder
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.toList
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import java.time.Instant

class GameLaunchDelegateTest {

    private val holdMs = ComponentDefaults.LaunchOverlay.veilMs.toLong()
    private val gameId = 7L
    private val intent: Intent = mockk(relaxed = true)
    private val options: Bundle = mockk()
    private val game: GameEntity = mockk(relaxed = true)
    private val gameRepository: GameRepository = mockk(relaxed = true)
    private val launchGameUseCase: LaunchGameUseCase = mockk()
    private val playSessionTracker: PlaySessionTracker = mockk(relaxed = true)
    private val emulatorResolver: com.nendo.argosy.data.emulator.EmulatorResolver = mockk(relaxed = true)
    private val preLaunchRecapStep: PreLaunchRecapStep = mockk()
    private val resolver: EmulatorLaunchTargetResolver = mockk()
    private val manager: DualScreenManager = mockk()
    private val syncOverlayState = MutableStateFlow<SyncOverlayState?>(null)
    private val sessionEndRunning = MutableStateFlow(false)
    private val trackerSessionEnding = MutableStateFlow(false)
    private val sessionConflict = MutableStateFlow<SaveConflictEvent?>(null)
    private val sessionEndCoordinator: SessionEndCoordinator = mockk(relaxed = true)
    private val gameLauncher: com.nendo.argosy.data.emulator.GameLauncher = mockk(relaxed = true)
    private val activeSession = MutableStateFlow<com.nendo.argosy.data.emulator.ActiveSession?>(null)

    @Before
    fun setUp() {
        every { intent.component } returns null
        every { game.id } returns gameId
        every { game.title } returns "Game"
        coEvery { gameRepository.getById(gameId) } returns game
        every { playSessionTracker.activeSession } returns activeSession
        coEvery { gameLauncher.closeRunningGame() } returns com.nendo.argosy.data.emulator.RunningGameClose.NOTHING_RUNNING
        every { playSessionTracker.sessionEnding } returns trackerSessionEnding
        every { playSessionTracker.pendingSessionConflict } returns sessionConflict
        coEvery { emulatorResolver.getEmulatorPackageForGame(any(), any(), any()) } returns null
        coEvery { preLaunchRecapStep.run(any(), any(), any()) } returns true
        coEvery { resolver.launchOptionsFor(gameId, any(), any()) } returns options
        every { manager.startGame(any()) } returns Result.success(Unit)
        coEvery { saveSync.offeringNewest(any(), any(), any()) } answers { secondArg() }
        coEvery { saveSync.ownUploadUnshown(any(), any(), any(), any(), any(), any(), any()) } returns null
        DualScreenManagerHolder.instance = manager
        every { sessionEndCoordinator.syncOverlayState } returns syncOverlayState
        every { sessionEndCoordinator.sessionEndRunning } returns sessionEndRunning
    }

    @After
    fun tearDown() {
        DualScreenManagerHolder.instance = null
    }

    private fun TestScope.tracker() = spyk(LaunchProgressTracker(backgroundScope))

    private fun TestScope.router() = GameStartRouter(mockk<Context>(relaxed = true), resolver, playSessionTracker, backgroundScope)

    private fun useCaseReturns(result: LaunchResult) {
        coEvery {
            launchGameUseCase(any(), any(), any(), any(), any(), any(), any(), any(), any(), any(), any())
        } returns result
    }

    private val launchWithSync: com.nendo.argosy.domain.usecase.game.LaunchWithSyncUseCase = mockk(relaxed = true)
    private val preferences: com.nendo.argosy.data.preferences.UserPreferencesRepository = mockk(relaxed = true)
    private val saveSync: com.nendo.argosy.data.repository.SaveSyncRepository = mockk(relaxed = true)
    private val saveCache: com.nendo.argosy.data.repository.SaveCacheManager = mockk(relaxed = true)
    private val activeSaves: com.nendo.argosy.data.repository.ActiveSaveRepository = mockk(relaxed = true)

    private fun delegate(tracker: LaunchProgressTracker, router: GameStartRouter) = GameLaunchDelegate(
        application = mockk(relaxed = true),
        gameRepository = gameRepository,
        emulatorResolver = emulatorResolver,
        preferencesRepository = preferences,
        launchGameUseCase = launchGameUseCase,
        launchWithSyncUseCase = launchWithSync,
        playSessionTracker = playSessionTracker,
        gameLauncher = gameLauncher,
        hapticManager = mockk(relaxed = true),
        notificationManager = mockk(relaxed = true),
        sessionEndCoordinator = sessionEndCoordinator,
        saveSyncRepository = saveSync,
        saveCacheManager = saveCache,
        activeSaveRepository = activeSaves,
        variantResolver = mockk(relaxed = true) { coEvery { resolveVariant(any()) } returns null },
        emulatorSaveConfigRepository = mockk(relaxed = true),
        retroAchievementsRepository = mockk(relaxed = true),
        getUnifiedSavesUseCase = mockk(relaxed = true),
        launchProgressTracker = tracker,
        launchHandoff = LaunchHandoff(tracker, mockk(relaxed = true), router, playSessionTracker, holdMs),
        resolveSnapshotConflict = mockk(relaxed = true),
        connectedControllerTracker = mockk(relaxed = true),
        preLaunchRecapStep = preLaunchRecapStep,
        backgroundGameLaunch = mockk {
            coEvery { findLive(any(), any(), any()) } returns null
            coEvery { keepsAlive(any()) } returns false
            coEvery { clearForLaunch(any(), any()) } returns BackgroundGameLaunch.Clear.NOT_RUNNING
        }
    )

    private fun callbacks(onFailure: (Throwable) -> Unit = {}, onLaunchFailed: () -> Unit = {}) =
        LaunchResultCallbacks(
            start = GameStart(gameId, onFailure = onFailure),
            onLaunchFailed = onLaunchFailed
        )

    @Test
    fun `a successful launch publishes launching, requests the window once after the veil, and frees the tracker`() = runTest {
        useCaseReturns(LaunchResult.Success(intent))
        val tracker = tracker()
        val router = router()

        delegate(tracker, router).launchSimple(this, gameId, callbacks = callbacks())
        runCurrent()

        assertEquals(LaunchStep.Launching, tracker.progress.value?.step)
        verify(exactly = 0) { manager.startGame(any()) }

        advanceTimeBy(holdMs)
        runCurrent()

        verify(exactly = 1) { manager.startGame(GameLaunchRequest(intent, options)) }
        verify(exactly = 1) { tracker.finish(any(), true) }
        verify(exactly = 0) { tracker.finish(any(), false) }
        assertNotNull(tracker.begin(gameId, "Game"))
    }

    @Test
    fun `an external launch defers its session to the handoff, which starts it once the window is requested`() = runTest {
        val session = ExternalSessionStart(gameId, "org.citra.emu", null, null, LaunchOrigin.INTERNAL)
        useCaseReturns(LaunchResult.Success(intent, session = session))
        val tracker = tracker()
        val router = router()

        delegate(tracker, router).launchSimple(this, gameId, callbacks = callbacks())
        runCurrent()

        coVerify(exactly = 1) {
            launchGameUseCase(any(), any(), any(), any(), any(), any(), any(), any(), any(), any(), true)
        }
        verify(exactly = 0) { playSessionTracker.startSession(any(), any(), any(), any(), any(), any(), any(), any()) }

        advanceTimeBy(holdMs)
        runCurrent()

        verifyOrder {
            manager.startGame(GameLaunchRequest(intent, options))
            playSessionTracker.startSession(gameId, "org.citra.emu", null, false, true, false, null, LaunchOrigin.INTERNAL)
        }
        verify(exactly = 1) { playSessionTracker.startSession(any(), any(), any(), any(), any(), any(), any(), any()) }
    }

    @Test
    fun `a launch whose window fails to open clears at once and finishes its ticket once`() = runTest {
        val refusal = SecurityException("denied")
        every { manager.startGame(any()) } returns Result.failure(refusal)
        useCaseReturns(LaunchResult.Success(intent))
        val tracker = tracker()
        val router = router()
        var failure: Throwable? = null

        delegate(tracker, router).launchSimple(this, gameId, callbacks = callbacks(onFailure = { failure = it }))
        advanceTimeBy(holdMs)
        runCurrent()

        assertSame(refusal, failure)
        assertNull(tracker.progress.value)
        assertNull(tracker.current)
        verify(exactly = 1) { tracker.finish(any(), any()) }
        assertNotNull(tracker.begin(gameId, "Game"))
    }

    @Test
    fun `a picked memory card continues under its own ticket, placed before launching is published`() = runTest {
        val tracker = tracker()
        val router = router()
        var stepWhenPlaced: LaunchStep? = LaunchStep.Launching
        coEvery { resolver.launchOptionsFor(gameId, any(), any()) } answers {
            stepWhenPlaced = tracker.progress.value?.step
            options
        }
        coEvery {
            launchGameUseCase(any(), any(), any(), any(), any(), any(), any(), any(), any(), any(), any())
        } returnsMany listOf(
            LaunchResult.SelectMemcard(gameId, "duckstation", "PlayStation", emptyList()),
            LaunchResult.Success(intent)
        )
        val delegate = delegate(tracker, router)

        delegate.launchSimple(this, gameId, callbacks = callbacks())
        runCurrent()
        assertNotNull(delegate.memcardPickerState.value)

        delegate.selectMemcard(this, "/cards/card1.mcd")
        runCurrent()

        assertNull(stepWhenPlaced)
        assertEquals(LaunchStep.Launching, tracker.progress.value?.step)
        coVerify(exactly = 2) { tracker.begin(gameId, "Game") }
        verify(exactly = 0) { manager.startGame(any()) }

        advanceTimeBy(holdMs)
        runCurrent()

        verify(exactly = 1) { manager.startGame(GameLaunchRequest(intent, options)) }
        verify(exactly = 1) { tracker.finish(any(), true) }
        assertNotNull(tracker.begin(gameId, "Game"))
    }

    @Test
    fun `a launch the use case refuses finishes its ticket once as not launched`() = runTest {
        useCaseReturns(LaunchResult.NoRomFile(null))
        val tracker = tracker()
        val router = router()
        var failedCalls = 0

        delegate(tracker, router).launchSimple(
            this,
            gameId,
            callbacks = callbacks(onLaunchFailed = { failedCalls++ })
        )
        advanceTimeBy(holdMs)
        runCurrent()

        assertEquals(1, failedCalls)
        assertNull(tracker.progress.value)
        assertNull(tracker.current)
        verify(exactly = 1) { tracker.finish(any(), false) }
        verify(exactly = 0) { tracker.finish(any(), true) }
        verify(exactly = 0) { manager.startGame(any()) }
    }

    private fun TestScope.launchGame(delegate: GameLaunchDelegate, onLaunchFailed: () -> Unit = {}) =
        delegate.launchGame(this, gameId, start = GameStart(gameId), onLaunchFailed = onLaunchFailed)

    private fun TestScope.recordSteps(tracker: LaunchProgressTracker): List<LaunchProgress?> {
        val values = mutableListOf<LaunchProgress?>()
        backgroundScope.launch(UnconfinedTestDispatcher(testScheduler)) { tracker.progress.toList(values) }
        return values
    }

    private val sessionEndWaitStep = LaunchStep.Save(SyncProgress.PreLaunch.CheckingSave(null))

    private val conflict = SaveConflictEvent(gameId, "mgba", null, Instant.EPOCH, Instant.EPOCH)

    @Test
    fun `a launch pressed while a session end runs shows the save step and continues when it ends`() = runTest {
        coEvery { preLaunchRecapStep.run(any(), any(), any()) } returns false
        sessionEndRunning.value = true
        val tracker = tracker()
        var failedCalls = 0

        launchGame(delegate(tracker, router()), onLaunchFailed = { failedCalls++ })
        runCurrent()

        assertEquals(sessionEndWaitStep, tracker.progress.value?.step)
        coVerify(exactly = 0) { preLaunchRecapStep.run(any(), any(), any()) }

        sessionEndRunning.value = false
        runCurrent()

        coVerify(exactly = 1) { preLaunchRecapStep.run(any(), gameId, "Game") }
        assertEquals(1, failedCalls)
    }

    @Test
    fun `a session-end conflict holds the waiting launch until it is answered`() = runTest {
        coEvery { preLaunchRecapStep.run(any(), any(), any()) } returns false
        sessionEndRunning.value = true
        val tracker = tracker()

        launchGame(delegate(tracker, router()))
        runCurrent()
        sessionConflict.value = conflict
        sessionEndRunning.value = false
        runCurrent()

        coVerify(exactly = 0) { preLaunchRecapStep.run(any(), any(), any()) }
        assertEquals(sessionEndWaitStep, tracker.progress.value?.step)

        sessionConflict.value = null
        runCurrent()

        coVerify(exactly = 1) { preLaunchRecapStep.run(any(), gameId, "Game") }
    }

    @Test
    fun `a launch pressed while the tracker ends the session waits for it`() = runTest {
        coEvery { preLaunchRecapStep.run(any(), any(), any()) } returns false
        trackerSessionEnding.value = true
        val tracker = tracker()

        launchGame(delegate(tracker, router()))
        runCurrent()

        assertEquals(sessionEndWaitStep, tracker.progress.value?.step)
        coVerify(exactly = 0) { preLaunchRecapStep.run(any(), any(), any()) }

        trackerSessionEnding.value = false
        runCurrent()

        coVerify(exactly = 1) { preLaunchRecapStep.run(any(), gameId, "Game") }
    }

    @Test
    fun `a conflict from the tracker's session end holds the launch until it is answered`() = runTest {
        coEvery { preLaunchRecapStep.run(any(), any(), any()) } returns false
        trackerSessionEnding.value = true
        val tracker = tracker()

        launchGame(delegate(tracker, router()))
        runCurrent()
        sessionConflict.value = conflict
        trackerSessionEnding.value = false
        runCurrent()

        coVerify(exactly = 0) { preLaunchRecapStep.run(any(), any(), any()) }
        assertEquals(sessionEndWaitStep, tracker.progress.value?.step)

        sessionConflict.value = null
        runCurrent()

        coVerify(exactly = 1) { preLaunchRecapStep.run(any(), gameId, "Game") }
    }

    @Test
    fun `a launch pressed with a session-end conflict unanswered waits for the answer`() = runTest {
        coEvery { preLaunchRecapStep.run(any(), any(), any()) } returns false
        sessionConflict.value = conflict
        val tracker = tracker()

        launchGame(delegate(tracker, router()))
        runCurrent()

        coVerify(exactly = 0) { preLaunchRecapStep.run(any(), any(), any()) }
        assertEquals(sessionEndWaitStep, tracker.progress.value?.step)

        sessionConflict.value = null
        runCurrent()

        coVerify(exactly = 1) { preLaunchRecapStep.run(any(), gameId, "Game") }
    }

    @Test
    fun `cancel while a session-end conflict is unanswered stops the waiting launch`() = runTest {
        sessionEndRunning.value = true
        val tracker = tracker()
        var failedCalls = 0

        launchGame(delegate(tracker, router()), onLaunchFailed = { failedCalls++ })
        runCurrent()
        sessionConflict.value = conflict
        sessionEndRunning.value = false
        runCurrent()
        assertTrue(tracker.cancel())
        runCurrent()

        assertEquals(1, failedCalls)
        coVerify(exactly = 0) { preLaunchRecapStep.run(any(), any(), any()) }
        assertNull(tracker.progress.value)
    }

    @Test
    fun `the session-end wait step names the save channel the launch plays`() = runTest {
        coEvery { preLaunchRecapStep.run(any(), any(), any()) } returns false
        sessionEndRunning.value = true
        val tracker = tracker()

        delegate(tracker, router()).launchGame(this, gameId, channelName = "Slot 2", start = GameStart(gameId))
        runCurrent()

        assertEquals(LaunchStep.Save(SyncProgress.PreLaunch.CheckingSave("Slot 2")), tracker.progress.value?.step)

        sessionEndRunning.value = false
        runCurrent()
    }

    @Test
    fun `a launch with no session end running publishes no wait step`() = runTest {
        coEvery { preLaunchRecapStep.run(any(), any(), any()) } returns false
        val tracker = tracker()
        val steps = recordSteps(tracker)

        launchGame(delegate(tracker, router()))
        runCurrent()

        assertTrue(steps.none { it?.step == sessionEndWaitStep })
        coVerify(exactly = 1) { preLaunchRecapStep.run(any(), gameId, "Game") }
    }

    @Test
    fun `cancel during the session-end wait stops the launch before the recap`() = runTest {
        sessionEndRunning.value = true
        val tracker = tracker()
        var failedCalls = 0

        launchGame(delegate(tracker, router()), onLaunchFailed = { failedCalls++ })
        runCurrent()
        assertTrue(tracker.cancel())
        runCurrent()

        assertEquals(1, failedCalls)
        coVerify(exactly = 0) { preLaunchRecapStep.run(any(), any(), any()) }
        assertNull(tracker.progress.value)
        assertTrue(sessionEndRunning.value)
        assertNotNull(tracker.begin(gameId, "Game"))
    }

    @Test
    fun `a running session end makes the delegate busy, which GameDetail Play refuses on`() = runTest {
        val delegate = delegate(tracker(), router())
        assertFalse(delegate.isSessionEndBusy)
        assertFalse(delegate.sessionEndRunning.first())

        sessionEndRunning.value = true

        assertTrue(delegate.isSessionEndBusy)
        assertTrue(delegate.sessionEndRunning.first())
        assertFalse(delegate.isSyncing)
    }

    @Test
    fun `a session end the tracker started makes the delegate busy`() = runTest {
        val delegate = delegate(tracker(), router())

        trackerSessionEnding.value = true

        assertTrue(delegate.isSessionEndBusy)
        assertTrue(delegate.sessionEndRunning.first())
        assertFalse(delegate.isSyncing)
    }

    @Test
    fun `a blocked prompt makes the delegate busy with no session end running`() = runTest {
        val delegate = delegate(tracker(), router())

        syncOverlayState.value = SyncOverlayState("Game", SyncProgress.BlockedReason.PermissionRequired())

        assertTrue(delegate.isSessionEndBusy)
        assertFalse(delegate.sessionEndRunning.first())
    }

    @Test
    fun `a blocked prompt still refuses the launch`() = runTest {
        syncOverlayState.value = SyncOverlayState("Game", SyncProgress.BlockedReason.PermissionRequired())
        val tracker = tracker()
        var failedCalls = 0

        launchGame(delegate(tracker, router()), onLaunchFailed = { failedCalls++ })
        runCurrent()

        assertEquals(1, failedCalls)
        coVerify(exactly = 0) { tracker.begin(any(), any()) }
        coVerify(exactly = 0) { preLaunchRecapStep.run(any(), any(), any()) }
    }

    @Test
    fun `a session end that raises a blocked prompt refuses the launch waiting on it`() = runTest {
        sessionEndRunning.value = true
        val tracker = tracker()
        var failedCalls = 0

        launchGame(delegate(tracker, router()), onLaunchFailed = { failedCalls++ })
        runCurrent()
        syncOverlayState.value = SyncOverlayState("Game", SyncProgress.BlockedReason.AccessDenied())
        sessionEndRunning.value = false
        runCurrent()

        assertEquals(1, failedCalls)
        coVerify(exactly = 0) { preLaunchRecapStep.run(any(), any(), any()) }
        assertNull(tracker.progress.value)
        verify(exactly = 1) { tracker.finish(any(), false) }
    }

    private var launchTracker: LaunchProgressTracker? = null

    private fun TestScope.launchChoosingTheServerSave(
        choice: SyncProgress = SyncProgress.LocalModified(gameId, "/saves/game.srm", "autosave", 60L),
        option: com.nendo.argosy.domain.model.LaunchPromptOption = com.nendo.argosy.domain.model.LaunchPromptOption.RESTORE_SERVER
    ): Boolean {
        every { preferences.preferences } returns MutableStateFlow(
            com.nendo.argosy.data.preferences.UserPreferences(saveSyncEnabled = true)
        )
        coEvery { emulatorResolver.getEmulatorPackageForGame(any(), any(), any()) } returns com.nendo.argosy.data.emulator.EmulatorRegistry.BUILTIN_PACKAGE
        every { emulatorResolver.resolveEmulatorId(any()) } returns com.nendo.argosy.data.emulator.EmulatorRegistry.BUILTIN_ID
        every { game.rommId } returns 100L
        every { launchWithSync.invokeWithProgress(any(), any(), any()) } returns kotlinx.coroutines.flow.flowOf(choice)
        coEvery { activeSaves.getActiveRow(gameId) } returns null
        useCaseReturns(LaunchResult.Success(intent))
        val tracker = tracker()
        launchTracker = tracker
        var failed = false
        delegate(tracker, router()).launchGame(this, gameId, start = GameStart(gameId, onFailure = {}), onLaunchFailed = { failed = true })
        runCurrent()
        tracker.answer(option)
        runCurrent()
        advanceTimeBy(holdMs)
        runCurrent()
        return failed
    }

    private fun TestScope.launchKeepingThisComputersSave(newerOnServer: Long?): List<Long?> {
        val choice = com.nendo.argosy.domain.model.SyncProgress.LocalModified(gameId, "/saves/game.srm", "autosave", 60L, hasTwoSaves = true)
        every { preferences.preferences } returns MutableStateFlow(
            com.nendo.argosy.data.preferences.UserPreferences(saveSyncEnabled = true, secureSaves = false)
        )
        coEvery { emulatorResolver.getEmulatorPackageForGame(any(), any(), any()) } returns com.nendo.argosy.data.emulator.EmulatorRegistry.BUILTIN_PACKAGE
        every { emulatorResolver.resolveEmulatorId(any()) } returns com.nendo.argosy.data.emulator.EmulatorRegistry.BUILTIN_ID
        every { game.rommId } returns 100L
        every { launchWithSync.invokeWithProgress(any(), any(), any()) } returns kotlinx.coroutines.flow.flowOf(choice)
        var checks = 0
        coEvery { saveSync.offeringNewest(100L, any(), any()) } answers {
            val shown = secondArg<com.nendo.argosy.domain.model.SyncProgress.LocalModified>()
            checks++
            if (checks == 2 && thirdArg<Boolean>() && newerOnServer != null) shown.copy(serverSaveId = newerOnServer) else shown
        }
        coEvery { saveSync.uploadKeptLocal(any(), any(), any(), any(), any(), any(), any()) } returns
            com.nendo.argosy.data.repository.SaveSyncRepository.KeptLocalUpload.Uploaded
        useCaseReturns(LaunchResult.Success(intent))
        val tracker = tracker()
        val asked = mutableListOf<Long?>()
        delegate(tracker, router()).launchGame(this, gameId, start = GameStart(gameId, onFailure = {}), onLaunchFailed = {})
        runCurrent()
        repeat(3) {
            val prompt = tracker.progress.value?.step as? com.nendo.argosy.domain.model.LaunchStep.Prompt ?: return@repeat
            asked += (prompt.conflict as com.nendo.argosy.domain.model.SyncProgress.LocalModified).serverSaveId
            tracker.answer(com.nendo.argosy.domain.model.LaunchPromptOption.APPLY_LOCAL)
            runCurrent()
        }
        advanceTimeBy(holdMs)
        runCurrent()
        return asked
    }

    @Test
    fun `keeping this computer's save asks again when RomM got a newer save meanwhile`() = runTest {
        assertEquals(listOf<Long?>(60L, 70L), launchKeepingThisComputersSave(newerOnServer = 70L))

        coVerify(exactly = 1) {
            saveSync.uploadKeptLocal(gameId, 100L, com.nendo.argosy.data.emulator.EmulatorRegistry.BUILTIN_ID, "autosave", "/saves/game.srm", any(), 70L)
        }
        coVerify(exactly = 0) { saveSync.uploadSave(any(), any(), any(), any(), any(), any(), any()) }
    }

    @Test
    fun `keeping this computer's save uploads it once when nothing newer came`() = runTest {
        assertEquals(listOf<Long?>(60L), launchKeepingThisComputersSave(newerOnServer = null))

        coVerify(exactly = 1) {
            saveSync.uploadKeptLocal(gameId, 100L, com.nendo.argosy.data.emulator.EmulatorRegistry.BUILTIN_ID, "autosave", "/saves/game.srm", any(), 60L)
        }
        coVerify(exactly = 0) { saveSync.uploadSave(any(), any(), any(), any(), any(), any(), any()) }
        verify(exactly = 1) { manager.startGame(any()) }
    }

    @Test
    fun `the game does not start when the chosen server save cannot be fetched`() = runTest {
        coEvery { saveSync.downloadSave(any(), any(), any(), any(), any(), any()) } returns
            com.nendo.argosy.data.repository.SaveSyncResult.Error("no network")

        assertTrue(launchChoosingTheServerSave())

        coVerify(exactly = 1) { saveSync.keepChoiceOpen(gameId, 100L, com.nendo.argosy.data.emulator.EmulatorRegistry.BUILTIN_ID, "autosave", "/saves/game.srm", 60L) }
        coVerify(exactly = 0) { saveSync.settleChosenServer(any(), any()) }
        verify(exactly = 0) { manager.startGame(any()) }
    }

    @Test
    fun `the game starts on the chosen server save once it is in place`() = runTest {
        coEvery { saveSync.downloadSave(any(), any(), any(), any(), any(), any()) } returns
            com.nendo.argosy.data.repository.SaveSyncResult.Success()

        assertEquals(false, launchChoosingTheServerSave())

        coVerify(exactly = 1) { saveSync.settleChosenServer(gameId, "autosave") }
        verify(exactly = 1) { manager.startGame(any()) }
    }

    @Test
    fun `the game starts on the copy kept here when the server lost the chosen save`() = runTest {
        coEvery { saveSync.useKeptCopy(game, any(), "autosave", "/saves/game.srm", 60L) } returns true

        assertEquals(false, launchChoosingTheServerSave())

        coVerify(exactly = 0) { saveSync.downloadSave(any(), any(), any(), any(), any(), any()) }
        coVerify(exactly = 1) { saveSync.settleChosenServer(gameId, "autosave") }
        verify(exactly = 1) { manager.startGame(any()) }
    }

    @Test
    fun `a save gone from the server stays on offer`() = runTest {
        coEvery { saveSync.downloadSave(any(), any(), any(), any(), any(), any()) } returns
            com.nendo.argosy.data.repository.SaveSyncResult.NoSaveFound

        assertTrue(launchChoosingTheServerSave())

        coVerify(exactly = 1) { saveSync.keepChoiceOpen(gameId, 100L, any(), "autosave", "/saves/game.srm", 60L) }
    }

    private fun TestScope.whileASaveIsOnItsWay(ofGame: Long, test: (land: () -> Unit) -> Unit) {
        val landed = kotlinx.coroutines.CompletableDeferred<Unit>()
        launch { com.nendo.argosy.data.sync.SaveSendGate.ifFree(ofGame) { landed.await() } }
        runCurrent()
        try {
            test { landed.complete(Unit); runCurrent() }
        } finally {
            landed.complete(Unit)
            runCurrent()
        }
    }

    private fun TestScope.waitOutTheLimit() {
        advanceTimeBy(com.nendo.argosy.data.sync.SaveSendGate.ANSWER_WAIT_MS + 1_000L)
        runCurrent()
    }

    private val stillSending get() =
        ((launchTracker?.progress?.value?.step as? LaunchStep.Prompt)?.conflict as? SyncProgress.LocalModified)?.stillSending == true

    @Test
    fun `the game can be played while an earlier save is still on its way, and nothing is decided`() = runTest {
        whileASaveIsOnItsWay(gameId) {
            launchChoosingTheServerSave()
            assertEquals(LaunchStep.Save(SyncProgress.PreLaunch.WaitingForUpload("autosave")), launchTracker?.progress?.value?.step)
            waitOutTheLimit()
            assertTrue(stillSending)

            launchTracker?.answer(com.nendo.argosy.domain.model.LaunchPromptOption.LAUNCH_WITHOUT_SYNC)
            runCurrent()
            advanceTimeBy(holdMs)
            runCurrent()
        }

        verify(exactly = 1) { manager.startGame(any()) }
        coVerify(exactly = 1) { saveSync.keepChoiceOpen(gameId, 100L, any(), "autosave", "/saves/game.srm", 60L) }
        coVerify(exactly = 0) { saveSync.useKeptCopy(any(), any(), any(), any(), any()) }
        coVerify(exactly = 0) { saveSync.downloadSave(any(), any(), any(), any(), any(), any()) }
        coVerify(exactly = 0) { saveSync.settleChosenServer(any(), any()) }
        coVerify(exactly = 0) { saveSync.uploadKeptLocal(any(), any(), any(), any(), any(), any(), any()) }
    }

    @Test
    fun `trying again carries out the same choice once the earlier save has landed`() = runTest {
        coEvery { saveSync.downloadSave(any(), any(), any(), any(), any(), any()) } returns
            com.nendo.argosy.data.repository.SaveSyncResult.Success()
        whileASaveIsOnItsWay(gameId) { land ->
            launchChoosingTheServerSave()
            waitOutTheLimit()
            assertTrue(stillSending)
            land()

            launchTracker?.answer(com.nendo.argosy.domain.model.LaunchPromptOption.TRY_AGAIN)
            runCurrent()
            advanceTimeBy(holdMs)
            runCurrent()
        }

        coVerify(exactly = 1) { saveSync.settleChosenServer(gameId, "autosave") }
        verify(exactly = 1) { manager.startGame(any()) }
    }

    @Test
    fun `another game's save on its way holds up neither the answer nor the start`() = runTest {
        coEvery { saveSync.downloadSave(any(), any(), any(), any(), any(), any()) } returns
            com.nendo.argosy.data.repository.SaveSyncResult.Success()
        whileASaveIsOnItsWay(gameId + 1) { launchChoosingTheServerSave() }

        coVerify(exactly = 1) { saveSync.settleChosenServer(gameId, "autosave") }
        verify(exactly = 1) { manager.startGame(any()) }
    }

    @Test
    fun `a running game that will not close cancels the new launch before any sync`() = runTest {
        useCaseReturns(LaunchResult.Success(intent))
        activeSession.value = com.nendo.argosy.data.emulator.ActiveSession(3L, Instant.EPOCH, "org.ppsspp.PPSSPP")
        coEvery { gameLauncher.closeRunningGame() } returns com.nendo.argosy.data.emulator.RunningGameClose.STILL_RUNNING
        var failed = false

        delegate(tracker(), router()).launchSimple(this, gameId, callbacks = callbacks(onLaunchFailed = { failed = true }))
        runCurrent()

        assertTrue(failed)
        coVerify(exactly = 0) { playSessionTracker.endSession(any(), any()) }
        coVerify(exactly = 0) { launchGameUseCase(any(), any(), any(), any(), any(), any(), any(), any(), any(), any(), any()) }
    }

    @Test
    fun `a running game is closed and its session ended before the new game launches`() = runTest {
        useCaseReturns(LaunchResult.Success(intent))
        activeSession.value = com.nendo.argosy.data.emulator.ActiveSession(3L, Instant.EPOCH, "org.ppsspp.PPSSPP")
        coEvery { gameLauncher.closeRunningGame() } answers {
            activeSession.value = null
            com.nendo.argosy.data.emulator.RunningGameClose.CLOSED
        }

        delegate(tracker(), router()).launchSimple(this, gameId, callbacks = callbacks())
        runCurrent()

        coVerifyOrder {
            gameLauncher.closeRunningGame()
            launchGameUseCase(any(), any(), any(), any(), any(), any(), any(), any(), any(), any(), any())
        }
        coVerify(exactly = 0) { playSessionTracker.endSession(any(), any()) }
    }

    @Test
    fun `the new launch waits for the closed game's sync and then for its save question`() = runTest {
        useCaseReturns(LaunchResult.Success(intent))
        activeSession.value = com.nendo.argosy.data.emulator.ActiveSession(3L, Instant.EPOCH, "org.ppsspp.PPSSPP")
        coEvery { gameLauncher.closeRunningGame() } answers {
            trackerSessionEnding.value = true
            activeSession.value = null
            com.nendo.argosy.data.emulator.RunningGameClose.CLOSED
        }
        fun launches(times: Int) = coVerify(exactly = times) {
            launchGameUseCase(any(), any(), any(), any(), any(), any(), any(), any(), any(), any(), any())
        }

        delegate(tracker(), router()).launchSimple(this, gameId, callbacks = callbacks())
        runCurrent()
        launches(0)

        sessionConflict.value = mockk(relaxed = true)
        trackerSessionEnding.value = false
        runCurrent()
        launches(0)

        sessionConflict.value = null
        runCurrent()
        launches(1)
    }

    @Test
    fun `launching from a game page waits for the closed game's sync too`() = runTest {
        useCaseReturns(LaunchResult.Success(intent))
        activeSession.value = com.nendo.argosy.data.emulator.ActiveSession(3L, Instant.EPOCH, "org.ppsspp.PPSSPP")
        every { preferences.preferences } returns kotlinx.coroutines.flow.flowOf(com.nendo.argosy.data.preferences.UserPreferences())
        coEvery { activeSaves.getActiveRow(gameId) } returns null
        coEvery { playSessionTracker.canResumeSession(any(), any()) } returns false
        coEvery { gameLauncher.closeRunningGame() } answers {
            trackerSessionEnding.value = true
            activeSession.value = null
            com.nendo.argosy.data.emulator.RunningGameClose.CLOSED
        }

        delegate(tracker(), router()).launchGame(this, gameId, skipPreLaunchSync = true, start = GameStart(gameId, onFailure = {}))
        runCurrent()

        coVerify(exactly = 1) { gameLauncher.closeRunningGame() }
        coVerify(exactly = 0) { launchGameUseCase(any(), any(), any(), any(), any(), any(), any(), any(), any(), any(), any()) }

        trackerSessionEnding.value = false
        advanceTimeBy(1_000)
        runCurrent()

        coVerify(exactly = 1) { launchGameUseCase(any(), any(), any(), any(), any(), any(), any(), any(), any(), any(), any()) }
    }

    @Test
    fun `the server's save does not replace a newer upload of this device until the player says so again`() = runTest {
        coEvery { saveSync.downloadSave(any(), any(), any(), any(), any(), any()) } returns
            com.nendo.argosy.data.repository.SaveSyncResult.Success()
        coEvery { saveSync.ownUploadUnshown(gameId, 100L, any(), "autosave", 60L, java.time.Instant.parse("2026-10-01T00:00:00Z"), "/saves/game.srm") } returns
            com.nendo.argosy.data.remote.romm.RomMSave(id = 71L, romId = 100L, userId = 1L, fileName = "game.srm", updatedAt = "2026-10-06T00:00:00Z")

        val earlier = com.nendo.argosy.domain.model.SaveChoiceDetails(savedAt = java.time.Instant.parse("2026-10-01T00:00:00Z"), sizeBytes = 8L)
        launchChoosingTheServerSave(SyncProgress.LocalModified(gameId, "/saves/game.srm", "autosave", 60L, localSave = earlier))

        coVerify(exactly = 0) { saveSync.downloadSave(any(), any(), any(), any(), any(), any()) }
        val again = (launchTracker?.progress?.value?.step as? LaunchStep.Prompt)?.conflict as? SyncProgress.LocalModified
        assertEquals(java.time.Instant.parse("2026-10-06T00:00:00Z"), again?.ownUploadShownAt)
        assertEquals(java.time.Instant.parse("2026-10-06T00:00:00Z"), again?.localSave?.savedAt)
        assertEquals(60L, again?.serverSaveId)

        launchTracker?.answer(com.nendo.argosy.domain.model.LaunchPromptOption.RESTORE_SERVER)
        runCurrent()
        advanceTimeBy(holdMs)
        runCurrent()

        coVerify(exactly = 1) { saveSync.settleChosenServer(gameId, "autosave") }
        verify(exactly = 1) { manager.startGame(any()) }
    }

    private fun TestScope.launchAnsweringHardcore(option: com.nendo.argosy.domain.model.LaunchPromptOption) {
        val asked = SyncProgress.HardcoreConflict(gameId, "Game", "/tmp/none", "mgba", "/saves/game.srm", false, "autosave", 60L)
        launchChoosingTheServerSave(asked, option)
    }

    @Test
    fun `playing casually takes back what waited to upload, keeping hardcore too, and a failure neither`() = runTest {
        coEvery { saveSync.resolveHardcoreConflict(any(), any()) } returns com.nendo.argosy.data.repository.SaveSyncResult.Error("no")
        launchAnsweringHardcore(com.nendo.argosy.domain.model.LaunchPromptOption.DOWNGRADE_TO_CASUAL)
        coVerify(exactly = 0) { saveSync.settleChosenServer(any(), any(), any(), any()) }

        coEvery { saveSync.resolveHardcoreConflict(any(), any()) } returns com.nendo.argosy.data.repository.SaveSyncResult.Success()
        launchAnsweringHardcore(com.nendo.argosy.domain.model.LaunchPromptOption.DOWNGRADE_TO_CASUAL)
        coVerify(exactly = 1) { saveSync.settleChosenServer(gameId, "autosave", "mgba", 60L) }

        launchAnsweringHardcore(com.nendo.argosy.domain.model.LaunchPromptOption.KEEP_HARDCORE)
        coVerify(exactly = 1) { saveSync.takeBackWaiting(gameId, "autosave") }
    }

    @Test
    fun `a hardcore answer waits for an earlier save, and the game can be played without one`() = runTest {
        whileASaveIsOnItsWay(gameId) {
            launchAnsweringHardcore(com.nendo.argosy.domain.model.LaunchPromptOption.DOWNGRADE_TO_CASUAL)
            waitOutTheLimit()
            assertTrue(stillSending)

            launchTracker?.answer(com.nendo.argosy.domain.model.LaunchPromptOption.LAUNCH_WITHOUT_SYNC)
            runCurrent()
            advanceTimeBy(holdMs)
            runCurrent()
        }

        coVerify(exactly = 0) { saveSync.resolveHardcoreConflict(any(), any()) }
        verify(exactly = 1) { manager.startGame(any()) }
    }
}
