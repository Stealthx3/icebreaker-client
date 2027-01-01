package com.nendo.argosy.domain.usecase.game

import com.nendo.argosy.data.local.entity.PendingSyncQueueEntity
import com.nendo.argosy.data.local.entity.SaveCacheEntity
import com.nendo.argosy.data.local.entity.SyncPriority
import com.nendo.argosy.data.local.entity.SyncType
import com.nendo.argosy.data.repository.ActiveSaveDiskJudge
import com.nendo.argosy.data.repository.GameRepository
import com.nendo.argosy.data.repository.SaveCacheManager
import com.nendo.argosy.data.repository.SaveCacheRepository
import com.nendo.argosy.data.repository.SaveSyncApiClient
import com.nendo.argosy.data.repository.SaveSyncOrchestrator
import com.nendo.argosy.data.repository.ServerInventoryReader
import com.nendo.argosy.data.sync.Assembly
import com.nendo.argosy.data.sync.SaveClaim
import com.nendo.argosy.data.sync.SaveFilePayload
import com.nendo.argosy.data.sync.SaveLookup
import com.nendo.argosy.data.sync.SaveOwnershipTracker
import com.nendo.argosy.data.sync.SavePathResolver
import com.nendo.argosy.data.sync.SlotBench
import com.nendo.argosy.data.sync.SlotBench.Companion.EMULATOR
import com.nendo.argosy.data.sync.SlotBench.Companion.GAME
import com.nendo.argosy.data.sync.SlotServer
import com.nendo.argosy.data.sync.SyncPayloadCodec
import com.nendo.argosy.data.sync.snapshot.SnapshotSyncRouter
import com.squareup.moshi.Moshi
import io.mockk.coEvery
import io.mockk.mockk
import java.io.File
import kotlin.test.AfterTest
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue
import kotlinx.coroutines.runBlocking

/**
 * The slot in play was made on another computer: this one knows it from its versions alone.
 */
class SlotAfterDeletionTest {
    private val bench = SlotBench()
    private val server = SlotServer(bench)
    private val codec = SyncPayloadCodec(Moshi.Builder().build())
    private val versions get() = bench.db.saveCacheDao()

    @BeforeTest
    fun setUp() = runBlocking {
        bench.open()
        bench.play("default 1")
        bench.newSlot("Second")
        repeat(3) { bench.play("second ${it + 1}") }
        bench.db.saveChannelDao().delete(GAME, "Second", null)
    }

    @AfterTest
    fun tearDown() = bench.close()

    private fun app(): Assembly = Assembly(
        server.client, bench.db, bench.db.stateCacheDao(), codec,
        mockk<GameRepository>(relaxed = true) { coEvery { getDownloadDirForPlatformId(any()) } returns File("/nowhere") },
        mockk<SaveOwnershipTracker>(relaxed = true) { coEvery { claim(any(), any()) } returns SaveClaim.Mine },
        mockk<SavePathResolver>(relaxed = true) {
            coEvery { discoverSavePathChecked(any(), any(), any(), any(), any(), any(), any(), any()) } answers {
                if (bench.disk.exists()) SaveLookup.Found(bench.disk.path) else SaveLookup.Absent
            }
        }
    ).also {
        bench.parts.copyTo(it)
        it.build<ServerInventoryReader>()
        it.build<ActiveSaveDiskJudge>()
    }

    private suspend fun launch() {
        val app = app()
        val slot = app.build<SnapshotSyncRouter>().launchChannel(GAME, null)
        app.build<SaveSyncOrchestrator>().checkDiskAgainstActive(GAME, EMULATOR, slot, secureSaves = true, ownerUserId = null)
    }

    private suspend fun defaultSlot() = bench.versions()[SaveSyncApiClient.AUTOSAVE_SLOT_NAME].orEmpty() + bench.versions()["no slot"].orEmpty()

    @Test
    fun `after a reset of the save cache the save on disk still belongs to its slot`() = runBlocking {
        app().build<SaveCacheRepository>().resetSaveCache()

        launch()

        assertEquals("Second", bench.slots.getActiveChannel(GAME))
        assertEquals(emptyList(), defaultSlot())
    }

    @Test
    fun `after Delete Download and a new download the save on disk still belongs to its slot`() = runBlocking {
        val path = bench.db.gameDao().getById(GAME)?.localPath
        app().build<DeleteGameUseCase>()(GAME)
        bench.db.gameDao().update(checkNotNull(bench.db.gameDao().getById(GAME)).copy(localPath = path))

        launch()

        assertEquals("Second", bench.slots.getActiveChannel(GAME))
        assertEquals(emptyList(), defaultSlot())
    }

    @Test
    fun `deleting the version in play by hand leaves the game on its slot`() = runBlocking {
        app().build<SaveCacheManager>().deleteSave(checkNotNull(bench.slots.getActiveRow(GAME)).id)

        launch()

        assertEquals("Second", bench.slots.getActiveChannel(GAME))
        assertEquals(listOf("default 1"), defaultSlot())
    }

    private suspend fun playedOffline(channel: String?, pinned: Boolean): SaveCacheEntity {
        val unsent = checkNotNull(bench.slots.getActiveRow(GAME)).copy(rommSaveId = null)
        versions.update(unsent)
        bench.db.pendingSyncQueueDao().insert(
            PendingSyncQueueEntity(
                gameId = GAME, rommId = 100, syncType = SyncType.SAVE_FILE, priority = SyncPriority.SAVE_FILE,
                payloadJson = codec.encode(SaveFilePayload(emulatorId = EMULATOR, channelName = channel)),
                cacheId = unsent.id.takeIf { pinned }
            )
        )
        return unsent
    }

    private suspend fun isWaiting(version: SaveCacheEntity) = checkNotNull(versions.getById(version.id)).needsRemoteSync

    @Test
    fun `a save waiting to be sent still waits after Delete Download`() = runBlocking {
        val unsent = playedOffline("Second", pinned = true)

        app().build<DeleteGameUseCase>()(GAME)

        assertTrue(isWaiting(unsent))
        assertEquals(1, versions.getNeedingRemoteSync().size)
    }

    @Test
    fun `a waiting upload without a version of its own marks the newest of its slot`() = runBlocking {
        val unsent = playedOffline("Second", pinned = false)

        app().build<DeleteGameUseCase>()(GAME)

        assertTrue(isWaiting(unsent))
    }

    @Test
    fun `a save RomM already has is not sent again`() = runBlocking {
        val sent = playedOffline("Second", pinned = true).copy(rommSaveId = 104)
        versions.update(sent)

        app().build<DeleteGameUseCase>()(GAME)

        assertFalse(isWaiting(sent))
    }
}
