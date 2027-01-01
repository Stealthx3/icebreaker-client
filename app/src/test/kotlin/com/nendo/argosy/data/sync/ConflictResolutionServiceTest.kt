package com.nendo.argosy.data.sync

import com.nendo.argosy.data.local.dao.PendingConflictDao
import com.nendo.argosy.data.local.entity.PendingConflictEntity
import com.nendo.argosy.data.repository.SaveSyncRepository
import com.nendo.argosy.data.repository.SaveSyncResult
import io.mockk.coEvery
import io.mockk.coVerify
import io.mockk.mockk
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertTrue
import org.junit.Test

class ConflictResolutionServiceTest {
    private val pendingConflictDao: PendingConflictDao = mockk(relaxed = true)
    private val saveSyncRepository: SaveSyncRepository = mockk(relaxed = true)
    private val gameDao: com.nendo.argosy.data.local.dao.GameDao = mockk(relaxed = true)
    private val saveCacheManager: com.nendo.argosy.data.repository.SaveCacheManager = mockk(relaxed = true)
    private val guard: MisplacedSaveGuard = mockk(relaxed = true)
    private val activeSaves = mockk<com.nendo.argosy.data.repository.ActiveSaveRepository>(relaxed = true) {
        coEvery { isInPlay(any(), any(), any()) } returns true
    }
    private val service = ConflictResolutionService(pendingConflictDao, saveSyncRepository, gameDao, { saveCacheManager }, { guard }, activeSaves)

    init {
        coEvery { saveSyncRepository.ownUploadUnshown(any(), any(), any(), any(), any(), any(), any()) } returns null
        coEvery { saveSyncRepository.newerUnshown(any(), any(), any(), any()) } returns null
    }

    private fun version(id: Long, day: Int, hash: String, rommSaveId: Long? = null, channel: String = "Before boss") =
        com.nendo.argosy.data.local.entity.SaveCacheEntity(
            id = id, gameId = 1L, emulatorId = "retroarch",
            cachedAt = java.time.Instant.parse("2026-10-0${day}T00:00:00Z"),
            saveSize = 3, cachePath = "1/$id/save.srm", channelName = channel, contentHash = hash,
            rommSaveId = rommSaveId
        )

    private fun givenSlot(vararg versions: com.nendo.argosy.data.local.entity.SaveCacheEntity) {
        coEvery { gameDao.getById(1L) } returns mockk(relaxed = true) { io.mockk.every { rommId } returns 100L }
        coEvery { saveCacheManager.getCachesForGameOnce(1L) } returns versions.toList()
        versions.forEach { v -> io.mockk.every { saveCacheManager.getCacheFile(v) } returns java.io.File("/cache/${v.id}") }
        coEvery { saveSyncRepository.uploadCacheEntry(any(), any(), any(), any(), any(), any(), any(), any(), any(), any()) } returns SaveSyncResult.Success(rommSaveId = 11L)
    }

    private fun newerOnRomM(id: Long) = com.nendo.argosy.data.remote.romm.RomMSave(
        id = id, romId = 100L, userId = 1L, fileName = "save.srm", downloadPath = "/saves/save.srm",
        emulator = "retroarch", updatedAt = "2026-10-05T00:00:00Z", slot = "Before boss", contentHash = "phone"
    )

    @Test
    fun `keep mine uploads nothing over a newer save the list did not show and lists that one`() = runTest {
        givenSlot(version(20L, 1, "a"))
        coEvery { saveSyncRepository.newerUnshown(1L, 100L, "Before boss", conflict.rommSaveId) } returns newerOnRomM(71L)

        assertTrue(service.resolve(conflict.copy(slot = "Before boss"), ConflictResolution.KEEP_LOCAL) is ConflictResolutionOutcome.Failed)

        coVerify(exactly = 0) { saveSyncRepository.uploadCacheEntry(any(), any(), any(), any(), any(), any(), any(), any(), any(), any()) }
        coVerify(exactly = 0) { saveSyncRepository.uploadSave(any(), any(), any(), any(), any(), any(), any()) }
        coVerify(exactly = 0) { pendingConflictDao.dismiss(any()) }
        coVerify(exactly = 1) { pendingConflictDao.upsert(match { it.id == conflict.id && it.rommSaveId == 71L && it.serverHash == "phone" }) }
    }

