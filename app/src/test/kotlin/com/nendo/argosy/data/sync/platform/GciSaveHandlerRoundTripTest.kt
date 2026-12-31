package com.nendo.argosy.data.sync.platform

import android.content.Context
import com.nendo.argosy.data.emulator.SavePathConfig
import com.nendo.argosy.data.sync.SaveArchiver
import com.nendo.argosy.data.sync.fixtures.SaveFixtures
import com.nendo.argosy.data.sync.fixtures.realFsFal
import com.nendo.argosy.data.storage.AndroidDataAccessor
import io.mockk.every
import io.mockk.mockk
import kotlinx.coroutines.test.runTest
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import java.io.File
import kotlin.io.path.createTempDirectory

class GciSaveHandlerRoundTripTest {

    private lateinit var tempDir: File
    private lateinit var baseDir: File
    private lateinit var romFile: File
    private lateinit var handler: GciSaveHandler

    private val androidDataAccessor = mockk<AndroidDataAccessor>(relaxed = true)
    private val context = mockk<Context>(relaxed = true)

    private val gameId = "GZLE"
    private val makerCode = "01"

    @Before
    fun setUp() {
        tempDir = createTempDirectory("gci_roundtrip").toFile()
        baseDir = File(tempDir, "memcards").apply { mkdirs() }
        romFile = SaveFixtures.gameCubeRom(File(tempDir, "rom.iso"), gameId = gameId, makerCode = makerCode)
        every { context.cacheDir } returns File(tempDir, "cache").apply { mkdirs() }
        val fal = realFsFal()
        val archiver = SaveArchiver(androidDataAccessor, fal)
        handler = GciSaveHandler(context, fal, archiver).apply { marksPlacing = true }
    }

    @After
    fun tearDown() {
        tempDir.deleteRecursively()
    }

    @Test
    fun `multi-gci bundle round-trips into Region Card layout`() = runTest {
        val cardDir = File(baseDir, "USA/Card A").apply { mkdirs() }
        val saveA = SaveFixtures.gciSave(
            File(cardDir, "$makerCode-$gameId-ZELDA_DATA.gci"),
            gameId = gameId,
            makerCode = makerCode,
            internalFilename = "ZELDA_DATA",
            payload = ByteArray(1024) { it.toByte() },
        )
        val saveB = SaveFixtures.gciSave(
            File(cardDir, "$makerCode-$gameId-ZELDA_BACK.gci"),
            gameId = gameId,
            makerCode = makerCode,
            internalFilename = "ZELDA_BACK",
            payload = ByteArray(512) { (it * 3).toByte() },
        )
        val originalA = saveA.readBytes()
        val originalB = saveB.readBytes()

        val ctx = saveContext()
        val prepared = handler.prepareForUpload(saveA.absolutePath, ctx)
            ?: error("prepareForUpload returned null")
        assertTrue("Bundle file should exist", prepared.file.exists())
        assertTrue(prepared.isTemporary)

        saveA.delete()
        saveB.delete()
        assertTrue("Cleared source GCIs before extract", baseDir.walkTopDown().none { it.isFile && it.extension.equals("gci", ignoreCase = true) })

        val result = handler.extractDownload(prepared.file, ctx)
        assertTrue("Extract reported failure: ${result.error}", result.success)

        val restoredA = File(cardDir, "$makerCode-$gameId-ZELDA_DATA.gci")
        val restoredB = File(cardDir, "$makerCode-$gameId-ZELDA_BACK.gci")
        assertTrue("Save A missing after extract", restoredA.exists())
        assertTrue("Save B missing after extract", restoredB.exists())
        assertEquals(originalA.toList(), restoredA.readBytes().toList())
        assertEquals(originalB.toList(), restoredB.readBytes().toList())
    }

