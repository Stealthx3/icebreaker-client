package com.nendo.argosy.data.sync

import com.nendo.argosy.data.local.dao.GameDao
import com.nendo.argosy.data.local.dao.SaveCacheDao
import com.nendo.argosy.data.local.entity.GameEntity
import com.nendo.argosy.data.local.entity.SaveOwnershipEntity
import com.nendo.argosy.data.model.GameSource
import com.nendo.argosy.data.repository.SaveCacheManager
import com.nendo.argosy.data.repository.SaveSyncRepository
import com.nendo.argosy.data.sync.fixtures.SaveFixtures
import com.nendo.argosy.data.sync.fixtures.realFsFal
import com.nendo.argosy.data.sync.platform.GciSaveHandler
import com.nendo.argosy.data.sync.platform.PlatformSaveHandlerRegistry
import io.mockk.coEvery
import io.mockk.coVerify
import io.mockk.every
import io.mockk.mockk
import kotlinx.coroutines.test.runTest
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Test
import java.io.File
import java.time.Instant
import kotlin.io.path.createTempDirectory

class AccountSwitchCardTest {
    private val tempDir = createTempDirectory("account_switch").toFile()
    private val card = File(tempDir, "USA/Card A").apply { mkdirs() }
    private val fal = realFsFal()
    private val gameDao = mockk<GameDao>(relaxed = true)
    private val saveCacheDao = mockk<SaveCacheDao>(relaxed = true)
    private val cacheManager = mockk<SaveCacheManager>(relaxed = true)
    private val syncRepository = mockk<SaveSyncRepository>(relaxed = true)
    private val registry = mockk<PlatformSaveHandlerRegistry>(relaxed = true)
    private val ownershipDao = mockk<com.nendo.argosy.data.local.dao.SaveOwnershipDao>(relaxed = true) { 
        coEvery { get(any(), any()) } returns null
        coEvery { getLatestByPath(any()) } returns null
    }
    private val service = AccountSwitchArtifactService(
        gameDao, saveCacheDao, ownershipDao, cacheManager, syncRepository, mockk(relaxed = true), registry, fal
    )

    private fun gci(name: String, code: String, fill: Int) = SaveFixtures.gciSave(
        File(card, name), gameId = code, makerCode = "01", internalFilename = "DATA", payload = ByteArray(64) { fill.toByte() }
    )

    private val marker = File(card, ".icebreaker-placing-GZLE")

    private suspend fun switchAway(liveHash: String, knownFile: String = "a.gci"): AccountSwitchArtifactService.TeardownResult {
        val first = gci("a.gci", "GZLE", 1)
        gci("b.gci", "GZLE", 2)
        gci("other.gci", "GFZE", 3)
        val game = GameEntity(
            id = 1L, title = "Zelda", sortTitle = "zelda", platformId = 1L, platformSlug = "ngc", rommId = 1L, igdbId = null,
            localPath = "/roms/z.iso", source = GameSource.ROMM_SYNCED
        )
        coEvery { gameDao.getById(1L) } returns game
        every { cacheManager.cutOffMarkerOf(any()) } answers { marker.path.takeIf { marker.exists() } }
        coEvery { cacheManager.otherCardFile(any(), any(), any()) } returns first.path.takeIf { knownFile != "a.gci" }
        val archived = mockk<com.nendo.argosy.data.local.entity.SaveCacheEntity>(relaxed = true) { every { contentHash } returns "both" }
        every { registry.getFolderHandler(any()) } returns null
        coEvery { registry.getHandlerFor(any(), any(), any(), any()) } returns GciSaveHandler(mockk(relaxed = true), fal, SaveArchiver(mockk(relaxed = true), fal))
        coEvery { cacheManager.cacheCurrentSave(any(), any(), any(), any(), any(), any(), any(), any(), any(), any(), any(), any()) } returns
            SaveCacheManager.CacheResult.Created(0L, 7L)
        coEvery { cacheManager.verifyCachedArchive(7L) } returns true
        coEvery { saveCacheDao.getById(7L) } returns archived
        coEvery { cacheManager.calculateLocalSaveHash(first.path, 1L, "dolphin") } returns liveHash
        coEvery { syncRepository.clearSaveAtPath(any()) } answers { File(firstArg<String>()).delete() }
        return service.tearDown(
            SaveOwnershipEntity(savePath = File(card, knownFile).path, emulatorId = "dolphin", ownerUserId = 1L, contentHash = null, updatedAt = Instant.EPOCH, gameId = 1L),
            fromUserId = 1L, toUserId = 2L
        )
    }

