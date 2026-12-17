package com.nendo.argosy.data.sync

import com.nendo.argosy.data.local.dao.SaveCacheDao
import com.nendo.argosy.data.local.dao.SaveSyncDao
import com.nendo.argosy.data.local.entity.GameEntity
import com.nendo.argosy.data.local.entity.SaveCacheEntity
import com.nendo.argosy.data.model.GameSource
import com.nendo.argosy.data.repository.ActiveSaveRepository
import com.nendo.argosy.data.repository.SaveCacheManager
import com.nendo.argosy.data.repository.SaveSyncRepository
import com.nendo.argosy.data.repository.SaveSyncResult
import com.nendo.argosy.data.storage.FileAccessLayer
import io.mockk.coEvery
import io.mockk.coVerify
import io.mockk.coVerifyOrder
import io.mockk.every
import io.mockk.mockk
import java.io.File
import java.time.Instant
import kotlinx.coroutines.test.runTest
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class MisplacedSaveGuardTest {
    @get:Rule
    val folder = TemporaryFolder()

    private val saveSyncDao: SaveSyncDao = mockk(relaxed = true)
    private val saveCacheDao: SaveCacheDao = mockk(relaxed = true)
    private val gameDao: com.nendo.argosy.data.local.dao.GameDao = mockk(relaxed = true)
    private val activeSaves: ActiveSaveRepository = mockk(relaxed = true)
    private val fal: FileAccessLayer = mockk(relaxed = true)
    private val cache: SaveCacheManager = mockk(relaxed = true)
    private val sync: SaveSyncRepository = mockk(relaxed = true)
    private val guard = MisplacedSaveGuard(saveSyncDao, saveCacheDao, gameDao, activeSaves, fal, { cache }, { sync })

    private val start = Instant.now().minusSeconds(60)
    private val game = GameEntity(
        id = 7L, platformId = 1L, title = "Test", sortTitle = "test", localPath = "/roms/x.gb", rommId = 100L,
        igdbId = null, source = GameSource.ROMM_SYNCED, platformSlug = "gb"
    )
    private val active = SaveCacheEntity(
        id = 40L, gameId = 7L, emulatorId = "retroarch", cachedAt = Instant.EPOCH, saveSize = 4L,
        cachePath = "x.srm", contentHash = "good", rommSaveId = 60L
    )

    @Before
    fun setUp() {
        every { fal.exists(any()) } answers { File(firstArg<String>()).exists() }
        every { fal.lastModified(any()) } answers { File(firstArg<String>()).lastModified() }
        coEvery { cache.calculateLocalSaveHash(any(), any(), any()) } answers { File(firstArg<String>()).readText() }
        coEvery { activeSaves.getActiveRow(7L) } returns active
        coEvery { gameDao.getById(7L) } returns game
        coEvery { saveSyncDao.getByGameEmulatorAndChannel(any(), any(), any(), any()) } returns null
    }

    @After
    fun tearDown() = PlacedSaves.forget(7L)

    private fun save(path: String, content: String): String =
        File(folder.root, path).apply { parentFile!!.mkdirs(); writeText(content) }.path

    private suspend fun find(path: String) = guard.find(game, "retroarch", "autosave", path, start)

    @Test
    fun `a save written to another folder while the placed one sits untouched is caught`() = runTest {
        PlacedSaves.note(7L, save("saves/x.srm", "good"))
        val written = save("saves/Gambatte/x.srm", "blank")

        assertEquals(written, find(written)?.writtenPath)
    }

    @Test
    fun `the real save is found beside a placed one that sync still looks at`() = runTest {
        val placed = save("saves/gambatte/x.srm", "good").also { PlacedSaves.note(7L, it) }
        val written = save("saves/Gambatte/x.srm", "blank")

        assertEquals(written, find(placed)?.writtenPath)
    }

    @Test
    fun `a save from before the session is not taken for the game's`() = runTest {
        val placed = save("saves/gambatte/x.srm", "good").also { PlacedSaves.note(7L, it) }
        File(save("saves/Gambatte/x.srm", "old")).setLastModified(start.minusSeconds(3600).toEpochMilli())

        assertNull(find(placed))
    }

    @Test
    fun `ordinary sessions pass`() = runTest {
        val placed = save("saves/Gambatte/x.srm", "played on").also { PlacedSaves.note(7L, it) }
        assertNull(find(placed))

        save("saves/Gambatte/x.srm", "good")
        assertNull(find(placed))

        coEvery { activeSaves.getActiveRow(7L) } returns active.copy(rommSaveId = null)
        assertNull(find(save("saves/Other/x.srm", "blank")))
    }

    @Test
    fun `settling keeps both saves, locks the earlier one and writes to neither`() = runTest {
        coEvery { cache.cacheAsRollback(7L, "retroarch", "/w/x.srm") } returns SaveCacheManager.CacheResult.Created(1L, 41L)
        coEvery { cache.contentHashOf(41L) } returns "blank"

        val conflict = guard.settle(game, "retroarch", "autosave", MisplacedSaveGuard.Misplaced(active, "/w/x.srm"))!!

        assertTrue(conflict.isMisplaced)
        assertEquals(60L, conflict.serverSaveId)
        assertEquals("blank", conflict.localContentHash)
        coVerify { saveCacheDao.setLocked(40L, true) }
        coVerify(exactly = 0) { cache.restoreSave(any(), any(), any()) }
        coVerify(exactly = 0) { sync.uploadSave(any(), any(), any(), any(), any(), any(), any()) }
    }

    @Test
    fun `choosing the new save uploads it and makes it active`() = runTest {
        val conflict = SaveSyncResult.Conflict(
            gameId = 7L, localTimestamp = start, serverTimestamp = start, serverSaveId = 60L,
            localContentHash = "blank", isMisplaced = true
        ).toPendingConflict("autosave", "autosave", "retroarch", start, 3L)
        assertEquals(MisplacedSaveGuard.REASON, conflict.reason)
        coEvery { saveSyncDao.getByGameEmulatorAndChannel(any(), any(), any(), any()) } returns mockk {
            every { localSavePath } returns "/w/x.srm"
        }
        coEvery { sync.uploadSave(7L, "retroarch", "autosave", true, any(), any(), "/w/x.srm") } returns SaveSyncResult.Success(rommSaveId = 61L)
        coEvery {
            cache.cacheCurrentSave(any(), any(), any(), any(), any(), any(), any(), any(), any(), any(), any(), any(), any())
        } returns SaveCacheManager.CacheResult.Created(1L, 42L)

        guard.continueFromWritten(conflict, "retroarch")

        coVerifyOrder {
            sync.uploadSave(7L, "retroarch", "autosave", true, any(), any(), "/w/x.srm")
            activeSaves.activateCache(7L, 42L)
            sync.alignCoreFolder(game, "retroarch", "/w/x.srm")
        }
    }

    @Test
    fun `choosing the server's save writes it where the game keeps its save`() = runTest {
        val conflict = SaveSyncResult.Conflict(
            gameId = 7L, localTimestamp = start, serverTimestamp = start, serverSaveId = 60L, isMisplaced = true
        ).toPendingConflict("autosave", "autosave", "retroarch", start, 3L)
        coEvery { saveSyncDao.getByGameEmulatorAndChannel(any(), any(), any(), any()) } returns mockk {
            every { localSavePath } returns "/w/x.srm"
        }
        coEvery { sync.downloadSave(any(), any(), any(), any(), any(), any(), any()) } returns SaveSyncResult.Success()

        guard.replaceWritten(conflict, "retroarch")

        coVerify(exactly = 1) { sync.downloadSave(7L, "retroarch", "autosave", any(), 60L, any(), "/w/x.srm") }
        coVerify(exactly = 1) { sync.alignCoreFolder(game, "retroarch", "/w/x.srm") }
    }
}
