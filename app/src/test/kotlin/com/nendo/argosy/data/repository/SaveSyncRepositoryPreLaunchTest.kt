package com.nendo.argosy.data.repository

import com.nendo.argosy.data.local.dao.SaveCacheDao
import com.nendo.argosy.data.local.dao.SaveSyncDao
import com.nendo.argosy.data.local.entity.SaveSyncEntity
import com.nendo.argosy.data.remote.romm.RomMDeviceSync
import com.nendo.argosy.data.remote.romm.RomMSave
import com.nendo.argosy.data.sync.SyncQueueManager
import com.nendo.argosy.data.sync.strategy.LegacySaveSyncStrategy
import com.nendo.argosy.data.sync.strategy.NegotiatorSaveSyncStrategy
import com.nendo.argosy.data.sync.strategy.ReconcileAction
import com.nendo.argosy.data.sync.strategy.ReconcileOperation
import com.nendo.argosy.data.sync.strategy.ReconcilePlan
import com.nendo.argosy.data.sync.strategy.SaveSyncStrategySelector
import io.mockk.coEvery
import io.mockk.coVerify
import io.mockk.every
import kotlinx.coroutines.async
import kotlinx.coroutines.launch
import io.mockk.mockk
import io.mockk.verify
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import java.io.File

class SaveSyncRepositoryPreLaunchTest {

    private val apiClient = mockk<SaveSyncApiClient>(relaxed = true)
    private val conflictResolver = mockk<SaveSyncConflictResolver>(relaxed = true)
    private val orchestrator = mockk<SaveSyncOrchestrator>(relaxed = true)
    private val entityManager = mockk<SaveSyncEntityManager>(relaxed = true)
    private val stateCacheManager = mockk<StateCacheManager>(relaxed = true)
    private val syncQueueManager = mockk<SyncQueueManager>(relaxed = true)
    private val saveSyncDao = mockk<SaveSyncDao>(relaxed = true)
    private val saveCacheDao = mockk<SaveCacheDao>(relaxed = true)
    private val strategySelector = mockk<SaveSyncStrategySelector>()
    private val negotiator = mockk<NegotiatorSaveSyncStrategy>()

    private lateinit var repo: SaveSyncRepository
    private val syncPreferences = mockk<com.nendo.argosy.data.preferences.SyncPreferencesRepository>(relaxed = true)

    private val gameId = 1L
    private val rommId = 100L
    private val emulatorId = "retroarch"
    private val recoveryGate = com.nendo.argosy.data.sync.SaveRecoveryGate().apply { markComplete() }

    @Test
    fun `pre-launch does not touch the disk while a session end is still capturing the save`() = runTest {
        recoveryGate.tryClaimSessionEnd()
        val launch = async { repo.preLaunchSyncForGame(gameId, rommId, emulatorId, null, secureSaves = true) }
        kotlinx.coroutines.yield()

        coVerify(exactly = 0) { orchestrator.checkDiskAgainstActive(any<Long>(), any(), any(), any(), any()) }

        recoveryGate.releaseSessionEnd()
        launch.await()
        coVerify(exactly = 1) { orchestrator.checkDiskAgainstActive(any<Long>(), any(), any(), any(), any()) }
    }

    @Before
    fun setUp() {
        repo = SaveSyncRepository(
            apiClient, conflictResolver, orchestrator, entityManager,
            stateCacheManager, syncQueueManager, saveSyncDao, saveCacheDao,
            syncPreferences, strategySelector, mockk(relaxed = true), recoveryGate,
            com.nendo.argosy.data.sync.fixtures.legacySnapshotRouter(),
        )
        every { strategySelector.current() } returns mockk<LegacySaveSyncStrategy>(relaxed = true)
        every { apiClient.getDeviceId() } returns "device-1"
        coEvery { apiClient.checkSavesForGame(any(), any()) } returns emptyList()
        coEvery { saveSyncDao.getByGameEmulatorAndChannel(any(), any(), any(), any()) } returns null
        coEvery { saveCacheDao.hasNeedingRemoteSync(any(), any()) } returns false
        coEvery { saveCacheDao.getActive(any(), any()) } returns null
    }

    private fun makeServerSave(
        id: Long = 10L,
        slot: String? = "autosave",
        deviceSyncs: List<RomMDeviceSync>? = listOf(RomMDeviceSync(deviceId = "device-1", isCurrent = true))
    ) = RomMSave(
        id = id,
        romId = rommId,
        userId = 1L,
        fileName = "save.srm",
        downloadPath = "/saves/save.srm",
        emulator = emulatorId,
        updatedAt = "2025-01-15T12:00:00Z",
        slot = slot,
        fileNameNoExt = "save",
        deviceSyncs = deviceSyncs
    )

    private fun negotiateAnswers(vararg ops: ReconcileOperation) {
        every { strategySelector.current() } returns negotiator
        coEvery { negotiator.planForGame(any(), rommId) } returns ReconcilePlan(sessionId = 1L, operations = ops.toList())
    }

    private fun op(action: ReconcileAction, slot: String, saveId: Long = 70L) = ReconcileOperation(
        action = action,
        romId = rommId,
        saveId = saveId,
        fileName = "save.srm",
        slot = slot,
        serverUpdatedAt = "2026-10-01T00:00:00Z"
    )

    @Test
    fun `negotiate download for the launch slot pulls that save`() = runTest {
        negotiateAnswers(op(ReconcileAction.NO_OP, "slot1", 1L), op(ReconcileAction.DOWNLOAD, "autosave", 70L))

        val result = repo.preLaunchSyncForGame(gameId, rommId, emulatorId, channelName = null, secureSaves = true)

        assertEquals(70L, (result as PreLaunchSyncResult.ServerIsNewer).serverSaveId)
        io.mockk.coVerify(exactly = 0) { apiClient.checkSavesForGame(any(), any()) }
    }

    private fun storedRow(status: String) = SaveSyncEntity(
        gameId = gameId, rommId = rommId, emulatorId = emulatorId, channelName = "autosave",
        rommSaveId = 60L, localSavePath = "/saves/save.srm", syncStatus = status
    )

    @Test
    fun `a save that could not be restored asks which save to use instead of launching`() = runTest {
        coEvery { orchestrator.checkDiskAgainstActive(any<Long>(), any(), any(), any(), any()) } returns
            SaveSyncOrchestrator.DiskCheck.Failed
        coEvery { saveSyncDao.getByGameEmulatorAndChannel(any(), any(), any(), any()) } returns
            storedRow(SaveSyncEntity.STATUS_SYNCED)

        val result = repo.preLaunchSyncForGame(gameId, rommId, emulatorId, channelName = null, secureSaves = true)

        val prompt = result as PreLaunchSyncResult.LocalModified
        assertEquals("/saves/save.srm", prompt.localSavePath)
        assertTrue(prompt.restoreFailed)
    }

    @Test
    fun `a save on disk that only the player can judge asks before anything is replaced`() = runTest {
        negotiateAnswers(op(ReconcileAction.NO_OP, "autosave"))
        coEvery { orchestrator.checkDiskAgainstActive(any<Long>(), any(), any(), any(), any()) } returns
            SaveSyncOrchestrator.DiskCheck.Undecided("/saves/Core/save.srm")
        coEvery { saveSyncDao.getByGameEmulatorAndChannel(any(), any(), any(), any()) } returns
            storedRow(SaveSyncEntity.STATUS_CONFLICT)

        val result = repo.preLaunchSyncForGame(gameId, rommId, emulatorId, channelName = null, secureSaves = true)

        val prompt = result as PreLaunchSyncResult.LocalModified
        assertEquals(60L, prompt.serverSaveId)
        assertEquals("/saves/Core/save.srm", prompt.localSavePath)
        org.junit.Assert.assertFalse(prompt.restoreFailed)
    }

    @Test
    fun `an unreadable save folder launches without touching sync`() = runTest {
        coEvery { orchestrator.checkDiskAgainstActive(any<Long>(), any(), any(), any(), any()) } returns
            SaveSyncOrchestrator.DiskCheck.Unreadable("/saves")

        val result = repo.preLaunchSyncForGame(gameId, rommId, emulatorId, channelName = null, secureSaves = true)

        assertTrue(result is PreLaunchSyncResult.LocalIsNewer)
    }