    @Test
    fun `keep mine for a misplaced save uploads nothing over a newer save from another device`() = runTest {
        coEvery { gameDao.getById(1L) } returns mockk(relaxed = true) { io.mockk.every { rommId } returns 100L }
        val misplaced = conflict.copy(
            slot = "Before boss", reason = MisplacedSaveGuard.REASON,
            serverUpdatedAt = java.time.Instant.parse("2026-10-02T00:00:00Z")
        )
        coEvery { saveSyncRepository.newerUnshown(1L, 100L, "Before boss", misplaced.rommSaveId) } returns newerOnRomM(71L)

        assertTrue(service.resolve(misplaced, ConflictResolution.KEEP_LOCAL) is ConflictResolutionOutcome.Failed)

        coVerify(exactly = 0) { guard.continueFromWritten(any(), any()) }
        coVerify(exactly = 1) { pendingConflictDao.upsert(match { it.id == misplaced.id && it.rommSaveId == 71L }) }
    }

    @Test
    fun `a hardcore downgrade is not held up by the save it replaces`() = runTest {
        coEvery { gameDao.getById(1L) } returns mockk(relaxed = true) { io.mockk.every { rommId } returns 100L }
        val downgrade = conflict.copy(
            slot = "Before boss", rommSaveId = null, isHardcoreDowngrade = true,
            serverUpdatedAt = java.time.Instant.parse("2026-10-06T00:00:00Z"), discoveredAt = java.time.Instant.parse("2026-10-06T00:00:00Z")
        )
        coEvery { saveSyncRepository.newerUnshown(any(), any(), any(), any()) } returns newerOnRomM(71L)

        service.resolve(downgrade, ConflictResolution.KEEP_LOCAL)

        coVerify(exactly = 0) { pendingConflictDao.upsert(any()) }
    }

    @Test
    fun `keep local for a named slot uploads every unsynced version oldest first, not the disk`() = runTest {
        givenSlot(version(20L, 1, "a"), version(21L, 2, "b"), version(22L, 3, "c", channel = "autosave"))

        assertTrue(service.resolve(conflict.copy(slot = "Before boss"), ConflictResolution.KEEP_LOCAL) is ConflictResolutionOutcome.Resolved)

        io.mockk.coVerifyOrder {
            saveSyncRepository.uploadCacheEntry(1L, 100L, "retroarch", "Before boss", java.io.File("/cache/20"), "a", true, 20L, any())
            saveSyncRepository.uploadCacheEntry(1L, 100L, "retroarch", "Before boss", java.io.File("/cache/21"), "b", false, 21L, any())
        }
        coVerify(exactly = 0) { saveSyncRepository.uploadCacheEntry(any(), any(), any(), any(), any(), any(), any(), 22L, any()) }
        coVerify(exactly = 0) { saveSyncRepository.uploadSave(any(), any(), any(), any(), any(), any()) }
    }

    @Test
    fun `keeping saves over a hardcore one uploads the unsynced chain with the approval on the first push`() = runTest {
        givenSlot(
            version(19L, 1, "pushed", channel = "autosave").copy(lastSyncedAt = java.time.Instant.parse("2026-10-01T00:00:00Z")),
            version(20L, 2, "a", channel = "autosave"),
            version(21L, 3, "b", channel = "autosave")
        )

        assertTrue(
            service.resolve(conflict.copy(slot = null, rommSaveId = null, isHardcoreDowngrade = true), ConflictResolution.KEEP_LOCAL)
                is ConflictResolutionOutcome.Resolved
        )

        io.mockk.coVerifyOrder {
            saveSyncRepository.uploadCacheEntry(1L, 100L, "retroarch", "autosave", java.io.File("/cache/20"), "a", true, 20L, any(), true)
            saveSyncRepository.uploadCacheEntry(1L, 100L, "retroarch", "autosave", java.io.File("/cache/21"), "b", false, 21L, any(), false)
        }
        coVerify(exactly = 0) { saveSyncRepository.uploadCacheEntry(any(), any(), any(), any(), any(), any(), any(), 19L, any(), any()) }
        coVerify(exactly = 0) { saveSyncRepository.approveHardcoreDowngrade(any(), any(), any()) }
        coVerify(exactly = 0) { saveSyncRepository.uploadSave(any(), any(), any(), any(), any(), any()) }
    }

