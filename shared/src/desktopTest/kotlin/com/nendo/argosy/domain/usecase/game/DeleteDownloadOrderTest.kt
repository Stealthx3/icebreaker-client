package com.nendo.argosy.domain.usecase.game

import androidx.room.useWriterConnection
import com.nendo.argosy.data.emulator.SessionHold
import com.nendo.argosy.data.local.entity.GameEntity
import com.nendo.argosy.data.local.entity.SaveCacheEntity
import com.nendo.argosy.data.model.FileOrigin
import com.nendo.argosy.data.preferences.SyncPreferences
import com.nendo.argosy.data.preferences.SyncPreferencesRepository
import com.nendo.argosy.data.remote.romm.ConnectionState
import com.nendo.argosy.data.remote.romm.RomMRepository
import com.nendo.argosy.data.repository.SaveCacheManager
import com.nendo.argosy.data.repository.SaveLossReader
import com.nendo.argosy.data.repository.SaveSyncOrchestrator
import com.nendo.argosy.data.repository.SaveSyncResult
import com.nendo.argosy.data.repository.SavesAtStake
import com.nendo.argosy.data.repository.UncopiedSave
import com.nendo.argosy.data.sync.Assembly
import com.nendo.argosy.data.sync.SlotBench
import com.nendo.argosy.data.sync.SlotBench.Companion.EMULATOR
import com.nendo.argosy.data.sync.SlotBench.Companion.GAME
import com.nendo.argosy.data.sync.SlotServer
import com.nendo.argosy.data.sync.SyncCoordinator
import io.mockk.coEvery
import io.mockk.coVerify
import io.mockk.every
import io.mockk.mockk
import java.io.File
import kotlin.test.AfterTest
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertTrue
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.runBlocking

class DeleteDownloadOrderTest {
    private val bench = SlotBench()
    private val server = SlotServer(bench)
    private val deletion = DeletionApp(bench, server)
    private val uploads = mutableListOf<SlotBench.Sent>()

    @BeforeTest
    fun setUp(): Unit = runBlocking {
        bench.open()
        bench.play("default 1")
        bench.newSlot("Second")
        repeat(3) { bench.play("second ${it + 1}") }
        coEvery { server.client.checkSavesForGame(any(), any()) } answers { server.answer().body().orEmpty() }
        coEvery { server.client.resolveEmulatorForGame(any()) } returns EMULATOR
        coEvery { server.client.downloadSave(any(), any(), any(), any(), any(), any(), any()) } coAnswers {
            bench.disk.writeText(OLDER_ON_ROMM)
            deletion.parts().build<SaveCacheManager>().cacheCurrentSave(
                gameId = GAME, emulatorId = EMULATOR, savePath = bench.disk.path, channelName = thirdArg()
            )
            SaveSyncResult.Success()
        }
        coEvery { bench.saves.checkForConflict(any(), any(), any()) } returns null
        coEvery { bench.saves.uploadCacheEntry(any(), any(), any(), any(), any(), any(), any(), any(), any(), any()) } coAnswers {
            uploads += SlotBench.Sent(arg(3), arg<File>(4).readText())
            SaveSyncResult.Success(rommSaveId = 500L + uploads.size)
        }
    }

    @AfterTest
    fun tearDown() = bench.close()

    private suspend fun runQueue() {
        val app = Assembly(
            mockk<RomMRepository>(relaxed = true) { every { connectionState } returns MutableStateFlow(ConnectionState.Connected("5.5.2")) },
            mockk<SyncPreferencesRepository>(relaxed = true) {
                every { preferences } returns MutableStateFlow(SyncPreferences(saveSyncEnabled = true))
                coEvery { getRommUserId() } returns null
            }
        )
        deletion.parts().copyTo(app)
        app.build<SyncCoordinator>().processQueue()
    }

    private suspend fun exec(sql: String) = bench.db.useWriterConnection { it.usePrepared(sql) { statement -> statement.step() } }