    @Test
    fun `a download over a conflict reconcile already flagged asks the user`() = runTest {
        negotiateAnswers(op(ReconcileAction.DOWNLOAD, "autosave", 72L))
        coEvery { saveSyncDao.getByGameEmulatorAndChannel(any(), any(), any(), any()) } returns
            storedRow(SaveSyncEntity.STATUS_CONFLICT)

        val result = repo.preLaunchSyncForGame(gameId, rommId, emulatorId, channelName = null, secureSaves = true)

        assertEquals(72L, (result as PreLaunchSyncResult.LocalModified).serverSaveId)
    }

    private fun activeRow(rommSaveId: Long?, contentHash: String = "local", channelName: String = "autosave") =
        mockk<com.nendo.argosy.data.local.entity.SaveCacheEntity> {
            every { this@mockk.rommSaveId } returns rommSaveId
            every { this@mockk.contentHash } returns contentHash
            every { this@mockk.channelName } returns channelName
        }

    @Test
    fun `a newer server save never replaces progress that was not uploaded without asking`() = runTest {
        negotiateAnswers(op(ReconcileAction.DOWNLOAD, "autosave", 73L))
        coEvery { saveCacheDao.getActive(any(), any()) } returns activeRow(rommSaveId = null)
        coEvery { saveSyncDao.getByGameEmulatorAndChannel(any(), any(), any(), any()) } returns
            storedRow(SaveSyncEntity.STATUS_SYNCED)

        val result = repo.preLaunchSyncForGame(gameId, rommId, emulatorId, channelName = null, secureSaves = true)

        assertEquals(73L, (result as PreLaunchSyncResult.LocalModified).serverSaveId)
    }

    @Test
    fun `a newer server save is pulled when the local version came from or reached the server`() = runTest {
        negotiateAnswers(op(ReconcileAction.DOWNLOAD, "autosave", 74L))
        coEvery { saveSyncDao.getByGameEmulatorAndChannel(any(), any(), any(), any()) } returns
            storedRow(SaveSyncEntity.STATUS_SYNCED).copy(lastUploadedHash = "sent")

        listOf(activeRow(rommSaveId = 60L), activeRow(null, "sent"), activeRow(null, channelName = "slot1")).forEach { row ->
            coEvery { saveCacheDao.getActive(any(), any()) } returns row
            val result = repo.preLaunchSyncForGame(gameId, rommId, emulatorId, channelName = null, secureSaves = true)
            assertEquals(74L, (result as PreLaunchSyncResult.ServerIsNewer).serverSaveId)
        }
    }

    @Test
    fun `negotiate conflict asks the user instead of pulling`() = runTest {
        negotiateAnswers(op(ReconcileAction.CONFLICT, "autosave", 71L))

        val result = repo.preLaunchSyncForGame(gameId, rommId, emulatorId, channelName = null, secureSaves = true)

        assertEquals(71L, (result as PreLaunchSyncResult.LocalModified).serverSaveId)
    }

    @Test
    fun `negotiate no-op launches with the local save, whatever the client clocks say`() = runTest {
        negotiateAnswers(op(ReconcileAction.NO_OP, "autosave"))
        coEvery { saveCacheDao.hasNeedingRemoteSync(any(), any()) } returns true

        val result = repo.preLaunchSyncForGame(gameId, rommId, emulatorId, channelName = null, secureSaves = true)

        assertTrue(result is PreLaunchSyncResult.LocalIsNewer)
    }

    @Test
    fun `a download for another slot does not pull over the launch slot`() = runTest {
        negotiateAnswers(op(ReconcileAction.DOWNLOAD, "slot1"))

        val result = repo.preLaunchSyncForGame(gameId, rommId, emulatorId, channelName = null, secureSaves = true)

        assertTrue(result is PreLaunchSyncResult.LocalIsNewer)
    }

    @Test
    fun `an unanswered negotiate is unknown server state, never no saves`() = runTest {
        every { strategySelector.current() } returns negotiator
        coEvery { negotiator.planForGame(any(), any()) } returns null

        val result = repo.preLaunchSyncForGame(gameId, rommId, emulatorId, channelName = null, secureSaves = true)

        assertTrue(result is PreLaunchSyncResult.NoConnection)
    }

    @Test
    fun `no deviceId returns NoConnection without an API call`() = runTest {
        every { apiClient.getDeviceId() } returns null

        val result = repo.preLaunchSyncForGame(gameId, rommId, emulatorId, channelName = null, secureSaves = true)

        assertTrue(result is PreLaunchSyncResult.NoConnection)
    }

    @Test
    fun `userSelectedRestorePoint=true short-circuits to LocalIsNewer without API call`() = runTest {
        coEvery {
            saveSyncDao.getByGameEmulatorAndChannel(gameId, emulatorId, "autosave", any())
        } returns SaveSyncEntity(
            id = 5L, gameId = gameId, rommId = rommId, emulatorId = emulatorId,
            channelName = "autosave",
            syncStatus = SaveSyncEntity.STATUS_SYNCED,
            userSelectedRestorePoint = true
        )

        val result = repo.preLaunchSyncForGame(gameId, rommId, emulatorId, channelName = null, secureSaves = true)

        assertTrue(result is PreLaunchSyncResult.LocalIsNewer)
        io.mockk.coVerify(exactly = 0) { apiClient.checkSavesForGame(any(), any()) }
    }

    @Test
    fun `userSelectedRestorePoint=true persists across long idle until cleared by upload`() = runTest {
        val pinnedLongAgo = java.time.Instant.now().minusMillis(30L * 24 * 60 * 60 * 1000)
        coEvery {
            saveSyncDao.getByGameEmulatorAndChannel(gameId, emulatorId, "autosave", any())
        } returns SaveSyncEntity(
            id = 5L, gameId = gameId, rommId = rommId, emulatorId = emulatorId,
            channelName = "autosave",
            syncStatus = SaveSyncEntity.STATUS_SYNCED,
            userSelectedRestorePoint = true,
            userSelectedRestorePointAt = pinnedLongAgo
        )

        val result = repo.preLaunchSyncForGame(gameId, rommId, emulatorId, channelName = null, secureSaves = true)

        assertTrue(result is PreLaunchSyncResult.LocalIsNewer)
        io.mockk.coVerify(exactly = 0) { apiClient.checkSavesForGame(any(), any()) }
        io.mockk.coVerify(exactly = 0) { saveSyncDao.clearUserSelectedRestorePoint(any()) }
    }

    @Test
    fun `no server save and no local dirty returns NoServerSave`() = runTest {
        coEvery { apiClient.checkSavesForGame(gameId, rommId) } returns emptyList()
        coEvery { saveCacheDao.hasNeedingRemoteSync(gameId, null) } returns false

        val result = repo.preLaunchSyncForGame(gameId, rommId, emulatorId, channelName = null, secureSaves = true)

        assertTrue(result is PreLaunchSyncResult.NoServerSave)
    }

    @Test
    fun `no server save but local dirty returns LocalIsNewer (queue uploads later)`() = runTest {
        coEvery { apiClient.checkSavesForGame(gameId, rommId) } returns emptyList()
        coEvery { saveCacheDao.hasNeedingRemoteSync(gameId, null) } returns true

        val result = repo.preLaunchSyncForGame(gameId, rommId, emulatorId, channelName = null, secureSaves = true)

        assertTrue(result is PreLaunchSyncResult.LocalIsNewer)
    }

    @Test
    fun `server isCurrent=true and not dirty returns LocalIsNewer (no_op)`() = runTest {
        coEvery { apiClient.checkSavesForGame(gameId, rommId) } returns listOf(
            makeServerSave(deviceSyncs = listOf(RomMDeviceSync(deviceId = "device-1", isCurrent = true)))
        )
        coEvery { saveCacheDao.hasNeedingRemoteSync(gameId, null) } returns false

        val result = repo.preLaunchSyncForGame(gameId, rommId, emulatorId, channelName = null, secureSaves = true)

        assertTrue(result is PreLaunchSyncResult.LocalIsNewer)
    }

