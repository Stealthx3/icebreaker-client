package com.nendo.argosy.domain.usecase.game

import com.nendo.argosy.data.repository.SaveCacheManager
import com.nendo.argosy.data.repository.SaveCacheRepository
import com.nendo.argosy.data.repository.SaveSyncApiClient
import com.nendo.argosy.data.repository.SaveSyncOrchestrator
import com.nendo.argosy.data.sync.SlotBench
import com.nendo.argosy.data.sync.SlotBench.Companion.EMULATOR
import com.nendo.argosy.data.sync.SlotBench.Companion.GAME
import com.nendo.argosy.data.sync.SlotServer
import com.nendo.argosy.data.sync.snapshot.SnapshotSyncRouter
import kotlin.test.AfterTest
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlinx.coroutines.runBlocking

/**
 * The slot in play was made on another computer: this one knows it from its versions alone.
 */
class SlotAfterDeletionTest {
    private val bench = SlotBench()
    private val server = SlotServer(bench)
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

    private val deletion = DeletionApp(bench, server)

    private fun app() = deletion.parts()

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
        val rom = deletion.rom()
        deletion.delete()
        deletion.downloadAgain(rom)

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

    @Test
    fun `a default version in play that is dropped leaves no older slot in play`() = runBlocking {
        bench.db.saveChannelDao().registerAndActivate(GAME, "Second", null)
        val default = versions.getByGame(GAME).first { it.channelName == SaveSyncApiClient.AUTOSAVE_SLOT_NAME }
        bench.slots.activateCache(GAME, default.id)

        app().build<SaveCacheManager>().deleteSave(default.id)

        assertEquals(null, bench.slots.getActiveChannel(GAME))
    }

    @Test
    fun `a new game stays on a slot known only from its versions`() = runBlocking {
        bench.slots.startFresh(GAME)

        assertEquals(null, bench.slots.getActiveRow(GAME))
        assertEquals("Second", bench.slots.getActiveChannel(GAME))
    }

    @Test
    fun `a new game on the default slot does not move to a slot used before`() = runBlocking {
        bench.db.saveChannelDao().registerAndActivate(GAME, "Second", null)
        bench.slots.activateCache(GAME, versions.getByGame(GAME).first { it.channelName == SaveSyncApiClient.AUTOSAVE_SLOT_NAME }.id)

        bench.slots.startFresh(GAME)

        assertEquals(null, bench.slots.getActiveChannel(GAME))
    }
}