    @Test
    fun `a save waiting to be sent still waits after Delete Download`() = runBlocking {
        val unsent = deletion.playedOffline("Second", pinned = true)

        deletion.delete()

        assertTrue(deletion.isWaiting(unsent))
        assertEquals(0, deletion.queued())
    }

    @Test
    fun `a waiting upload without a version of its own marks the newest of its slot`() = runBlocking {
        val unsent = deletion.playedOffline("Second", pinned = false)

        deletion.delete()

        assertTrue(deletion.isWaiting(unsent))
    }

    @Test
    fun `a save RomM already has is not sent again`() = runBlocking {
        val sent = deletion.playedOffline("Second", pinned = true).copy(rommSaveId = 104)
        bench.db.saveCacheDao().update(sent)

        deletion.delete()

        assertFalse(deletion.isWaiting(sent))
    }

    @Test
    fun `stopped as the game is taken off the library, the unsent save already waits`() = runBlocking {
        val unsent = deletion.playedOffline("Second", pinned = true)
        deletion.pathCleared = { throw CancellationException("the app was closed") }

        assertFailsWith<CancellationException> { deletion.delete() }

        assertTrue(deletion.isWaiting(unsent))
        assertEquals(0, deletion.queued())
    }

    @Test
    fun `a save is either in the queue or marked, never both`() = runBlocking {
        val unsent = deletion.playedOffline("Second", pinned = true)
        exec("CREATE TRIGGER stuck BEFORE DELETE ON pending_sync_queue BEGIN SELECT RAISE(ABORT, 'disk full'); END")

        assertFailsWith<Exception> { deletion.delete() }

        assertFalse(deletion.isWaiting(unsent))
        assertEquals(1, deletion.queued())
        assertTrue(deletion.rom().exists())
    }

    @Test
    fun `the queue marks the save of a game that is not downloaded any more`() = runBlocking {
        val unsent = deletion.playedOffline("Second", pinned = true)
        bench.db.gameDao().clearLocalPath(GAME)

        runQueue()

        assertTrue(deletion.isWaiting(unsent))
        assertEquals(emptyList(), uploads)
    }

    @Test
    fun `the game's files are gone before RomM is asked`() = runBlocking {
        val rom = deletion.rom()
        val list = server.answer
        val present = mutableListOf<Boolean>()
        server.answer = {
            present += rom.exists()
            list()
        }

        deletion.delete()

        assertEquals(listOf(false), present)
    }

    @Test
    fun `stopped between the files and RomM's answer, every version stays and the unsent one waits`() = runBlocking {
        val unsent = deletion.playedOffline("Second", pinned = true)
        val before = bench.versions()
        val rom = deletion.rom()
        server.answer = { throw CancellationException("the app was closed") }

        assertFailsWith<CancellationException> { deletion.delete() }

        assertFalse(rom.exists())
        assertEquals(before, bench.versions())
        assertTrue(deletion.isWaiting(unsent))
        assertEquals("Second", bench.slots.getActiveChannel(GAME))
    }

    @Test
    fun `every version stays when the game was downloaded again before RomM answered`() = runBlocking {
        val before = bench.versions()
        val rom = deletion.rom()
        val list = server.answer
        server.answer = {
            runBlocking { deletion.downloadAgain(rom) }
            list()
        }

        deletion.delete()

        assertEquals(before, bench.versions())
        assertTrue(rom.exists())
    }

    @Test
    fun `nothing is deleted while the game runs or its save is not filed`() = runBlocking {
        val before = bench.versions()
        for (hold in SessionHold.entries) {
            deletion.hold = hold
            deletion.delete()
            assertTrue(deletion.rom().exists())
            assertEquals(before, bench.versions())
        }
    }