    @After
    fun tearDown() {
        tempDir.deleteRecursively()
    }

    @Test
    fun `an account switch removes every file of the game and none of another`() = runTest {
        assertEquals(AccountSwitchArtifactService.TeardownResult.RECLAIMED, switchAway(liveHash = "both"))
        assertEquals(listOf("other.gci"), card.list()?.sorted())
    }

    @Test
    fun `an account switch keeps and removes the card's files when the known one is gone`() = runTest {
        assertEquals(AccountSwitchArtifactService.TeardownResult.RECLAIMED, switchAway(liveHash = "both", knownFile = "gone.gci"))
        coVerify { cacheManager.cacheCurrentSave(1L, "dolphin", File(card, "a.gci").path, any(), any(), any(), any(), any(), any(), any(), any(), any()) }
        assertEquals(listOf("other.gci"), card.list()?.sorted())
    }

    @Test
    fun `an account switch removes nothing when the card is not what was kept`() = runTest {
        assertEquals(AccountSwitchArtifactService.TeardownResult.ABORTED, switchAway(liveHash = "changed"))
        assertEquals(listOf("a.gci", "b.gci", "other.gci"), card.list()?.sorted())
    }

    @Test
    fun `an account switch keeps a card whose placing was cut off as a backup only and removes the marker with it`() = runTest {
        marker.writeText("")
        coEvery { cacheManager.cacheAsRollback(any(), any(), any()) } returns SaveCacheManager.CacheResult.Created(0L, 7L)

        assertEquals(AccountSwitchArtifactService.TeardownResult.RECLAIMED, switchAway(liveHash = "both"))

        coVerify(exactly = 1) { cacheManager.cacheAsRollback(1L, "dolphin", File(card, "a.gci").path) }
        coVerify(exactly = 0) { cacheManager.cacheCurrentSave(any(), any(), any(), any(), any(), any(), any(), any(), any(), any(), any(), any()) }
        assertEquals(listOf("other.gci"), card.list()?.sorted())
    }

    @Test
    fun `the marker stays when an account switch leaves the card's files in place`() = runTest {
        marker.writeText("")
        coEvery { cacheManager.cacheAsRollback(any(), any(), any()) } returns SaveCacheManager.CacheResult.Created(0L, 7L)

        assertEquals(AccountSwitchArtifactService.TeardownResult.ABORTED, switchAway(liveHash = "changed"))

        assertEquals(true, marker.exists())
    }

    @Test
    fun `after a removal that did not happen the other account's cached save is not written over the card`() = runTest {
        assertEquals(AccountSwitchArtifactService.TeardownResult.ABORTED, switchAway(liveHash = "changed"))
        val held = SaveOwnershipEntity(
            savePath = File(card, "b.gci").path, emulatorId = "dolphin", ownerUserId = 1L, contentHash = null, updatedAt = Instant.EPOCH, gameId = 1L
        )
        coEvery { ownershipDao.getByGame(1L) } returns listOf(held)
        coEvery { saveCacheDao.getPlaceableForOwner(1L, 2L) } returns mockk(relaxed = true)
        coEvery { cacheManager.restoreSave(any(), any(), any()) } returns true
        val fromCache = AccountSwitchArtifact(1L, "dolphin", null, ownershipId = null, savePath = File(card, "a.gci").path)

        assertEquals(AccountSwitchArtifactService.PlacementResult.FAILED, service.place(fromCache, toUserId = 2L))
        coVerify(exactly = 0) { cacheManager.restoreSave(any(), any(), any()) }

        coEvery { ownershipDao.getByGame(1L) } returns emptyList()
        assertEquals(AccountSwitchArtifactService.PlacementResult.PLACED, service.place(fromCache, toUserId = 2L))
    }
}