    @Test
    fun `a bundle download leaves this game's saves in another card folder alone`() = runTest {
        val cardA = File(baseDir, "USA/Card A").apply { mkdirs() }
        val cardB = File(baseDir, "USA/Card B").apply { mkdirs() }
        val save = SaveFixtures.gciSave(
            File(cardA, "$makerCode-$gameId-ZELDA_DATA.gci"),
            gameId = gameId,
            makerCode = makerCode,
            internalFilename = "ZELDA_DATA",
            payload = ByteArray(256) { it.toByte() },
        )
        SaveFixtures.gciSave(
            File(cardA, "$makerCode-$gameId-ZELDA_BACK.gci"),
            gameId = gameId,
            makerCode = makerCode,
            internalFilename = "ZELDA_BACK",
            payload = ByteArray(128) { (it * 3).toByte() },
        )
        val otherCard = SaveFixtures.gciSave(
            File(cardB, "$makerCode-$gameId-ZELDA_OTHER.gci"),
            gameId = gameId,
            makerCode = makerCode,
            internalFilename = "ZELDA_OTHER",
            payload = ByteArray(256) { (it * 5).toByte() },
        )
        val otherBytes = otherCard.readBytes()
        val ctx = saveContext()
        val prepared = handler.prepareForUpload(save.absolutePath, ctx) ?: error("prepareForUpload returned null")
        val bundle = File(tempDir, "bundle.zip").also { prepared.file.copyTo(it) }

        val result = handler.extractDownload(bundle, ctx)

        assertTrue("Extract reported failure: ${result.error}", result.success)
        assertTrue("A save in another card folder was deleted", otherCard.exists())
        assertEquals(otherBytes.toList(), otherCard.readBytes().toList())
    }

    @Test
    fun `a core memory dump never uploads as a GameCube save`() = runTest {
        val dump = File(baseDir, "Super Smash Bros. Melee.srm").apply { writeBytes(ByteArray(296960) { 0xFF.toByte() }) }

        assertNull(handler.prepareForUpload(dump.absolutePath, saveContext()))
    }

    @Test
    fun `a cached path naming a non-gci file is not trusted`() {
        assertTrue(handler.isValidCachedSavePath("/storage/emulated/0/GC/USA/Card A/01-GZLE-ZELDA.gci"))
        assertTrue(handler.isValidCachedSavePath("/data/user/0/com.nendo.argosy/files/saves/GC"))
        assertFalse(handler.isValidCachedSavePath("/storage/emulated/0/RetroArch/saves/Melee.srm"))
    }

    @Test
    fun `only gci files and gci bundles are GameCube server saves`() {
        assertTrue(GciSaveHandler.isGciServerFileName("01-GZLE-ZELDA.gci"))
        assertTrue(GciSaveHandler.isGciServerFileName("Zelda [2026-06-20_10-00-00].zip"))
        assertFalse(GciSaveHandler.isGciServerFileName("Super Smash Bros. Melee [2026-10-20_05-21-15].srm"))
    }

    @Test
    fun `a download replaces the same save under another file name`() = runTest {
        val cardDir = File(baseDir, "USA/Card A").apply { mkdirs() }
        fun save(file: File, fill: Int) = SaveFixtures.gciSave(
            file, gameId = gameId, makerCode = makerCode, internalFilename = "ZELDA_DATA", payload = ByteArray(256) { fill.toByte() }
        )
        val held = save(File(cardDir, "$makerCode-$gameId.gci"), 1)
        val download = save(File(tempDir, "download.gci"), 2)
        val expected = download.readBytes().toList()

        val result = handler.extractDownload(download, saveContext())

        assertTrue("Extract reported failure: ${result.error}", result.success)
        assertEquals(expected, held.readBytes().toList())
        assertEquals(listOf(held.name), cardDir.list()?.toList())
    }

    private val cardDir get() = File(baseDir, "USA/Card A").apply { mkdirs() }

    private fun gci(name: String, save: String, fill: Int, dir: File = cardDir) = SaveFixtures.gciSave(
        File(dir.apply { mkdirs() }, name), gameId = gameId, makerCode = makerCode, internalFilename = save, payload = ByteArray(256) { fill.toByte() }
    )

    private fun card() = cardDir.listFiles().orEmpty().associate { it.name to it.readBytes().toList() }

    private fun archiveOf(vararg files: File) = File(tempDir, "version-${System.nanoTime()}.zip").also { zip ->
        java.util.zip.ZipOutputStream(zip.outputStream()).use { out ->
            files.forEach { out.putNextEntry(java.util.zip.ZipEntry(it.name)); out.write(it.readBytes()); out.closeEntry() }
        }
    }