    private suspend fun saveBesideTheRom(content: String): File {
        val folder = bench.disk.parentFile
        deletion.platformFolder = folder.parentFile
        deletion.rom().delete()
        val rom = File(folder, "Harbor.sfc")
        deletion.downloadAgain(rom)
        bench.disk.writeText(content)
        return rom
    }

    @Test
    fun `a save beside the ROM that no version holds is kept before the folder goes`() = runBlocking {
        val rom = saveBesideTheRom("played elsewhere")

        deletion.delete()

        assertFalse(rom.exists())
        assertFalse(bench.disk.exists())
        assertTrue("played elsewhere" in bench.versions().values.flatten())
        assertEquals("second 3", active()?.let { bench.contentOf(it) })
    }

    @Test
    fun `nothing is deleted when the save beside the ROM cannot be kept`() = runBlocking {
        val rom = saveBesideTheRom("played elsewhere")
        bench.disk.setReadable(false)

        deletion.delete()

        assertTrue(rom.exists())
        assertTrue(bench.disk.exists())
    }

    private suspend fun gameIsItsFolder(content: String): File {
        val folder = bench.disk.parentFile
        deletion.platformFolder = folder.parentFile
        bench.db.gameDao().update(checkNotNull(bench.db.gameDao().getById(GAME)).copy(localPath = folder.path, fileOrigin = FileOrigin.ROMM_DOWNLOAD))
        bench.disk.writeText(content)
        return folder
    }

    @Test
    fun `Remove Local Files keeps a save inside the game's folder as a version`() = runBlocking {
        val folder = gameIsItsFolder("played elsewhere")

        assertEquals(RemovedFiles(1, emptyList()), deletion.removeFilesOfPlatform())

        assertFalse(folder.exists())
        assertTrue("played elsewhere" in bench.versions().values.flatten())
    }

    @Test
    fun `Remove Local Files leaves and names a game whose save cannot be kept`() = runBlocking {
        val folder = gameIsItsFolder("played elsewhere")
        bench.disk.setReadable(false)
        val title = checkNotNull(bench.db.gameDao().getById(GAME)).title

        assertEquals(RemovedFiles(0, listOf("$title (Harbor.srm)")), deletion.removeFilesOfPlatform())

        assertTrue(folder.exists())
        assertTrue(bench.disk.exists())
    }

    @Test
    fun `Remove Local Files leaves and names a game that runs or whose save is not filed`() = runBlocking {
        val title = checkNotNull(bench.db.gameDao().getById(GAME)).title
        for (hold in SessionHold.entries) {
            deletion.hold = hold
            assertEquals(RemovedFiles(0, listOf(title)), deletion.removeFilesOfPlatform())
            assertTrue(deletion.rom().exists())
        }
    }

    @Test
    fun `Remove Local Files marks a waiting save and leaves every version`() = runBlocking {
        val unsent = deletion.playedOffline("Second", pinned = false)
        val before = bench.versions()

        deletion.removeFilesOfPlatform()

        assertTrue(deletion.isWaiting(unsent))
        assertEquals(0, deletion.queued())
        assertEquals(before, bench.versions())
    }

    @Test
    fun `a reset that deletes the games counts a save inside a game's folder`() = runBlocking {
        gameIsItsFolder("played elsewhere")
        val reader = deletion.parts().build<SaveLossReader>()
        val withoutFiles = reader.read(SavesAtStake.All).count

        assertEquals(withoutFiles + 1, reader.read(SavesAtStake.AllWithGameFiles).count)
        assertEquals(withoutFiles + 1, reader.read(SavesAtStake.AllWithGameFiles).count)
    }

    @Test
    fun `a reset names a save inside a game's folder that cannot be copied`() = runBlocking {
        gameIsItsFolder("played elsewhere")
        bench.disk.setReadable(false)
        val title = checkNotNull(bench.db.gameDao().getById(GAME)).title
        val reader = deletion.parts().build<SaveLossReader>()
        val withoutFiles = reader.read(SavesAtStake.All)

        val loss = reader.read(SavesAtStake.AllWithGameFiles)

        assertEquals(mapOf(GAME to UncopiedSave(title, listOf("Harbor.srm"))), loss.uncopied)
        assertEquals(withoutFiles.count + 1, loss.count)
        assertTrue(title in loss.gameTitles)
        assertTrue(loss.isMoreThan(withoutFiles))
        assertFalse(loss.isMoreThan(loss))
    }

