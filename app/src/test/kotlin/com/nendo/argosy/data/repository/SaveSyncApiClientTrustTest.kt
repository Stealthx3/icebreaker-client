package com.nendo.argosy.data.repository

import com.nendo.argosy.data.local.dao.GameDao
import com.nendo.argosy.data.local.dao.SaveSyncDao
import com.nendo.argosy.data.local.entity.GameEntity
import com.nendo.argosy.data.local.entity.SaveSyncEntity
import com.nendo.argosy.data.model.GameSource
import com.nendo.argosy.data.remote.romm.RomMApi
import com.nendo.argosy.data.remote.romm.RomMDevice
import com.nendo.argosy.data.remote.romm.RomMSave
import io.mockk.coEvery
import io.mockk.coVerify
import io.mockk.mockk
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import retrofit2.Response

class SaveSyncApiClientTrustTest {

    private val api = mockk<RomMApi>(relaxed = true)
    private val saveSyncDao = mockk<SaveSyncDao>(relaxed = true)
    private val gameDao = mockk<GameDao>(relaxed = true)
    private val emulatorResolver = mockk<com.nendo.argosy.data.emulator.EmulatorResolver>(relaxed = true)
    private val savePathResolver = mockk<com.nendo.argosy.data.sync.SavePathResolver>(relaxed = true)
    private val uploader = mockk<SaveUploader>(relaxed = true)
    private val snapshots = mockk<com.nendo.argosy.data.sync.snapshot.SnapshotSyncRouter>(relaxed = true)
    private val activeSaves = mockk<ActiveSaveRepository>(relaxed = true) { coEvery { isInPlay(any(), any(), any()) } returns true }
    private val client = SaveSyncApiClient(
        saveSyncDao, mockk(relaxed = true), emulatorResolver, mockk(relaxed = true), gameDao, savePathResolver,
        mockk(relaxed = true), mockk(relaxed = true), mockk(relaxed = true), mockk(relaxed = true), mockk(relaxed = true),
        mockk(relaxed = true), { uploader }, { mockk() }, mockk(relaxed = true), { snapshots }, activeSaves
    ).also {
        it.setApi(api)
        it.setDeviceId("this")
        it.asksBeforeReplacing = true
    }

    private fun save(origin: String?) = RomMSave(
        id = 70L, romId = 100L, userId = 1L, fileName = "Game.srm", updatedAt = "2026-12-16T10:00:00Z", slot = "autosave",
        originDeviceId = origin
    )

    private suspend fun distrusts(origin: String?): Boolean {
        coEvery { api.getSave(70L) } returns Response.success(save(origin))
        coEvery { api.getSavesByRom(100L) } returns Response.success(listOf(save(origin)))
        coEvery { api.getDevices() } returns Response.success(listOf(RomMDevice("phone", "Google Pixel 9", "android", "argosy", "3.5.0")))
        return client.distrustsServerSave(70L, ownServerSaveId = null)
    }

    @Test
    fun `a save from a device the server no longer lists asks, one without a device or from a phone does not`() = runTest {
        assertTrue(distrusts(origin = "deleted"))
        assertFalse(distrusts(origin = null))
        assertFalse(distrusts(origin = "phone"))
    }

    @Test
    fun `a check for updates leaves an open choice as it is`() = runTest {
        coEvery { api.getSavesByPlatform(1L) } returns Response.success(listOf(save("phone")))
        coEvery { gameDao.getDownloadedRommGameIds() } returns listOf(1L)
        coEvery { gameDao.getByIds(any()) } returns listOf(
            GameEntity(
                id = 1L, platformId = 1L, platformSlug = "gb", title = "Game", sortTitle = "game", localPath = "/roms/Game.gb",
                rommId = 100L, igdbId = null, source = GameSource.ROMM_SYNCED
            )
        )
        coEvery { emulatorResolver.resolveEmulatorForGame(any(), any(), any()) } returns mockk(relaxed = true)
        coEvery { saveSyncDao.getByGameEmulatorAndChannel(any(), any(), any(), any()) } returns SaveSyncEntity(
            id = 1L, gameId = 1L, rommId = 100L, emulatorId = "retroarch", channelName = "autosave", rommSaveId = 60L,
            syncStatus = SaveSyncEntity.STATUS_CONFLICT
        )

        assertEquals(emptyList<SaveSyncEntity>(), client.checkForServerUpdates(1L))

        coVerify(exactly = 0) { saveSyncDao.upsert(any()) }
    }

    @Test
    fun `a GameCube file is not cleared before a restore`() = kotlinx.coroutines.test.runTest {
        val file = java.io.File.createTempFile("card", ".gci")

        org.junit.Assert.assertTrue(client.clearSavesBeforeRestore(file.absolutePath, "ngc", null, null))

        org.junit.Assert.assertTrue(file.delete())
    }

    @Test
    fun `a card that waits for the player goes to a snapshot server no more than to another one`() = runTest {
        coEvery { gameDao.getById(1L) } returns mockk(relaxed = true)
        coEvery { snapshots.upload(any(), any(), any(), any(), any()) } returns SaveSyncResult.Success()
        coEvery { snapshots.uploadCached(any(), any(), any(), any(), any(), any(), any()) } returns SaveSyncResult.Success()
        val kept = java.io.File("/cache/card.zip")
        coEvery { savePathResolver.holdsBackSync(any(), "dolphin") } returns true

        assertEquals(SaveSyncResult.NotConfigured, client.uploadSave(1L, "dolphin", "autosave"))
        assertEquals(SaveSyncResult.NotConfigured, client.uploadCacheEntry(1L, 100L, "dolphin", "autosave", kept, null))
        coVerify(exactly = 0) { snapshots.upload(any(), any(), any(), any(), any()) }
        coVerify(exactly = 0) { snapshots.uploadCached(any(), any(), any(), any(), any(), any(), any()) }

        coEvery { savePathResolver.holdsBackSync(any(), "dolphin") } returns false
        assertTrue(client.uploadSave(1L, "dolphin", "autosave") is SaveSyncResult.Success)
        assertTrue(client.uploadCacheEntry(1L, 100L, "dolphin", "autosave", kept, null) is SaveSyncResult.Success)
    }

    @Test
    fun `the save on disk is never uploaded under a slot the game is not on`() = runTest {
        coEvery { gameDao.getById(1L) } returns mockk(relaxed = true)
        coEvery { savePathResolver.holdsBackSync(any(), any()) } returns false
        coEvery { snapshots.upload(any(), any(), any(), any(), any()) } returns null
        coEvery { uploader.uploadSave(any(), any(), any(), any(), any(), any(), any()) } returns SaveSyncResult.Success()
        coEvery { activeSaves.isInPlay(1L, "autosave", any()) } returns false

        assertEquals(SaveSyncResult.NoSaveFound, client.uploadSave(1L, "dolphin", "autosave", forceOverwrite = true))
        coVerify(exactly = 0) { snapshots.upload(any(), any(), any(), any(), any()) }
        coVerify(exactly = 0) { uploader.uploadSave(any(), any(), any(), any(), any(), any(), any()) }

        assertTrue(client.uploadSave(1L, "dolphin", "Second") is SaveSyncResult.Success)
    }
}