    @Test
    fun `server isCurrent=true and dirty returns LocalIsNewer (no_op)`() = runTest {
        coEvery { apiClient.checkSavesForGame(gameId, rommId) } returns listOf(
            makeServerSave(deviceSyncs = listOf(RomMDeviceSync(deviceId = "device-1", isCurrent = true)))
        )
        coEvery { saveCacheDao.hasNeedingRemoteSync(gameId, null) } returns true

        val result = repo.preLaunchSyncForGame(gameId, rommId, emulatorId, channelName = null, secureSaves = true)

        assertTrue(result is PreLaunchSyncResult.LocalIsNewer)
    }

    @Test
    fun `server has newer and local not dirty returns ServerIsNewer (download)`() = runTest {
        val server = makeServerSave(
            id = 77L,
            deviceSyncs = listOf(RomMDeviceSync(deviceId = "device-1", isCurrent = false))
        )
        coEvery { apiClient.checkSavesForGame(gameId, rommId) } returns listOf(server)
        coEvery { saveCacheDao.hasNeedingRemoteSync(gameId, null) } returns false

        val result = repo.preLaunchSyncForGame(gameId, rommId, emulatorId, channelName = null, secureSaves = true)

        assertTrue("Expected ServerIsNewer, got $result", result is PreLaunchSyncResult.ServerIsNewer)
        assertEquals(77L, (result as PreLaunchSyncResult.ServerIsNewer).serverSaveId)
    }

    @Test
    fun `server has newer and local dirty returns LocalModified (conflict)`() = runTest {
        val server = makeServerSave(
            id = 99L,
            deviceSyncs = listOf(RomMDeviceSync(deviceId = "device-1", isCurrent = false))
        )
        coEvery { apiClient.checkSavesForGame(gameId, rommId) } returns listOf(server)
        coEvery { saveCacheDao.hasNeedingRemoteSync(gameId, null) } returns true

        val result = repo.preLaunchSyncForGame(gameId, rommId, emulatorId, channelName = null, secureSaves = true)

        assertTrue("Expected LocalModified, got $result", result is PreLaunchSyncResult.LocalModified)
        assertEquals(99L, (result as PreLaunchSyncResult.LocalModified).serverSaveId)
    }

    @Test
    fun `default launch sees dirty rows stored under the autosave channel`() = runTest {
        val server = makeServerSave(
            id = 55L,
            deviceSyncs = listOf(RomMDeviceSync(deviceId = "device-1", isCurrent = false))
        )
        coEvery { apiClient.checkSavesForGame(gameId, rommId) } returns listOf(server)
        coEvery { saveCacheDao.hasNeedingRemoteSync(gameId, null) } returns false
        coEvery { saveCacheDao.hasNeedingRemoteSync(gameId, "autosave") } returns true

        val result = repo.preLaunchSyncForGame(gameId, rommId, emulatorId, channelName = null, secureSaves = true)

        assertTrue("Expected LocalModified, got $result", result is PreLaunchSyncResult.LocalModified)
    }

    @Test
    fun `device has no sync entry on server save defaults to serverHasNewer=true`() = runTest {
        coEvery { apiClient.checkSavesForGame(gameId, rommId) } returns listOf(
            makeServerSave(deviceSyncs = listOf(RomMDeviceSync(deviceId = "device-other", isCurrent = true)))
        )
        coEvery { saveCacheDao.hasNeedingRemoteSync(gameId, null) } returns false

        val result = repo.preLaunchSyncForGame(gameId, rommId, emulatorId, channelName = null, secureSaves = true)

        assertTrue("Expected ServerIsNewer, got $result", result is PreLaunchSyncResult.ServerIsNewer)
    }

    @Test
    fun `checkSavesForGame failure returns NoConnection`() = runTest {
        coEvery { apiClient.checkSavesForGame(any(), any()) } throws RuntimeException("transport")

        val result = repo.preLaunchSyncForGame(gameId, rommId, emulatorId, channelName = null, secureSaves = true)

        assertTrue(result is PreLaunchSyncResult.NoConnection)
    }

    @Test
    fun `explicit channelName uses that slot for server-side selection`() = runTest {
        val target = makeServerSave(
            id = 11L,
            slot = "slot1",
            deviceSyncs = listOf(RomMDeviceSync(deviceId = "device-1", isCurrent = false))
        )
        val unrelated = makeServerSave(
            id = 22L,
            slot = "autosave",
            deviceSyncs = listOf(RomMDeviceSync(deviceId = "device-1", isCurrent = true))
        )
        coEvery { apiClient.checkSavesForGame(gameId, rommId) } returns listOf(target, unrelated)
        coEvery { saveCacheDao.hasNeedingRemoteSync(gameId, "slot1") } returns false

        val result = repo.preLaunchSyncForGame(gameId, rommId, emulatorId, channelName = "slot1", secureSaves = true)

        assertTrue("Expected ServerIsNewer for slot1, got $result", result is PreLaunchSyncResult.ServerIsNewer)
        assertEquals(11L, (result as PreLaunchSyncResult.ServerIsNewer).serverSaveId)
    }

    @Test
    fun `null channelName resolves to autosave for server save selection`() = runTest {
        val server = makeServerSave(
            id = 33L,
            slot = "AUTOSAVE",
            deviceSyncs = listOf(RomMDeviceSync(deviceId = "device-1", isCurrent = false))
        )
        coEvery { apiClient.checkSavesForGame(gameId, rommId) } returns listOf(server)
        coEvery { saveCacheDao.hasNeedingRemoteSync(gameId, null) } returns false

        val result = repo.preLaunchSyncForGame(gameId, rommId, emulatorId, channelName = null, secureSaves = true)

        assertTrue(result is PreLaunchSyncResult.ServerIsNewer)
    }

    @Test
    fun `state-shaped server saves are filtered out before slot lookup`() = runTest {
        val state = makeServerSave(id = 50L, slot = "state_1").copy(fileName = "state.zip")
        coEvery { apiClient.checkSavesForGame(gameId, rommId) } returns listOf(state)
        coEvery { saveCacheDao.hasNeedingRemoteSync(gameId, null) } returns false

        val result = repo.preLaunchSyncForGame(gameId, rommId, emulatorId, channelName = null, secureSaves = true)

        assertTrue("Expected NoServerSave (state-shaped row filtered), got $result", result is PreLaunchSyncResult.NoServerSave)
    }

    @Test
    fun `LocalModified carries existing localSavePath from save_sync row when present`() = runTest {
        coEvery {
            saveSyncDao.getByGameEmulatorAndChannel(gameId, emulatorId, "autosave", any())
        } returns SaveSyncEntity(
            id = 7L, gameId = gameId, rommId = rommId, emulatorId = emulatorId,
            channelName = "autosave",
            syncStatus = SaveSyncEntity.STATUS_SYNCED,
            localSavePath = "/persisted/save.srm"
        )
        coEvery { apiClient.checkSavesForGame(gameId, rommId) } returns listOf(
            makeServerSave(deviceSyncs = listOf(RomMDeviceSync(deviceId = "device-1", isCurrent = false)))
        )
        coEvery { saveCacheDao.hasNeedingRemoteSync(gameId, null) } returns true

        val result = repo.preLaunchSyncForGame(gameId, rommId, emulatorId, channelName = null, secureSaves = true)

        assertTrue(result is PreLaunchSyncResult.LocalModified)
        assertEquals("/persisted/save.srm", (result as PreLaunchSyncResult.LocalModified).localSavePath)
    }

    @Test
    fun `a server save the player already turned down is not asked about again`() = runTest {
        coEvery { syncPreferences.isServerSaveDeclined(gameId, 70L) } returns true
        for (action in listOf(ReconcileAction.DOWNLOAD, ReconcileAction.CONFLICT)) {
            negotiateAnswers(op(action, "autosave", 70L))
            assertEquals(
                PreLaunchSyncResult.LocalIsNewer,
                repo.preLaunchSyncForGame(gameId, rommId, emulatorId, channelName = null, secureSaves = true)
            )
        }
        negotiateAnswers(op(ReconcileAction.CONFLICT, "autosave", 71L))
        assertTrue(
            repo.preLaunchSyncForGame(gameId, rommId, emulatorId, channelName = null, secureSaves = true) is PreLaunchSyncResult.LocalModified
        )
    }

    private fun newestOnServer(id: Long, device: String?) {
        repo.asksBeforeReplacing = true
        coEvery { apiClient.checkSavesForGame(gameId, rommId) } returns listOf(makeServerSave(id).copy(originDeviceId = device))
        coEvery { apiClient.uploadSave(any(), any(), any(), any(), any(), any(), any()) } returns SaveSyncResult.Success(rommSaveId = 80L)
    }