    @Test
    fun `a hardcore approval with nothing cached pushes the live save approved`() = runTest {
        givenSlot()
        coEvery { saveSyncRepository.approveHardcoreDowngrade(1L, "retroarch", null) } returns SaveSyncResult.Success()

        service.resolve(conflict.copy(slot = null, isHardcoreDowngrade = true), ConflictResolution.KEEP_LOCAL)

        coVerify { saveSyncRepository.approveHardcoreDowngrade(1L, "retroarch", null) }
    }

    @Test
    fun `versions older than the last synced one stay local`() = runTest {
        givenSlot(version(19L, 1, "old"), version(20L, 2, "synced", rommSaveId = 7L), version(21L, 3, "new"))

        service.resolve(conflict.copy(slot = "Before boss"), ConflictResolution.KEEP_LOCAL)

        coVerify(exactly = 1) { saveSyncRepository.uploadCacheEntry(any(), any(), any(), any(), any(), any(), any(), any(), any()) }
        coVerify { saveSyncRepository.uploadCacheEntry(any(), any(), any(), any(), any(), "new", true, 21L, any()) }
    }

    @Test
    fun `keep local keeps the other device's save in local history before uploading`() = runTest {
        givenSlot(version(21L, 2, "b"))

        service.resolve(conflict.copy(slot = "Before boss"), ConflictResolution.KEEP_LOCAL)

        io.mockk.coVerifyOrder {
            saveSyncRepository.downloadAndCacheSave(9L, 1L, "Before boss", false)
            saveSyncRepository.uploadCacheEntry(any(), any(), any(), any(), any(), any(), any(), 21L, any())
        }
    }

    @Test
    fun `a failed link stops the chain`() = runTest {
        givenSlot(version(20L, 1, "a"), version(21L, 2, "b"))
        coEvery { saveSyncRepository.uploadCacheEntry(any(), any(), any(), any(), any(), any(), any(), 20L, any()) } returns SaveSyncResult.Error("offline")

        assertTrue(service.resolve(conflict.copy(slot = "Before boss"), ConflictResolution.KEEP_LOCAL) is ConflictResolutionOutcome.Failed)
        coVerify(exactly = 0) { saveSyncRepository.uploadCacheEntry(any(), any(), any(), any(), any(), any(), any(), 21L, any()) }
    }

    private val conflict = PendingConflictEntity(
        id = 5L,
        gameId = 1L,
        rommSaveId = 9L,
        fileName = "autosave",
        slot = "autosave",
        emulator = "retroarch",
        localUpdatedAt = null,
        serverUpdatedAt = null
    )

    @Test
    fun `keep local dismisses the conflict once the upload succeeds`() = runTest {
        coEvery { saveSyncRepository.uploadSave(1L, "retroarch", "autosave", true, any(), any()) } returns SaveSyncResult.Success(rommSaveId = 10L)

        assertTrue(service.resolve(conflict, ConflictResolution.KEEP_LOCAL) is ConflictResolutionOutcome.Resolved)
        coVerify { pendingConflictDao.dismiss(5L) }
        coVerify(exactly = 1) { saveSyncRepository.takeBackWaiting(conflict.gameId, conflict.slot) }
    }

    @Test
    fun `a failed upload leaves the conflict open`() = runTest {
        coEvery { saveSyncRepository.uploadSave(any(), any(), any(), any(), any(), any()) } returns SaveSyncResult.Error("offline")

        assertTrue(service.resolve(conflict, ConflictResolution.KEEP_LOCAL) is ConflictResolutionOutcome.Failed)
        coVerify(exactly = 0) { pendingConflictDao.dismiss(any()) }
        coVerify(exactly = 0) { saveSyncRepository.takeBackWaiting(any(), any()) }
    }

    @Test
    fun `a download that needs a hardcore decision leaves the conflict open`() = runTest {
        coEvery { saveSyncRepository.downloadSave(any(), any(), any(), any(), any()) } returns SaveSyncResult.NeedsHardcoreResolution(
            tempFilePath = "/tmp/x", gameId = 1L, gameName = "Game", emulatorId = "retroarch",
            targetPath = "/saves/x.srm", isFolderBased = false, channelName = "autosave"
        )

        assertTrue(service.resolve(conflict, ConflictResolution.KEEP_SERVER) is ConflictResolutionOutcome.Failed)
        coVerify(exactly = 0) { pendingConflictDao.dismiss(any()) }
    }

