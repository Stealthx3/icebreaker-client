package com.nendo.argosy.domain.usecase.game

import com.nendo.argosy.data.local.entity.PlatformEntity
import com.nendo.argosy.data.model.FileOrigin
import com.nendo.argosy.data.repository.EmulatorSaveConfigRepository
import com.nendo.argosy.data.repository.SaveLossReader
import com.nendo.argosy.data.repository.SavesAtStake
import com.nendo.argosy.data.sync.Assembly
import com.nendo.argosy.data.sync.SaveLookup
import com.nendo.argosy.data.sync.SavePathResolver
import com.nendo.argosy.data.sync.SlotBench
import com.nendo.argosy.data.sync.SlotBench.Companion.GAME
import com.nendo.argosy.data.sync.SlotServer
import com.nendo.argosy.data.sync.platform.SwitchSaveHandler
import io.mockk.coEvery
import io.mockk.every
import io.mockk.mockk
import java.io.File
import java.time.Instant
import kotlin.test.AfterTest
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue
import kotlinx.coroutines.runBlocking

/**
 * A DS game in a folder of its own, played in an emulator that saves beside the ROM, with the
 * app's own search for saves.
 */
class StraySaveTest {
    private val bench = SlotBench()
    private val server = SlotServer(bench)
    private val deletion = DeletionApp(bench, server)
    private lateinit var folder: File
    private lateinit var rom: File
    private lateinit var save: File
    private var emulator: String? = "melonds"

    @BeforeTest
    fun setUp(): Unit = runBlocking {
        bench.open()
        bench.play("kept before")
        folder = File(bench.disk.parentFile, "Lantern").apply { mkdirs() }
        rom = File(folder, "Lantern.nds").apply { writeText("game") }
        save = File(folder, "Lantern.sav")
        deletion.platformFolder = bench.disk.parentFile
        bench.db.platformDao().insert(
            PlatformEntity(id = 2, slug = "nds", name = "DS", shortName = "DS", romExtensions = "nds", lastScanned = Instant.EPOCH, gameCount = 1)
        )
        store(rom)
        coEvery { server.client.resolveEmulatorForGame(any()) } answers { emulator }
        coEvery { server.client.resolveCoreForGame(any(), any()) } returns null
        coEvery { bench.emulators.getEmulatorPackageForGame(any(), any(), any()) } returns null
        deletion.savePaths = realLookup()
    }

    @AfterTest
    fun tearDown() = bench.close()

    private fun realLookup(): SavePathResolver {
        val app = Assembly(
            bench.db.emulatorSaveConfigDao(), bench.db.emulatorConfigDao(),
            mockk<SwitchSaveHandler>(relaxed = true) { every { isValidTitleId(any()) } returns false }
        )
        bench.parts.copyTo(app)
        app.build<EmulatorSaveConfigRepository>()
        return app.build()
    }

    private suspend fun store(path: File) {
        val games = bench.db.gameDao()
        games.update(
            checkNotNull(games.getById(GAME)).copy(
                title = "Lantern", platformId = 2, platformSlug = "nds", localPath = path.path, fileOrigin = FileOrigin.ROMM_DOWNLOAD
            )
        )
    }

    private suspend fun lookup() = checkNotNull(deletion.savePaths).discoverSavePathChecked("melonds", "Lantern", "nds", rom.path, gameId = GAME)

    @Test
    fun `the search does not find a save melonDS leaves beside the ROM`() = runBlocking {
        save.writeText("played in melonDS")

        assertEquals(SaveLookup.Absent, lookup())
    }

    @Test
    fun `Delete Download deletes nothing while the folder holds a save without a copy`() = runBlocking {
        save.writeText("played in melonDS")

        deletion.delete()

        assertEquals("played in melonDS", save.readText())
        assertTrue(rom.exists())
    }

    @Test
    fun `it does so without a known emulator and for a save in a subfolder`() = runBlocking {
        emulator = null
        val deeper = File(folder, "battery/Lantern.DSV").apply { parentFile.mkdirs() }
        deeper.writeText("played elsewhere")

        deletion.delete()

        assertEquals("played elsewhere", deeper.readText())
        assertTrue(rom.exists())
    }

    @Test
    fun `a save that cannot be read stays`() = runBlocking {
        save.writeText("played in melonDS")
        save.setReadable(false)

        deletion.delete()

        assertTrue(save.exists())
        assertTrue(rom.exists())
    }

    @Test
    fun `the download goes once the save was moved away`() = runBlocking {
        save.writeText("played in melonDS")
        deletion.delete()
        save.renameTo(File(bench.disk.parentFile, "Lantern.sav"))

        deletion.delete()

        assertFalse(folder.exists())
    }

    @Test
    fun `a save a version holds, and an empty one, do not stop it`() = runBlocking {
        save.writeText("kept before")
        File(folder, "Lantern.dsv").createNewFile()

        deletion.delete()

        assertFalse(folder.exists())
    }

    @Test
    fun `a folder with only the game's own files goes`() = runBlocking {
        File(folder, "Lantern.bin").writeText("data")
        File(folder, "readme.txt").writeText("text")

        deletion.delete()

        assertFalse(folder.exists())
    }

    @Test
    fun `Remove Local Files leaves the game and names the file`() = runBlocking {
        store(folder)
        save.writeText("played in melonDS")

        assertEquals(RemovedFiles(0, listOf("Lantern (Lantern.sav)")), deletion.removeFilesOfPlatform())

        assertTrue(save.exists())
    }

    @Test
    fun `a reset counts and names it`() = runBlocking {
        store(folder)
        save.writeText("played in melonDS")
        val reader = deletion.parts().build<SaveLossReader>()

        val loss = reader.read(SavesAtStake.AllWithGameFiles)

        assertEquals(reader.read(SavesAtStake.All).count + 1, loss.count)
        assertEquals(1, loss.uncopied.size)
    }
}