    private suspend fun choose(id: Long) = repo.makeChosenNewest(gameId, rommId, emulatorId, "autosave", "/saves/save.srm", id)

    @Test
    fun `a chosen save this device had uploaded over is sent again as the newest`() = runTest {
        newestOnServer(70L, device = "device-1")

        choose(60L)

        coVerify(exactly = 1) { syncPreferences.declineServerSave(gameId, 70L) }
        coVerify(exactly = 1) { apiClient.uploadSave(gameId, emulatorId, "autosave", true, any(), any(), "/saves/save.srm") }
    }

    @Test
    fun `choosing the newest save, or an older one than another device's, uploads nothing`() = runTest {
        newestOnServer(60L, device = "device-1")
        choose(60L)
        newestOnServer(70L, device = "phone")
        choose(60L)

        coVerify(exactly = 0) { apiClient.uploadSave(any(), any(), any(), any(), any(), any(), any()) }
        coVerify(exactly = 0) { syncPreferences.declineServerSave(any(), any()) }
    }

    private val question = com.nendo.argosy.domain.model.SyncProgress.LocalModified(
        gameId, "/saves/save.srm", "autosave", serverSaveId = 60L, hasTwoSaves = true, offersNewest = true
    )

    private suspend fun keepLocal(shown: Long?) =
        repo.uploadKeptLocal(gameId, rommId, emulatorId, "autosave", "/saves/save.srm", "/saves/save.srm", shown)

    @Test
    fun `the question offers a newer phone save it did not know about`() = runTest {
        newestOnServer(70L, device = "phone")

        assertEquals(70L, repo.offeringNewest(rommId, question).serverSaveId)
    }

    @Test
    fun `a repair, moved-save or emulator-switch question keeps what it offers until this computer's save is kept`() = runTest {
        newestOnServer(70L, device = "phone")
        val repair = question.copy(offersNewest = false)

        assertEquals(repair, repo.offeringNewest(rommId, repair))
        assertEquals(70L, repo.offeringNewest(rommId, repair, afterKeepingLocal = true).serverSaveId)
    }

    @Test
    fun `only unsent changes on disk mark the question as one that shows RomM's newest save`() = runTest {
        coEvery { saveSyncDao.getByGameEmulatorAndChannel(any(), any(), any(), any()) } returns storedRow(SaveSyncEntity.STATUS_CONFLICT)
        coEvery { orchestrator.checkDiskAgainstActive(any<Long>(), any(), any(), any(), any()) } returns
            SaveSyncOrchestrator.DiskCheck.Undecided("/saves/save.srm")
        assertEquals(false, (repo.preLaunchSyncForGame(gameId, rommId, emulatorId, null, secureSaves = true) as PreLaunchSyncResult.LocalModified).offersNewest)

        coEvery { orchestrator.checkDiskAgainstActive(any<Long>(), any(), any(), any(), any()) } returns
            SaveSyncOrchestrator.DiskCheck.Undecided("/saves/save.srm", unsentOnDisk = true)
        assertTrue((repo.preLaunchSyncForGame(gameId, rommId, emulatorId, null, secureSaves = true) as PreLaunchSyncResult.LocalModified).offersNewest)
    }

    @Test
    fun `an upload of the kept save drops an older one still waiting in the queue`() = runTest {
        newestOnServer(70L, device = "phone")

        assertEquals(SaveSyncRepository.KeptLocalUpload.Uploaded, keepLocal(shown = 70L))

        io.mockk.coVerifyOrder {
            apiClient.uploadSave(gameId, emulatorId, "autosave", true, any(), any(), "/saves/save.srm")
            orchestrator.dropSupersededUploads(gameId, "autosave")
        }
    }

    @Test
    fun `keeping this computer's save stops older versions of the slot from uploading over it`() = runTest {
        newestOnServer(70L, device = "phone")

        assertEquals(SaveSyncRepository.KeptLocalUpload.Uploaded, keepLocal(shown = 70L))

        coVerify { saveCacheDao.lockInsteadOfUploading(gameId, any(), "autosave") }
        coVerify { saveCacheDao.lockInsteadOfUploading(gameId, any(), null) }
        coVerify(exactly = 0) { saveCacheDao.deleteById(any()) }
    }

    @Test
    fun `a newer save the player has not seen leaves older versions waiting`() = runTest {
        newestOnServer(71L, device = "phone")

        assertTrue(keepLocal(shown = 70L) is SaveSyncRepository.KeptLocalUpload.NewerOnServer)

        coVerify(exactly = 0) { saveCacheDao.lockInsteadOfUploading(any(), any(), any(), any()) }
    }

    @Test
    fun `the conflict list learns of a newer phone save`() = runTest {
        newestOnServer(70L, device = "phone")

        assertEquals(70L, repo.newerUnshown(gameId, rommId, "autosave", 60L)?.id)
        assertEquals(null, repo.newerUnshown(gameId, rommId, "autosave", 70L))
    }

    @Test
    fun `the question keeps its save when RomM has nothing newer from another device`() = runTest {
        newestOnServer(70L, device = "device-1")
        assertEquals(question, repo.offeringNewest(rommId, question))

        newestOnServer(70L, device = "phone")
        coEvery { syncPreferences.isServerSaveDeclined(gameId, 70L) } returns true
        assertEquals(question, repo.offeringNewest(rommId, question))

        coEvery { apiClient.checkSavesForGame(gameId, rommId) } throws java.io.IOException("offline")
        assertEquals(question, repo.offeringNewest(rommId, question))
    }

    @Test
    fun `keeping this computer's save uploads nothing over a phone save the question did not show`() = runTest {
        newestOnServer(70L, device = "phone")

        val result = keepLocal(shown = 60L)

        assertEquals(70L, (result as SaveSyncRepository.KeptLocalUpload.NewerOnServer).save.id)
        coVerify(exactly = 0) { apiClient.uploadSave(any(), any(), any(), any(), any(), any(), any()) }
        coVerify(exactly = 0) { orchestrator.queueUpload(any(), any(), any(), any()) }
        coVerify(exactly = 0) { syncPreferences.declineServerSave(any(), any()) }
    }

    @Test
    fun `keeping this computer's save over the one shown uploads it`() = runTest {
        newestOnServer(70L, device = "phone")

        assertEquals(SaveSyncRepository.KeptLocalUpload.Uploaded, keepLocal(shown = 70L))

        coVerify(exactly = 1) { syncPreferences.declineServerSave(gameId, 70L) }
        coVerify(exactly = 1) { apiClient.uploadSave(gameId, emulatorId, "autosave", true, any(), any(), "/saves/save.srm") }
    }

    @Test
    fun `this computer's save chosen without RomM waits in the queue in place of an older one`() = runTest {
        newestOnServer(70L, device = "phone")
        coEvery { apiClient.checkSavesForGame(gameId, rommId) } throws java.io.IOException("offline")

        assertEquals(SaveSyncRepository.KeptLocalUpload.Queued, keepLocal(shown = 70L))

        coVerify(exactly = 1) { syncPreferences.declineServerSave(gameId, 70L) }
        coVerify(exactly = 1) { orchestrator.queueUpload(gameId, emulatorId, "/saves/save.srm", "autosave") }
        coVerify(exactly = 0) { apiClient.uploadSave(any(), any(), any(), any(), any(), any(), any()) }
    }

    @Test
    fun `this computer's save is queued when its upload fails`() = runTest {
        newestOnServer(70L, device = "phone")
        coEvery { apiClient.uploadSave(any(), any(), any(), any(), any(), any(), any()) } returns SaveSyncResult.Error("timeout")

        assertEquals(SaveSyncRepository.KeptLocalUpload.Queued, keepLocal(shown = 70L))

        coVerify(exactly = 1) { orchestrator.queueUpload(gameId, emulatorId, "/saves/save.srm", "autosave") }
    }

    @Test
    fun `a queued save replaces only the newest save the player passed over`() = runTest {
        newestOnServer(70L, device = "phone")
        assertEquals(false, repo.newestWasPassedOver(gameId, rommId, "autosave"))

        coEvery { syncPreferences.isServerSaveDeclined(gameId, 70L) } returns true
        assertTrue(repo.newestWasPassedOver(gameId, rommId, "autosave"))

        coEvery { apiClient.checkSavesForGame(gameId, rommId) } throws java.io.IOException("offline")
        assertEquals(false, repo.newestWasPassedOver(gameId, rommId, "autosave"))
    }