    @Test
    fun `keep server dismisses the conflict once the download succeeds`() = runTest {
        coEvery { saveSyncRepository.downloadSave(1L, "retroarch", "autosave", any(), 9L) } returns SaveSyncResult.Success()

        assertTrue(service.resolve(conflict, ConflictResolution.KEEP_SERVER) is ConflictResolutionOutcome.Resolved)
        coVerify { pendingConflictDao.dismiss(5L) }
    }

    @Test
    fun `keep server takes back what waited to upload once the save is in place, and only then`() = runTest {
        coEvery { saveSyncRepository.downloadSave(any(), any(), any(), any(), any(), any()) } returns SaveSyncResult.Error("no network")
        service.resolve(conflict, ConflictResolution.KEEP_SERVER)
        coVerify(exactly = 0) { saveSyncRepository.settleChosenServer(any(), any(), any(), any()) }

        coEvery { saveSyncRepository.downloadSave(any(), any(), any(), any(), any(), any()) } returns SaveSyncResult.Success()
        service.resolve(conflict, ConflictResolution.KEEP_SERVER)
        coVerify(exactly = 1) { saveSyncRepository.settleChosenServer(conflict.gameId, conflict.slot, any(), conflict.rommSaveId) }
    }

    @Test
    fun `an answer changes nothing and stays listed while an earlier save is still on its way`() = runTest {
        givenSlot(version(20L, 1, "a"))

        SaveSendGate.ifFree(1L) {
            assertTrue(service.resolve(conflict.copy(slot = "Before boss"), ConflictResolution.KEEP_SERVER) is ConflictResolutionOutcome.Failed)
        }

        coVerify(exactly = 0) { saveSyncRepository.downloadSave(any(), any(), any(), any(), any(), any()) }
        coVerify(exactly = 0) { saveSyncRepository.settleChosenServer(any(), any(), any(), any()) }
        coVerify(exactly = 0) { pendingConflictDao.dismiss(any()) }
    }

    @Test
    fun `keep server asks again when this device uploaded a newer save than the listed one`() = runTest {
        coEvery { gameDao.getById(1L) } returns mockk(relaxed = true) { io.mockk.every { rommId } returns 100L }
        val newer = newerOnRomM(71L)
        coEvery { saveSyncRepository.ownUploadUnshown(1L, 100L, any(), conflict.slot, conflict.rommSaveId, any(), any()) } returns newer

        assertTrue(service.resolve(conflict, ConflictResolution.KEEP_SERVER) is ConflictResolutionOutcome.Failed)

        coVerify(exactly = 0) { saveSyncRepository.downloadSave(any(), any(), any(), any(), any(), any()) }
        coVerify(exactly = 0) { pendingConflictDao.dismiss(any()) }
        coVerify(exactly = 1) {
            pendingConflictDao.upsert(
                match {
                    it.id == conflict.id && it.rommSaveId == conflict.rommSaveId &&
                        it.localUpdatedAt == com.nendo.argosy.data.repository.SaveSyncApiClient.parseTimestamp(newer.updatedAt)
                }
            )
        }
    }

    @Test
    fun `a listed question without a save id settles on the one that was fetched`() = runTest {
        coEvery { saveSyncRepository.downloadSave(any(), any(), any(), any(), any(), any()) } returns SaveSyncResult.Success(rommSaveId = 72L)

        service.resolve(conflict.copy(rommSaveId = null), ConflictResolution.KEEP_SERVER)

        coVerify(exactly = 1) { saveSyncRepository.settleChosenServer(conflict.gameId, conflict.slot, any(), 72L) }
    }

    @Test
    fun `keep local for the default slot sends its kept version while the game is on another slot`() = runTest {
        givenSlot(version(30L, 1, "a", channel = "autosave"))
        coEvery { activeSaves.isInPlay(1L, "autosave", any()) } returns false

        assertTrue(service.resolve(conflict.copy(slot = "autosave"), ConflictResolution.KEEP_LOCAL) is ConflictResolutionOutcome.Resolved)

        coVerify(exactly = 1) { saveSyncRepository.uploadCacheEntry(1L, 100L, "retroarch", "autosave", java.io.File("/cache/30"), "a", true, 30L, any(), any()) }
        coVerify(exactly = 0) { saveSyncRepository.uploadSave(any(), any(), any(), any(), any(), any(), any()) }
    }
}
