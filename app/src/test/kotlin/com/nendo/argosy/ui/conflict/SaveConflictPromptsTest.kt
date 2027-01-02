package com.nendo.argosy.ui.conflict

import com.nendo.argosy.data.emulator.SaveConflictEvent
import com.nendo.argosy.data.local.dao.PendingConflictDao
import com.nendo.argosy.data.repository.SaveSyncRepository
import com.nendo.argosy.data.sync.ConflictResolutionService
import io.mockk.coEvery
import io.mockk.coVerify
import io.mockk.every
import io.mockk.mockk
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.runTest
import org.junit.Test
import java.time.Instant

class SaveConflictPromptsTest {
    private val pendingConflictDao: PendingConflictDao = mockk(relaxed = true)
    private val conflictResolutionService: ConflictResolutionService = mockk(relaxed = true)
    private val saveSyncRepository: SaveSyncRepository = mockk(relaxed = true)
    private val sessionConflict = MutableStateFlow<SaveConflictEvent?>(null)

    private fun prompts(scope: kotlinx.coroutines.CoroutineScope) = SaveConflictPrompts(
        application = mockk(relaxed = true),
        playSessionTracker = mockk(relaxed = true) { every { pendingSessionConflict } returns sessionConflict },
        gameRepository = mockk(relaxed = true),
        pendingConflictDao = pendingConflictDao,
        conflictResolutionService = conflictResolutionService,
        saveSyncRepository = saveSyncRepository,
        syncQueueManager = mockk(relaxed = true) { every { pendingConflicts } returns MutableStateFlow(emptyList()) },
        resolveSnapshotConflict = mockk(relaxed = true)
    ).apply {
        asksBeforeReplacing = true
        start(scope)
    }

    @Test
    fun `keep mine uploads nothing when the entry was removed while the dialog was open`() = runTest(UnconfinedTestDispatcher()) {
        val dialog = prompts(backgroundScope)
        sessionConflict.value = SaveConflictEvent(
            gameId = 1L, emulatorId = "retroarch", channelName = "autosave",
            localTimestamp = Instant.EPOCH, serverTimestamp = Instant.EPOCH, conflictId = 5L
        )
        coEvery { pendingConflictDao.getById(5L) } returns null

        dialog.forceUploadConflictSave()

        coVerify(exactly = 0) { saveSyncRepository.uploadSave(any(), any(), any(), any(), any(), any(), any()) }
        coVerify(exactly = 0) { conflictResolutionService.resolve(any(), any()) }
    }

    private fun keepsMineWithoutAnEntry(scope: kotlinx.coroutines.CoroutineScope, upload: com.nendo.argosy.data.repository.SaveSyncResult) {
        coEvery { saveSyncRepository.uploadSave(any(), any(), any(), any(), any(), any(), any()) } returns upload
        val dialog = prompts(scope)
        sessionConflict.value = SaveConflictEvent(
            gameId = 1L, emulatorId = "retroarch", channelName = "autosave", localTimestamp = Instant.EPOCH, serverTimestamp = Instant.EPOCH
        )
        dialog.forceUploadConflictSave()
    }

    @Test
    fun `keep mine at session end takes older versions off the upload list`() = runTest(UnconfinedTestDispatcher()) {
        keepsMineWithoutAnEntry(backgroundScope, com.nendo.argosy.data.repository.SaveSyncResult.Success(rommSaveId = 80L))

        coVerify(exactly = 1) { saveSyncRepository.takeBackWaiting(1L, "autosave") }
    }

    @Test
    fun `a failed upload at session end leaves older versions waiting`() = runTest(UnconfinedTestDispatcher()) {
        keepsMineWithoutAnEntry(backgroundScope, com.nendo.argosy.data.repository.SaveSyncResult.Error("down"))

        coVerify(exactly = 0) { saveSyncRepository.takeBackWaiting(any(), any()) }
    }

    private fun skipsWithoutAnEntry(scope: kotlinx.coroutines.CoroutineScope) {
        val dialog = prompts(scope)
        sessionConflict.value = SaveConflictEvent(
            gameId = 1L, emulatorId = "retroarch", channelName = "autosave", localTimestamp = Instant.EPOCH, serverTimestamp = Instant.EPOCH
        )
        dialog.dismissSaveConflict()
    }

    @Test
    fun `skipping at session end takes back the queued upload too, not only the upload list`() = runTest(UnconfinedTestDispatcher()) {
        skipsWithoutAnEntry(backgroundScope)

        coVerify(exactly = 1) { saveSyncRepository.takeBackWaiting(1L, "autosave") }
        coVerify(exactly = 1) { saveSyncRepository.clearDirtyFlags(1L) }
    }

    @Test
    fun `an answer at session end changes nothing while an earlier save is still on its way`() = runTest(UnconfinedTestDispatcher()) {
        com.nendo.argosy.data.sync.SaveSendGate.ifFree(1L) {
            keepsMineWithoutAnEntry(backgroundScope, com.nendo.argosy.data.repository.SaveSyncResult.Success(rommSaveId = 80L))
            kotlinx.coroutines.delay(com.nendo.argosy.data.sync.SaveSendGate.ANSWER_WAIT_MS * 2)
        }

        coVerify(exactly = 0) { saveSyncRepository.uploadSave(any(), any(), any(), any(), any(), any(), any()) }
        coVerify(exactly = 0) { saveSyncRepository.takeBackWaiting(any(), any()) }
    }
}