    @Test
    fun `the kept copy of a save the server lost can still be chosen`() = runTest {
        val kept = com.nendo.argosy.data.local.entity.SaveCacheEntity(
            id = 5L, gameId = gameId, emulatorId = emulatorId, cachedAt = java.time.Instant.EPOCH, saveSize = 8L, cachePath = "a/b",
            channelName = "autosave", rommSaveId = 60L, contentHash = "good"
        )
        val game = mockk<com.nendo.argosy.data.local.entity.GameEntity> {
            every { id } returns gameId
            every { rommId } returns this@SaveSyncRepositoryPreLaunchTest.rommId
        }
        coEvery { saveCacheDao.getAllByServerSave(gameId, any(), 60L) } returns listOf(kept.copy(id = 4L, isRollback = true), kept)
        coEvery { orchestrator.canPlace(any()) } returns true
        coEvery { orchestrator.placeVersion(game, emulatorId, kept, "/saves/save.srm") } returns true

        assertTrue(repo.useKeptCopy(game, emulatorId, "autosave", "/saves/save.srm", 60L))
        assertEquals(false, repo.useKeptCopy(game, emulatorId, "autosave", "/saves/save.srm", 61L))

        coVerify(exactly = 1) { saveCacheDao.setActiveRow(gameId, any(), 5L) }
    }

    @Test
    fun `the server is told when this device holds the newest save, at once or later`() = runTest {
        newestOnServer(60L, device = "other")
        choose(60L)
        coVerify(exactly = 1) { apiClient.confirmOrQueueDeviceSync(gameId, 60L) }

        coEvery { apiClient.checkSavesForGame(gameId, rommId) } throws java.io.IOException("offline")
        choose(60L)
        coVerify(exactly = 2) { apiClient.confirmOrQueueDeviceSync(gameId, 60L) }
        coVerify(exactly = 1) { orchestrator.queueUpload(gameId, emulatorId, "/saves/save.srm", "autosave") }
    }

    @Test
    fun `a question without a tracking row offers the server save the active version came from`() = runTest {
        coEvery { orchestrator.checkDiskAgainstActive(any<Long>(), any(), any(), any(), any()) } returns
            SaveSyncOrchestrator.DiskCheck.Undecided("/saves/save.srm")
        coEvery { saveCacheDao.getActive(gameId, any()) } returns com.nendo.argosy.data.local.entity.SaveCacheEntity(
            id = 5L, gameId = gameId, emulatorId = emulatorId, cachedAt = java.time.Instant.EPOCH, saveSize = 8L, cachePath = "a/b",
            channelName = "autosave", rommSaveId = 60L, contentHash = "good"
        )

        val result = repo.preLaunchSyncForGame(gameId, rommId, emulatorId, channelName = null, secureSaves = true)

        assertEquals(60L, (result as PreLaunchSyncResult.LocalModified).serverSaveId)
    }

    @Test
    fun `the core's folder gets the save the player settled on elsewhere`() = runTest {
        repo.asksBeforeReplacing = true
        val game = mockk<com.nendo.argosy.data.local.entity.GameEntity> { every { id } returns gameId }
        val active = mockk<com.nendo.argosy.data.local.entity.SaveCacheEntity> {
            every { emulatorId } returns this@SaveSyncRepositoryPreLaunchTest.emulatorId
        }
        coEvery { saveCacheDao.getActive(gameId, any()) } returns active
        coEvery { orchestrator.lookupSystemSave(game, emulatorId, any()) } returns com.nendo.argosy.data.sync.SaveLookup.Found("/saves/core/save.srm")
        coEvery { orchestrator.replaceDisk(any(), any(), any(), any(), locksUnsent = true) } returns true

        repo.alignCoreFolder(game, emulatorId, "/saves/save.srm")
        repo.alignCoreFolder(game, emulatorId, "/saves/core/save.srm")

        coVerify(exactly = 1) { orchestrator.replaceDisk(game, emulatorId, active, "/saves/core/save.srm", locksUnsent = true) }
    }

    @Test
    fun `Sync neither uploads nor downloads while two saves on this computer wait for a choice`() = runTest {
        coEvery { orchestrator.openQuestion(gameId, emulatorId, "autosave") } returns SaveSyncOrchestrator.OpenSaveQuestion("Game", rommId, "/saves/save.srm", asksAtLaunch = true)
        coEvery { conflictResolver.analyzeChannel(gameId, emulatorId, "autosave") } returns SyncAnalysis.LocalNewer("/saves/save.srm", "autosave")

        assertEquals(ForceSyncResult.OpenQuestion, repo.forceSyncChannel(gameId, emulatorId, "autosave"))

        verify(exactly = 0) { syncQueueManager.addConflict(any()) }
        coVerify(exactly = 0) { saveCacheDao.deleteById(any()) }

        coVerify(exactly = 0) { apiClient.downloadSave(any(), any(), any(), any(), any(), any()) }
        coVerify(exactly = 0) { apiClient.uploadSave(any(), any(), any(), any()) }
    }

    @Test
    fun `Sync asks its own question once and moves nothing until the player answers`() = runTest {
        val info = com.nendo.argosy.data.sync.ConflictInfo(
            gameId, "Game", "autosave", java.time.Instant.EPOCH, java.time.Instant.EPOCH, isHashConflict = true, serverSaveId = 70L
        )
        val answer = kotlinx.coroutines.CompletableDeferred<com.nendo.argosy.data.sync.ConflictResolution>()
        coEvery { orchestrator.openQuestion(any(), any(), any()) } returns null
        coEvery { conflictResolver.analyzeChannel(gameId, emulatorId, "autosave") } returns SyncAnalysis.Conflict(info)
        coEvery { syncQueueManager.awaitResolution(gameId) } coAnswers { answer.await() }

        val sync = backgroundScope.launch(kotlinx.coroutines.Dispatchers.Default) { repo.forceSyncChannel(gameId, emulatorId, "autosave") }
        io.mockk.coVerify(timeout = 5_000) { syncQueueManager.awaitResolution(gameId) }

        verify(exactly = 1) { syncQueueManager.addConflict(info) }
        coVerify(exactly = 0) { apiClient.downloadSave(any(), any(), any(), any(), any(), any()) }
        coVerify(exactly = 0) { apiClient.uploadSave(any(), any(), any(), any(), any(), any(), any()) }
        coVerify(exactly = 0) { saveCacheDao.deleteById(any()) }

        answer.complete(com.nendo.argosy.data.sync.ConflictResolution.KEEP_LOCAL)
        sync.join()

        coVerify(exactly = 1) { apiClient.uploadSave(any(), any(), any(), true, any(), any(), any()) }
        verify(exactly = 1) { syncQueueManager.addConflict(any()) }
    }

    @Test
    fun `Sync asks here when starting the game would not ask`() = runTest {
        val question = SaveSyncOrchestrator.OpenSaveQuestion("Game", rommId, "/saves/save.srm", asksAtLaunch = false)
        val info = com.nendo.argosy.data.sync.ConflictInfo(
            gameId, "Game", "autosave", java.time.Instant.EPOCH, java.time.Instant.EPOCH, isHashConflict = true, serverSaveId = 70L
        )
        coEvery { orchestrator.openQuestion(gameId, emulatorId, "autosave") } returns question
        coEvery { conflictResolver.analyzeChannel(gameId, emulatorId, "autosave") } returns SyncAnalysis.LocalNewer("/saves/save.srm", "autosave")
        coEvery { conflictResolver.describeQuestion(gameId, "autosave", question) } returns info
        coEvery { syncQueueManager.awaitResolution(gameId) } returns com.nendo.argosy.data.sync.ConflictResolution.SKIP

        assertEquals(ForceSyncResult.SkippedByUser, repo.forceSyncChannel(gameId, emulatorId, "autosave"))

        verify(exactly = 1) { syncQueueManager.addConflict(info) }
        coVerify(exactly = 0) { apiClient.uploadSave(any(), any(), any(), any(), any(), any(), any()) }
    }