    private suspend fun secondGame(): GameEntity {
        val games = bench.db.gameDao()
        val rom = File(bench.disk.parentFile, "Lantern.sfc").apply { writeText("game") }
        val game = checkNotNull(games.getById(GAME)).copy(id = 77, rommId = 177, title = "Lantern", sortTitle = "lantern", localPath = rom.path)
        games.insert(game)
        return game
    }

    @Test
    fun `one game that cannot be removed does not stop the others`() = runBlocking {
        val other = secondGame()
        val title = checkNotNull(bench.db.gameDao().getById(GAME)).title
        deletion.beforeRemoval = { if (it.id == GAME) throw java.io.IOException("read-only") }

        assertEquals(RemovedFiles(1, listOf(title)), deletion.removeFilesOfPlatform())

        assertTrue(deletion.rom().exists())
        assertFalse(File(checkNotNull(other.localPath)).exists())
    }

    @Test
    fun `stopped in the middle of a platform, every game is either removed or untouched`() = runBlocking {
        val unsent = deletion.playedOffline("Second", pinned = true)
        val before = bench.versions()
        val other = secondGame()
        var seen = 0
        deletion.beforeRemoval = { if (++seen == 2) throw CancellationException("the app was closed") }

        assertFailsWith<CancellationException> { deletion.removeFilesOfPlatform() }

        val games = bench.db.gameDao()
        val left = listOf(GAME, other.id).mapNotNull { games.getById(it)?.localPath }
        assertEquals(1, left.size)
        assertTrue(left.all { File(it).exists() })
        assertEquals(before, bench.versions())
        assertTrue(deletion.isWaiting(unsent) || deletion.queued() == 1)
    }

    private suspend fun active(): SaveCacheEntity? = bench.slots.getActiveRow(GAME)

    private suspend fun offlineThenDeletedThenDownloaded(): SaveCacheEntity {
        val unsent = deletion.playedOffline("Second", pinned = true)
        val rom = deletion.rom()
        deletion.delete()
        bench.disk.delete()
        deletion.downloadAgain(rom)
        deletion.parts().build<SaveSyncOrchestrator>().syncSavesForNewDownload(GAME, 100, EMULATOR)
        return unsent
    }

    @Test
    fun `a new download puts the unsent save back and places none of RomM's over it`() = runBlocking {
        val unsent = offlineThenDeletedThenDownloaded()

        coVerify(exactly = 0) { server.client.downloadSave(any(), any(), any(), any(), any(), any(), any()) }
        assertTrue(deletion.isWaiting(unsent))
        assertEquals(unsent.id, active()?.id)
        assertEquals("second 3", bench.disk.readText())
    }

    @Test
    fun `after an offline session, Delete Download and a new download the save is sent once, to its slot`() = runBlocking {
        offlineThenDeletedThenDownloaded()

        runQueue()
        runQueue()

        assertEquals(listOf(SlotBench.Sent("Second", "second 3")), uploads)
    }

    @Test
    fun `a new download still places RomM's save when nothing waits`() = runBlocking {
        val rom = deletion.rom()
        deletion.delete()
        bench.disk.delete()
        deletion.downloadAgain(rom)

        deletion.parts().build<SaveSyncOrchestrator>().syncSavesForNewDownload(GAME, 100, EMULATOR)

        coVerify(exactly = 1) { server.client.downloadSave(GAME, EMULATOR, "Second", any(), any(), any(), any()) }
    }

    private companion object {
        const val OLDER_ON_ROMM = "second 2"
    }
}