    private val elsewhere get() = File(tempDir, "elsewhere")

    private fun identities() = handler.unitMembers(cardDir.listFiles().orEmpty().first().path)
        .map { com.nendo.argosy.data.emulator.GameCubeHeaderParser.parseGciHeader(File(it))?.internalFilename }

    @Test
    fun `nothing is written to a card that holds two files for one save`() = runTest {
        gci("a.gci", "ZELDA_DATA", 1)
        gci("b.gci", "ZELDA_DATA", 2)
        gci("c.gci", "ZELDA_BACK", 3)
        val before = card()
        val single = gci("a.gci", "ZELDA_DATA", 9, elsewhere)

        assertTrue(handler.placeUnitArchive(archiveOf(single, gci("c.gci", "ZELDA_BACK", 8, elsewhere)), cardDir.path).isEmpty())
        assertTrue(!handler.placeSingle(single, File(cardDir, "b.gci").path))
        assertTrue(!handler.extractDownload(single, saveContext()).success)
        assertTrue(!handler.extractDownload(archiveOf(single), saveContext()).success)

        assertEquals(before, card())
    }

    @Test
    fun `a version that holds two files for one save is not written either`() = runTest {
        gci("a.gci", "ZELDA_DATA", 1)
        val before = card()

        val version = archiveOf(gci("a.gci", "ZELDA_DATA", 5, elsewhere), gci("z.gci", "ZELDA_DATA", 6, elsewhere))

        assertTrue(holdsTwinnedSaves(version))
        assertTrue(handler.placeUnitArchive(version, cardDir.path).isEmpty())
        assertEquals(before, card())
    }

    @Test
    fun `two identical copies of one save are no reason to stop until one of them changes`() = runTest {
        val first = gci("8P-GFZE-f_zero.dat.gci", "f_zero.dat", 2)
        val copy = gci("8P-GFZE-f_zero.dat0.gci", "f_zero.dat", 2)
        assertTrue(handler.twinsAmong(listOf(first.path, copy.path)).isEmpty())
        assertTrue(!holdsTwinnedSaves(archiveOf(first, copy)))

        gci("8P-GFZE-f_zero.dat0.gci", "f_zero.dat", 3)

        assertEquals(listOf(first.path, copy.path), handler.twinsAmong(listOf(first.path, copy.path)))
        assertTrue(holdsTwinnedSaves(archiveOf(first, copy)))
    }

    @Test
    fun `a restore under another file name leaves one file for the save`() = runTest {
        gci("old-name.gci", "ZELDA_DATA", 1)

        assertEquals(1, handler.placeUnitArchive(archiveOf(gci("new-name.gci", "ZELDA_DATA", 2, elsewhere)), cardDir.path).size)

        assertEquals(setOf("new-name.gci"), card().keys)
    }

    @Test
    fun `restoring one save over the file of another leaves one file for the save`() = runTest {
        gci("a.gci", "ZELDA_BACK", 1)
        gci("b.gci", "ZELDA_DATA", 2)
        val version = gci("b.gci", "ZELDA_DATA", 7, elsewhere)

        assertTrue(handler.placeSingle(version, File(cardDir, "a.gci").path))

        assertEquals(listOf("ZELDA_DATA"), identities())
        assertEquals(version.readBytes().toList(), card().values.single())
    }

    @Test
    fun `a download leaves one file for the save and the game's other save alone`() = runTest {
        gci("mine.gci", "ZELDA_DATA", 1)
        val other = gci("other.gci", "ZELDA_BACK", 2).readBytes().toList()

        assertTrue(handler.extractDownload(gci("server.gci", "ZELDA_DATA", 3, elsewhere), saveContext()).success)

        assertEquals(setOf("mine.gci", "other.gci"), card().keys)
        assertEquals(other, card()["other.gci"])
    }

    @Test
    fun `everything of the game counts, for keeping and for removing at an account switch`() = runTest {
        val files = listOf(gci("a.gci", "ZELDA_DATA", 1), gci("b.gci", "ZELDA_DATA", 2), gci("c.gci", "ZELDA_BACK", 3)).map { it.path }

        assertEquals(files, handler.unitMembers(files[1]))
        assertEquals(files, handler.sourcePathsFor(files[0], saveContext()))
        assertEquals(files.take(2), handler.twinsAmong(files))
    }