    @Test
    fun `an open question without RomM transfers nothing and leads nowhere`() = runTest {
        coEvery { orchestrator.openQuestion(gameId, emulatorId, "autosave") } returns SaveSyncOrchestrator.OpenSaveQuestion("Game", rommId, "/saves/save.srm", asksAtLaunch = true)
        coEvery { conflictResolver.analyzeChannel(gameId, emulatorId, "autosave") } returns SyncAnalysis.NoConnection
        assertEquals(ForceSyncResult.NotConnected, repo.forceSyncChannel(gameId, emulatorId, "autosave"))

        coEvery { orchestrator.openQuestion(gameId, emulatorId, "autosave") } returns SaveSyncOrchestrator.OpenSaveQuestion("Game", rommId, "/saves/save.srm", asksAtLaunch = false)
        coEvery { conflictResolver.analyzeChannel(gameId, emulatorId, "autosave") } returns SyncAnalysis.LocalNewer("/saves/save.srm", "autosave")
        coEvery { conflictResolver.describeQuestion(any(), any(), any()) } throws SaveInventoryUnavailableException("gone")
        assertEquals(ForceSyncResult.NotConnected, repo.forceSyncChannel(gameId, emulatorId, "autosave"))

        verify(exactly = 0) { syncQueueManager.addConflict(any()) }
        coVerify(exactly = 0) { apiClient.uploadSave(any(), any(), any(), any(), any(), any(), any()) }
    }

    @Test
    fun `keeping this computer's save in Sync's question uploads that file and locks older versions`() = runTest {
        val question = SaveSyncOrchestrator.OpenSaveQuestion("Game", rommId, "/saves/asked.srm", asksAtLaunch = false)
        val info = com.nendo.argosy.data.sync.ConflictInfo(
            gameId, "Game", "autosave", java.time.Instant.EPOCH, java.time.Instant.EPOCH, isHashConflict = true, serverSaveId = 60L
        )
        coEvery { orchestrator.openQuestion(gameId, emulatorId, "autosave") } returns question
        coEvery { conflictResolver.analyzeChannel(gameId, emulatorId, "autosave") } returns SyncAnalysis.LocalNewer("/saves/save.srm", "autosave")
        coEvery { conflictResolver.describeQuestion(gameId, "autosave", question) } returns info
        coEvery { syncQueueManager.awaitResolution(gameId) } returns com.nendo.argosy.data.sync.ConflictResolution.KEEP_LOCAL
        coEvery { apiClient.uploadSave(any(), any(), any(), any(), any(), any(), any()) } returns SaveSyncResult.Success(rommSaveId = 80L)
        newestOnServer(70L, device = "phone")

        assertEquals(ForceSyncResult.Uploaded(null), repo.forceSyncChannel(gameId, emulatorId, "autosave"))

        io.mockk.verifyOrder {
            syncQueueManager.addConflict(match { it.serverSaveId == 60L })
            syncQueueManager.addConflict(match { it.serverSaveId == 70L })
        }
        coVerify(exactly = 1) { apiClient.uploadSave(gameId, emulatorId, "autosave", true, any(), any(), "/saves/asked.srm") }
        coVerify { saveCacheDao.lockInsteadOfUploading(gameId, any(), "autosave") }
    }

    private fun syncAnswersItsConflictWithKeepLocal(upload: SaveSyncResult) {
        repo.asksBeforeReplacing = true
        val info = com.nendo.argosy.data.sync.ConflictInfo(
            gameId, "Game", "autosave", java.time.Instant.EPOCH, java.time.Instant.EPOCH, isHashConflict = true, serverSaveId = 70L
        )
        coEvery { orchestrator.openQuestion(any(), any(), any()) } returns null
        coEvery { conflictResolver.analyzeChannel(gameId, emulatorId, "autosave") } returns SyncAnalysis.Conflict(info)
        coEvery { syncQueueManager.awaitResolution(gameId) } returns com.nendo.argosy.data.sync.ConflictResolution.KEEP_LOCAL
        coEvery { apiClient.uploadSave(any(), any(), any(), any(), any(), any(), any()) } returns upload
    }

    @Test
    fun `keeping this computer's save in a Sync conflict locks older versions`() = runTest {
        syncAnswersItsConflictWithKeepLocal(SaveSyncResult.Success(rommSaveId = 80L))

        assertTrue(repo.forceSyncChannel(gameId, emulatorId, "autosave") is ForceSyncResult.Uploaded)

        coVerify { saveCacheDao.lockInsteadOfUploading(gameId, any(), "autosave") }
    }

    @Test
    fun `a failed upload in a Sync conflict leaves older versions waiting`() = runTest {
        syncAnswersItsConflictWithKeepLocal(SaveSyncResult.Error("down"))

        assertTrue(repo.forceSyncChannel(gameId, emulatorId, "autosave") is ForceSyncResult.Error)

        coVerify(exactly = 0) { saveCacheDao.lockInsteadOfUploading(any(), any(), any(), any()) }
    }

    @Test
    fun `Sync goes on when there is nothing to ask`() = runTest {
        coEvery { orchestrator.openQuestion(any(), any(), any()) } returns null
        coEvery { conflictResolver.analyzeChannel(gameId, emulatorId, "autosave") } returns SyncAnalysis.InSync

        assertEquals(ForceSyncResult.AlreadyInSync, repo.forceSyncChannel(gameId, emulatorId, "autosave"))
    }

    @Test
    fun `a card with two files for one save is left alone at launch and in Sync`() = runTest {
        coEvery { orchestrator.holdsTwinnedCard(gameId) } returns true

        assertEquals(PreLaunchSyncResult.LocalIsNewer, repo.preLaunchSyncForGame(gameId, rommId, emulatorId, null, secureSaves = true))
        assertEquals(ForceSyncResult.TwoFilesOnCard, repo.forceSyncChannel(gameId, emulatorId, "autosave"))

        coVerify(exactly = 0) { orchestrator.checkDiskAgainstActive(any<Long>(), any(), any(), any(), any()) }
        coVerify(exactly = 0) { orchestrator.queueUpload(any(), any(), any(), any()) }
        coVerify(exactly = 0) { conflictResolver.analyzeChannel(any(), any(), any()) }
    }

    private suspend fun answersServerInSync(download: SaveSyncResult): ForceSyncResult {
        repo.asksBeforeReplacing = true
        val question = SaveSyncOrchestrator.OpenSaveQuestion("Game", rommId, "/saves/save.srm", asksAtLaunch = false)
        val info = com.nendo.argosy.data.sync.ConflictInfo(
            gameId, "Game", "autosave", java.time.Instant.EPOCH, java.time.Instant.EPOCH, isHashConflict = true, serverSaveId = 60L
        )
        coEvery { orchestrator.openQuestion(gameId, emulatorId, "autosave") } returns question
        coEvery { conflictResolver.analyzeChannel(gameId, emulatorId, "autosave") } returns SyncAnalysis.LocalNewer("/saves/save.srm", "autosave")
        coEvery { conflictResolver.describeQuestion(gameId, "autosave", question) } returns info
        coEvery { syncQueueManager.awaitResolution(gameId) } returns com.nendo.argosy.data.sync.ConflictResolution.KEEP_SERVER
        coEvery { apiClient.downloadSave(any(), any(), any(), any(), any(), any()) } returns download
        return repo.forceSyncChannel(gameId, emulatorId, "autosave")
    }

    @Test
    fun `the server's save chosen in Sync takes back what waited to upload`() = runTest {
        assertEquals(ForceSyncResult.Downloaded("autosave"), answersServerInSync(SaveSyncResult.Success()))

        coVerify(exactly = 1) { orchestrator.dropSupersededUploads(gameId, "autosave") }
        coVerify(exactly = 1) { saveCacheDao.lockInsteadOfUploading(gameId, any(), "autosave") }
    }

    @Test
    fun `a server save that did not arrive leaves the waiting uploads alone`() = runTest {
        answersServerInSync(SaveSyncResult.Error("no network"))

        coVerify(exactly = 0) { orchestrator.dropSupersededUploads(any(), any()) }
        coVerify(exactly = 0) { saveCacheDao.lockInsteadOfUploading(any(), any(), any(), any()) }
    }

    private suspend fun kotlinx.coroutines.test.TestScope.duringATransfer(answer: suspend () -> Unit, settled: () -> Unit) {
        val landed = kotlinx.coroutines.CompletableDeferred<Unit>()
        val transfer = launch { com.nendo.argosy.data.sync.SaveSendGate.ifFree(gameId) { landed.await() } }
        testScheduler.runCurrent()
        val answering = launch { com.nendo.argosy.data.sync.SaveSendGate.answer(gameId) { answer() } }
        testScheduler.runCurrent()
        coVerify(exactly = 0) { orchestrator.dropSupersededUploads(any(), any()) }
        coVerify(exactly = 0) { apiClient.uploadSave(any(), any(), any(), any(), any(), any(), any()) }

        settled()
        landed.complete(Unit)
        transfer.join()
        answering.join()
    }

    @Test
    fun `an old save already on its way when the server's was chosen does not stay the newest`() = runTest {
        repo.asksBeforeReplacing = true
        coEvery { saveSyncDao.getByGameEmulatorAndChannel(any(), any(), any(), any()) } returns storedRow(SaveSyncEntity.STATUS_SYNCED)

        duringATransfer({ repo.settleChosenServer(gameId, "autosave", emulatorId, 60L) }) { newestOnServer(70L, device = "device-1") }

        coVerify(exactly = 1) { orchestrator.dropSupersededUploads(gameId, "autosave") }
        coVerify(exactly = 1) { syncPreferences.declineServerSave(gameId, 70L) }
        coVerify(exactly = 1) { apiClient.uploadSave(gameId, emulatorId, "autosave", true, any(), any(), any()) }
    }

    @Test
    fun `this computer's save is sent after an old one already on its way, not before`() = runTest {
        repo.asksBeforeReplacing = true

        duringATransfer({ keepLocal(shown = 60L) }) { newestOnServer(70L, device = "device-1") }

        coVerify(exactly = 1) { apiClient.uploadSave(gameId, emulatorId, "autosave", true, any(), any(), "/saves/save.srm") }
    }

    private fun questionInSync(answer: com.nendo.argosy.data.sync.ConflictResolution) {
        repo.asksBeforeReplacing = true
        coEvery { orchestrator.openQuestion(any(), any(), any()) } returns null
        coEvery { conflictResolver.analyzeChannel(gameId, emulatorId, "autosave") } returns SyncAnalysis.Conflict(
            com.nendo.argosy.data.sync.ConflictInfo(
                gameId, "Game", "autosave", java.time.Instant.EPOCH, java.time.Instant.EPOCH, isHashConflict = true, serverSaveId = 60L
            )
        )
        coEvery { syncQueueManager.awaitResolution(gameId) } returns answer
        coEvery { saveSyncDao.getByGameEmulatorAndChannel(any(), any(), any(), any()) } returns storedRow(SaveSyncEntity.STATUS_SYNCED)
        coEvery { apiClient.uploadSave(any(), any(), any(), any(), any(), any(), any()) } returns SaveSyncResult.Success()
        coEvery { apiClient.downloadSave(any(), any(), any(), any(), any(), any()) } returns SaveSyncResult.Success()
    }

    @Test
    fun `keep mine in Sync takes back what waited in that slot`() = runTest {
        questionInSync(com.nendo.argosy.data.sync.ConflictResolution.KEEP_LOCAL)

        assertEquals(ForceSyncResult.Uploaded(null), repo.forceSyncChannel(gameId, emulatorId, "autosave"))

        coVerify(exactly = 1) { orchestrator.dropSupersededUploads(gameId, "autosave") }
    }

    @Test
    fun `an answer in Sync changes nothing and stays open while an earlier save is still on its way`() = runTest {
        questionInSync(com.nendo.argosy.data.sync.ConflictResolution.KEEP_SERVER)
        val landed = kotlinx.coroutines.CompletableDeferred<Unit>()
        val transfer = launch { com.nendo.argosy.data.sync.SaveSendGate.ifFree(gameId) { landed.await() } }
        testScheduler.runCurrent()

        assertEquals(ForceSyncResult.StillSending, repo.forceSyncChannel(gameId, emulatorId, "autosave"))

        coVerify(exactly = 0) { apiClient.downloadSave(any(), any(), any(), any(), any(), any()) }
        coVerify(exactly = 0) { orchestrator.dropSupersededUploads(any(), any()) }
        coVerify(exactly = 1) { saveSyncDao.upsert(match { it.syncStatus == SaveSyncEntity.STATUS_CONFLICT && it.rommSaveId == 60L }) }
        landed.complete(Unit)
        transfer.join()
    }

    private suspend fun unshownOwn(shownServer: Long? = 60L, shownAt: String? = null, shownPath: String? = null) =
        repo.ownUploadUnshown(gameId, rommId, emulatorId, "autosave", shownServer, shownAt?.let(java.time.Instant::parse), shownPath)?.id

    @Test
    fun `only this device's own newest save that the question did not show asks again`() = runTest {
        newestOnServer(70L, device = "phone")
        assertEquals(null, unshownOwn())

        newestOnServer(70L, device = "device-1")
        assertEquals(70L, unshownOwn())
        assertEquals(null, unshownOwn(shownServer = 70L))
        assertEquals(70L, unshownOwn(shownAt = "2025-01-15T11:00:00Z"))
        assertEquals(null, unshownOwn(shownAt = "2025-01-15T12:00:00Z"))

        coEvery { orchestrator.isNoNewerThan(any(), gameId, emulatorId, "/saves/save.srm") } returns true
        assertEquals(null, unshownOwn(shownPath = "/saves/save.srm"))

        coEvery { syncPreferences.isServerSaveDeclined(gameId, 70L) } returns true
        assertEquals(null, unshownOwn())
    }

    @Test
    fun `Sync asks again when this device uploaded a newer save than the question showed, then does as told`() = runTest {
        questionInSync(com.nendo.argosy.data.sync.ConflictResolution.KEEP_SERVER)
        coEvery { orchestrator.rommIdOf(gameId) } returns rommId
        coEvery { apiClient.checkSavesForGame(gameId, rommId) } returns listOf(makeServerSave(70L).copy(originDeviceId = "device-1"))

        assertEquals(ForceSyncResult.Downloaded("autosave"), repo.forceSyncChannel(gameId, emulatorId, "autosave"))

        val newer = java.time.Instant.parse("2025-01-15T12:00:00Z")
        io.mockk.coVerifyOrder {
            syncQueueManager.addConflict(match { it.localTimestamp == java.time.Instant.EPOCH })
            syncQueueManager.addConflict(match { it.localTimestamp == newer })
            apiClient.downloadSave(any(), any(), any(), any(), any(), any())
        }
        coVerify(exactly = 2) { syncQueueManager.awaitResolution(gameId) }
    }

    @Test
    fun `a listed question without a save id settles on the save that was fetched`() = runTest {
        repo.asksBeforeReplacing = true
        coEvery { saveSyncDao.getByGameEmulatorAndChannel(any(), any(), any(), any()) } returns storedRow(SaveSyncEntity.STATUS_SYNCED)
        newestOnServer(70L, device = "device-1")

        repo.settleChosenServer(gameId, "autosave", emulatorId, null)

        coVerify(exactly = 1) { syncPreferences.declineServerSave(gameId, 70L) }
        coVerify(exactly = 1) { apiClient.uploadSave(gameId, emulatorId, "autosave", true, any(), any(), "/saves/save.srm") }
    }

    @Test
    fun `a restored version takes back every other one that waited in its slot`() = runTest {
        repo.asksBeforeReplacing = true
        repo.takeBackAllBut(gameId, "Before boss", 62L)

        coVerify(exactly = 1) { orchestrator.dropSupersededUploads(gameId, "Before boss", 62L) }
        coVerify(exactly = 1) { saveCacheDao.lockInsteadOfUploading(gameId, any(), "Before boss", 62L) }
        coVerify(exactly = 0) { saveCacheDao.lockInsteadOfUploading(gameId, any(), any(), -1) }
    }

    private suspend fun syncSendsANewerLocalSave(upload: SaveSyncResult): ForceSyncResult {
        repo.asksBeforeReplacing = true
        coEvery { orchestrator.openQuestion(any(), any(), any()) } returns null
        coEvery { conflictResolver.analyzeChannel(gameId, emulatorId, "autosave") } returns SyncAnalysis.LocalNewer("/saves/save.srm", "autosave")
        coEvery { apiClient.uploadSave(any(), any(), any(), any(), any(), any(), any()) } returns upload
        return repo.forceSyncChannel(gameId, emulatorId, "autosave")
    }