    @Test
    fun `a card that cannot take the new files keeps the old ones`() = runTest {
        gci("a.gci", "ZELDA_DATA", 1)
        gci("c.gci", "ZELDA_BACK", 3)
        val before = card()
        val fal = realFsFal().also { every { it.copyFile(any(), match { path -> "c.gci" in path }) } returns false }
        val full = GciSaveHandler(context, fal, SaveArchiver(androidDataAccessor, fal))

        assertTrue(full.placeUnitArchive(archiveOf(gci("a.gci", "ZELDA_DATA", 8, elsewhere), gci("c.gci", "ZELDA_BACK", 9, elsewhere)), cardDir.path).isEmpty())

        assertEquals(before, card())
    }

    @Test
    fun `cut off between two files, every file is whole and the earlier card is in its backup`() = runTest {
        gci("a.gci", "ZELDA_DATA", 1)
        gci("c.gci", "ZELDA_BACK", 3)
        val before = card()
        val backup = archiveOf(*handler.unitMembers(File(cardDir, "a.gci").path).map(::File).toTypedArray())
        val incoming = listOf(gci("a.gci", "ZELDA_DATA", 8, elsewhere), gci("c.gci", "ZELDA_BACK", 9, elsewhere))
        val after = incoming.associate { it.name to it.readBytes().toList() }
        var steps = 0
        handler.step = { if (steps++ == 1) throw IllegalStateException("killed") }

        runCatching { handler.placeUnitArchive(archiveOf(*incoming.toTypedArray()), cardDir.path) }

        val saves = card().filterKeys { it.endsWith(".gci") }
        assertEquals(mapOf("a.gci" to after["a.gci"], "c.gci" to before["c.gci"]), saves)
        assertTrue(handler.wasPlacingCutOff(File(cardDir, "c.gci").path))
        handler.step = {}
        assertEquals(2, handler.placeUnitArchive(backup, cardDir.path).size)
        assertTrue(!handler.wasPlacingCutOff(File(cardDir, "c.gci").path))
        assertEquals(before, card())
    }

    @Test
    fun `a chosen version is written to a folder of its own beside the card`() = runTest {
        gci("a.gci", "ZELDA_DATA", 1)
        gci("b.gci", "ZELDA_DATA", 2)
        val before = card()
        val chosen = gci("a.gci", "ZELDA_DATA", 7, elsewhere)

        val folder = File(handler.writeBesideCard(archiveOf(chosen), File(cardDir, "a.gci").path, "Zelda: Wind/Waker") ?: error("nothing written"))

        assertEquals(chosen.readBytes().toList(), File(folder, "a.gci").readBytes().toList())
        assertEquals(cardDir.parentFile, folder.parentFile.parentFile)
        assertEquals(before, card())
        assertEquals(2, handler.discoverAllSavePaths(saveContext().config, romFile.path).size)
    }

    private fun saveContext() = SaveContext(
        config = SavePathConfig(
            emulatorId = "dolphin",
            defaultPaths = listOf(baseDir.absolutePath),
            saveExtensions = listOf("gci"),
            usesGciFormat = true,
        ),
        romPath = romFile.absolutePath,
        saveId = gameId,
        emulatorPackage = "org.dolphinemu.dolphinemu",
        gameId = 1L,
        gameTitle = "Zelda",
        platformSlug = "ngc",
        emulatorId = "dolphin",
        localSavePath = null,
        coreName = null,
    )

    @Test
    fun `cut off before the last old file is gone, the card is still marked`() = runTest {
        gci("a.gci", "ZELDA_DATA", 1)
        gci("c.gci", "ZELDA_BACK", 3)
        handler.step = { if (it.endsWith("c.gci")) throw IllegalStateException("killed") }

        runCatching { handler.placeUnitArchive(archiveOf(gci("a.gci", "ZELDA_DATA", 8, elsewhere)), cardDir.path) }

        assertTrue(handler.wasPlacingCutOff(File(cardDir, "a.gci").path))
        handler.forgetCutOff(File(cardDir, "a.gci").path)
        assertTrue(!handler.wasPlacingCutOff(File(cardDir, "a.gci").path))
    }