    @Test
    fun `Sync takes back older versions once it has sent the newer save`() = runTest {
        assertTrue(syncSendsANewerLocalSave(SaveSyncResult.Success(rommSaveId = 81L)) is ForceSyncResult.Uploaded)

        coVerify { saveCacheDao.lockInsteadOfUploading(gameId, any(), "autosave") }
        coVerify { orchestrator.dropSupersededUploads(gameId, "autosave", any()) }
    }

    @Test
    fun `Sync leaves older versions waiting when the newer save did not arrive`() = runTest {
        assertTrue(syncSendsANewerLocalSave(SaveSyncResult.Error("down")) is ForceSyncResult.Error)

        coVerify(exactly = 0) { saveCacheDao.lockInsteadOfUploading(any(), any(), any(), any()) }
        coVerify(exactly = 0) { orchestrator.dropSupersededUploads(any(), any(), any()) }
    }

    private var slotInPlay: String? = "Second"

    private fun launchesFromTheSlotInPlay() {
        val engine = mockk<com.nendo.argosy.data.sync.snapshot.SnapshotSyncEngine> { coEvery { isEligible(any()) } returns false }
        val active = mockk<ActiveSaveRepository> { coEvery { getActiveChannel(gameId) } answers { slotInPlay } }
        val games = mockk<com.nendo.argosy.data.local.dao.GameDao> {
            coEvery { getById(gameId) } returns mockk(relaxed = true) { every { localPath } returns "/roms/Harbor.gba" }
        }
        val router = com.nendo.argosy.data.sync.snapshot.SnapshotSyncRouter(engine, active, games)
        repo = SaveSyncRepository(
            apiClient, conflictResolver, orchestrator, entityManager, stateCacheManager, syncQueueManager, saveSyncDao, saveCacheDao,
            syncPreferences, strategySelector, mockk(relaxed = true), recoveryGate, dagger.Lazy { router }
        )
        coEvery { saveSyncDao.getByGameEmulatorAndChannel(any(), any(), "Second", any()) } returns
            storedRow(SaveSyncEntity.STATUS_SYNCED).copy(channelName = "Second", rommSaveId = 50L)
        coEvery { saveSyncDao.getByGameEmulatorAndChannel(any(), any(), "autosave", any()) } returns storedRow(SaveSyncEntity.STATUS_SYNCED)
    }

    private suspend fun starts() = repo.preLaunchSyncForGame(gameId, rommId, emulatorId, channelName = null, secureSaves = true)

    private fun newerOnServer(id: Long, slot: String) =
        makeServerSave(id, slot, listOf(RomMDeviceSync(deviceId = "device-1", isCurrent = false)))

    @Test
    fun `a newer autosave leaves a game on another slot alone and arrives once the player switches back`() = runTest {
        launchesFromTheSlotInPlay()
        val servers = listOf<() -> Unit>(
            { negotiateAnswers(op(ReconcileAction.DOWNLOAD, "autosave", 70L), op(ReconcileAction.NO_OP, "Second", 50L)) },
            {
                every { strategySelector.current() } returns mockk<LegacySaveSyncStrategy>(relaxed = true)
                coEvery { apiClient.checkSavesForGame(any(), any()) } returns listOf(newerOnServer(70L, "autosave"), makeServerSave(50L, "Second"))
            }
        )
        servers.forEach { server ->
            server()
            slotInPlay = "Second"
            assertEquals(PreLaunchSyncResult.LocalIsNewer, starts())

            listOf("autosave", "Harbor", null).forEach { latest ->
                slotInPlay = latest
                assertEquals(70L, (starts() as PreLaunchSyncResult.ServerIsNewer).serverSaveId)
            }
        }
        coVerify { orchestrator.checkDiskAgainstActive(gameId, emulatorId, "Second", true, any()) }
        coVerify { orchestrator.checkDiskAgainstActive(gameId, emulatorId, null, true, any()) }
    }

    @Test
    fun `the question at the start of a game is about the slot it is on`() = runTest {
        launchesFromTheSlotInPlay()
        coEvery { saveCacheDao.hasNeedingRemoteSync(gameId, "Second") } returns true
        val servers = listOf<() -> Unit>(
            { negotiateAnswers(op(ReconcileAction.CONFLICT, "Second", 51L), op(ReconcileAction.CONFLICT, "autosave", 70L)) },
            {
                every { strategySelector.current() } returns mockk<LegacySaveSyncStrategy>(relaxed = true)
                coEvery { apiClient.checkSavesForGame(any(), any()) } returns listOf(newerOnServer(51L, "Second"), newerOnServer(70L, "autosave"))
            }
        )
        servers.forEach { server ->
            server()
            val asked = starts() as PreLaunchSyncResult.LocalModified
            assertEquals("Second", asked.channelName)
            assertEquals(51L, asked.serverSaveId)
        }
    }

    @Test
    fun `the question at the start of a game shows the date of the file on disk and of the slot's server save`() = runTest {
        val file = File.createTempFile("second", ".srm").apply { writeText("abc"); setLastModified(1_790_000_000_000L) }
        val offered = com.nendo.argosy.domain.model.SaveChoiceDetails(java.time.Instant.parse("2026-10-01T00:00:00Z"), 9L)
        coEvery { apiClient.describeServerSave(51L) } returns offered
        launchesFromTheSlotInPlay()
        coEvery { saveSyncDao.getByGameEmulatorAndChannel(any(), any(), "Second", any()) } returns
            storedRow(SaveSyncEntity.STATUS_SYNCED).copy(channelName = "Second", localSavePath = file.path)
        negotiateAnswers(op(ReconcileAction.CONFLICT, "Second", 51L))

        repo.asksBeforeReplacing = true
        val shown = repo.describeChoice(gameId, starts() as PreLaunchSyncResult.LocalModified)

        assertEquals(java.time.Instant.ofEpochMilli(1_790_000_000_000L), shown?.first?.savedAt)
        assertEquals(offered, shown?.second)
        file.delete()
    }

    @Test
    fun `a slot RomM does not know, or no longer has, starts with the save on this computer`() = runTest {
        launchesFromTheSlotInPlay()
        coEvery { apiClient.checkSavesForGame(any(), any()) } returns listOf(newerOnServer(70L, "autosave"))
        assertEquals(PreLaunchSyncResult.NoServerSave, starts())
        coEvery { saveCacheDao.hasNeedingRemoteSync(gameId, "Second") } returns true
        assertEquals(PreLaunchSyncResult.LocalIsNewer, starts())

        negotiateAnswers(op(ReconcileAction.DOWNLOAD, "autosave", 70L))
        assertEquals(PreLaunchSyncResult.LocalIsNewer, starts())
        coVerify(exactly = 0) { orchestrator.queueUpload(any(), any(), any(), any()) }

        negotiateAnswers(op(ReconcileAction.DOWNLOAD, "autosave", 70L), op(ReconcileAction.UPLOAD, "Second"))
        assertEquals(PreLaunchSyncResult.LocalIsNewer, starts())
        coVerify(exactly = 1) { orchestrator.queueUpload(gameId, emulatorId, any(), "Second") }
        coVerify(exactly = 1) { orchestrator.queueUpload(any(), any(), any(), any()) }
    }

    @Test
    fun `a start without RomM changes nothing and the next one with it syncs the slot in play`() = runTest {
        launchesFromTheSlotInPlay()
        every { strategySelector.current() } returns negotiator
        coEvery { negotiator.planForGame(any(), any()) } returns null
        assertEquals(PreLaunchSyncResult.NoConnection, starts())
        coVerify(exactly = 0) { orchestrator.queueUpload(any(), any(), any(), any()) }

        negotiateAnswers(op(ReconcileAction.DOWNLOAD, "Second", 52L), op(ReconcileAction.DOWNLOAD, "autosave", 70L))
        coEvery { saveCacheDao.getActive(any(), any()) } returns activeRow(rommSaveId = 50L, channelName = "Second")
        val started = starts() as PreLaunchSyncResult.ServerIsNewer
        assertEquals("Second", started.channelName)
        assertEquals(52L, started.serverSaveId)
    }
}