    @Test
    fun `a newer server save takes the place of two identical copies as a whole`() = runTest {
        for (bundled in listOf(false, true)) {
            card().keys.forEach { File(cardDir, it).delete() }
            gci("a.gci", "ZELDA_DATA", 2)
            gci("b.gci", "ZELDA_DATA", 2)
            val other = gci("c.gci", "ZELDA_BACK", 3).readBytes().toList()
            val newer = gci("server.gci", "ZELDA_DATA", 9, elsewhere)
            val back = gci("c.gci", "ZELDA_BACK", 3, elsewhere)

            assertEquals(3, handler.unitMembers(File(cardDir, "a.gci").path).size)
            assertTrue(handler.extractDownload(if (bundled) archiveOf(newer, back) else newer, saveContext()).success)

            assertEquals(2, card().size)
            assertEquals(1, card().values.count { it == newer.readBytes().toList() })
            assertEquals(other, card()["c.gci"])
        }
    }

    @Test
    fun `cut off while replacing two identical copies, the card is marked and not taken for a finished one`() = runTest {
        gci("a.gci", "ZELDA_DATA", 2)
        gci("b.gci", "ZELDA_DATA", 2)
        var steps = 0
        handler.step = { if (steps++ == 1) throw IllegalStateException("killed") }

        runCatching { handler.extractDownload(gci("server.gci", "ZELDA_DATA", 9, elsewhere), saveContext()) }

        assertTrue(handler.wasPlacingCutOff(File(cardDir, "a.gci").path))
        assertEquals(2, handler.twinsAmong(handler.unitMembers(File(cardDir, "a.gci").path)).size)
    }

    @Test
    fun `killed after the last file, the card is complete and only the marker is left`() = runTest {
        gci("a.gci", "ZELDA_DATA", 1)
        val newer = gci("a.gci", "ZELDA_DATA", 8, elsewhere)
        handler.step = { if ("placing" in it) throw IllegalStateException("killed") }

        runCatching { handler.placeSingle(newer, File(cardDir, "a.gci").path) }

        assertEquals(newer.readBytes().toList(), card()["a.gci"])
        assertTrue(handler.wasPlacingCutOff(File(cardDir, "a.gci").path))
    }

    @Test
    fun `where nobody can be asked a cut off placing leaves no marker`() = runTest {
        handler.marksPlacing = false
        gci("a.gci", "ZELDA_DATA", 1)
        gci("c.gci", "ZELDA_BACK", 3)
        var steps = 0
        handler.step = { if (steps++ == 1) throw IllegalStateException("killed") }

        runCatching { handler.placeUnitArchive(archiveOf(gci("a.gci", "ZELDA_DATA", 8, elsewhere), gci("c.gci", "ZELDA_BACK", 9, elsewhere)), cardDir.path) }

        assertTrue(!handler.wasPlacingCutOff(File(cardDir, "a.gci").path))
    }

    @Test
    fun `a version that holds two files for one save returns whole to an empty card`() = runTest {
        val version = archiveOf(gci("a.gci", "ZELDA_DATA", 5, elsewhere), gci("z.gci", "ZELDA_DATA", 6, elsewhere))

        assertEquals(2, handler.placeUnitArchive(version, cardDir.path).size)

        assertEquals(setOf("a.gci", "z.gci"), card().keys)
        assertEquals(2, handler.twinsAmong(handler.unitMembers(File(cardDir, "a.gci").path)).size)
    }

    @Test
    fun `files an earlier placing left half way are removed by the next one, those of another game stay`() = runTest {
        gci("a.gci", "ZELDA_DATA", 1)
        gci("x.gci", "ZELDA_DATA", 2).renameTo(File(cardDir, "x.gci.icebreaker-new"))
        val foreign = SaveFixtures.gciSave(
            File(cardDir, "f.gci.icebreaker-new"), gameId = "GFZE", makerCode = "8P", internalFilename = "f_zero.dat", payload = ByteArray(64)
        )

        assertTrue(handler.placeSingle(gci("a.gci", "ZELDA_DATA", 8, elsewhere), File(cardDir, "a.gci").path))

        assertTrue(!File(cardDir, "x.gci.icebreaker-new").exists())
        assertTrue(foreign.exists())
    }
}
