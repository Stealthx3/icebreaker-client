package com.nendo.argosy.data.sync.platform

import android.content.Context
import com.nendo.argosy.data.local.dao.GameDao
import com.nendo.argosy.data.local.dao.SaveCacheDao
import com.nendo.argosy.data.local.entity.SaveCacheEntity
import com.nendo.argosy.data.preferences.SyncPreferencesRepository
import com.nendo.argosy.data.storage.FileAccessLayer
import com.nendo.argosy.data.sync.SaveArchiver
import io.mockk.coEvery
import io.mockk.coVerify
import io.mockk.every
import io.mockk.mockk
import io.mockk.slot
import kotlinx.coroutines.test.runTest
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.util.zip.ZipFile
import kotlin.io.path.createTempDirectory

class KeptGciFilesTest {
    private val root = createTempDirectory("kept_gci").toFile()
    private val dao = mockk<SaveCacheDao>(relaxed = true) { coEvery { getAllByGameAndHash(any(), any(), any()) } returns emptyList() }
    private val fal = mockk<FileAccessLayer>(relaxed = true) {
        every { getTransformedFile(any()) } answers { File(firstArg<String>()) }
        every { readBytes(any()) } answers { File(firstArg<String>()).takeIf { it.isFile }?.readBytes() }
    }
    private val context = mockk<Context>(relaxed = true) {
        every { filesDir } returns root
        every { cacheDir } returns File(root, "cache").apply { mkdirs() }
    }
    private val prefs = mockk<SyncPreferencesRepository>(relaxed = true) { coEvery { getRommUserId() } returns null }
    private val keeper = KeptGciFiles(context, fal, SaveArchiver(mockk(relaxed = true), fal), dao, mockk<GameDao>(relaxed = true), prefs)
    private val files = listOf("a.gci" to 1, "twin.gci" to 2).map { (name, fill) ->
        File(root, "card/$name").apply { parentFile.mkdirs(); writeBytes(ByteArray(64) { fill.toByte() }) }.absolutePath
    }

    @After
    fun tearDown() {
        root.deleteRecursively()
    }

    private fun stored() = File(root, "card").parentFile.walkTopDown().filter { it.extension == "zip" }.toList()

    @Test
    fun `every file is kept in one locked rollback version`() = runTest {
        val row = slot<SaveCacheEntity>()
        coEvery { dao.insert(capture(row)) } returns 5L

        assertTrue(keeper.keep(1L, "dolphin", files, files.take(1)))

        assertTrue(row.captured.isLocked && row.captured.isRollback)
        ZipFile(stored().single()).use { zip ->
            assertEquals(setOf("a.gci", "twin.gci"), zip.entries().toList().map { it.name }.toSet())
            assertEquals(File(files[1]).readBytes().toList(), zip.getInputStream(zip.getEntry("twin.gci")).readBytes().toList())
        }
    }

    @Test
    fun `an incomplete copy is refused and leaves nothing behind`() = runTest {
        assertFalse(keeper.keep(1L, "dolphin", files + File(root, "card/gone.gci").absolutePath, files.take(1)))

        assertTrue(stored().isEmpty())
        coVerify(exactly = 0) { dao.insert(any()) }
    }

    private val handler = GciSaveHandler(context, realFal(), SaveArchiver(mockk(relaxed = true), realFal()), KeptGciFiles(context, realFal(), SaveArchiver(mockk(relaxed = true), realFal()), dao, mockk<GameDao>(relaxed = true), prefs)).apply { swapsWholeCard = true }
    private val cardDir = File(root, "GC/USA/Card A")

    private fun realFal() = mockk<FileAccessLayer>(relaxed = true) {
        every { getTransformedFile(any()) } answers { File(firstArg<String>()) }
        every { readBytes(any()) } answers { File(firstArg<String>()).takeIf { it.isFile }?.readBytes() }
        every { exists(any()) } answers { File(firstArg<String>()).exists() }
        every { delete(any()) } answers { File(firstArg<String>()).delete() }
        every { mkdirs(any()) } answers { File(firstArg<String>()).mkdirs() }
        every { copyFile(any(), any()) } answers { File(firstArg<String>()).copyTo(File(secondArg<String>()), overwrite = true); true }
        every { commitSaveAccess(any()) } returns true
        every { listFiles(any()) } answers {
            File(firstArg<String>()).listFiles()?.map { com.nendo.argosy.data.storage.FileInfo(it.absolutePath, it.name, it.isDirectory, it.isFile, it.length(), it.lastModified()) }
        }
    }

    private fun gci(name: String, save: String, fill: Int, dir: File = cardDir) = com.nendo.argosy.data.sync.fixtures.SaveFixtures.gciSave(
        File(dir.apply { mkdirs() }, name), gameId = "GZLE", makerCode = "01", internalFilename = save, payload = ByteArray(256) { fill.toByte() }
    )

    private fun card() = cardDir.listFiles().orEmpty().associate { it.name to it.readBytes().toList() }

    private fun incoming(): File {
        val dir = File(root, "incoming")
        val files = listOf(gci("a.gci", "DATA", 11, dir), gci("c.gci", "OTHER", 13, dir))
        return File(root, "incoming.zip").also { zip ->
            java.util.zip.ZipOutputStream(zip.outputStream()).use { out ->
                files.forEach { out.putNextEntry(java.util.zip.ZipEntry(it.name)); out.write(it.readBytes()); out.closeEntry() }
            }
        }
    }

    private fun twinnedCard() {
        gci("a.gci", "DATA", 1)
        gci("b.gci", "DATA", 2)
        gci("c.gci", "OTHER", 3)
    }

    @Test
    fun `a twinned card comes back byte for byte from its kept version`() = runTest {
        twinnedCard()
        val before = card()
        val row = slot<SaveCacheEntity>()
        coEvery { dao.insert(capture(row)) } returns 5L

        assertEquals(2, handler.placeUnitArchive(incoming(), cardDir.path, 1L, "dolphin").size)
        assertEquals(setOf("a.gci", "c.gci"), card().keys)

        val kept = File(com.nendo.argosy.util.AppPaths.saveCacheDir(root), row.captured.cachePath)
        assertEquals(3, handler.placeUnitArchive(kept, cardDir.path, 1L, "dolphin").size)
        assertEquals(before, card())
    }

    @Test
    fun `a kept card carries the hash the restored card is judged by`() = runTest {
        twinnedCard()
        val row = slot<SaveCacheEntity>()
        coEvery { dao.insert(capture(row)) } returns 5L
        handler.placeUnitArchive(incoming(), cardDir.path, 1L, "dolphin")
        val kept = File(com.nendo.argosy.util.AppPaths.saveCacheDir(root), row.captured.cachePath)
        handler.placeUnitArchive(kept, cardDir.path, 1L, "dolphin")

        val archiver = SaveArchiver(mockk(relaxed = true), realFal())
        val unit = File(root, "judged.zip")
        archiver.zipFiles(handler.unitMembers(File(cardDir, "a.gci").path).map { File(it) }, unit)

        assertEquals(archiver.calculateZipHash(unit), row.captured.contentHash)
    }

    @Test
    fun `twins are kept even when every file name comes back`() = runTest {
        twinnedCard()
        val all = File(root, "all.zip")
        java.util.zip.ZipOutputStream(all.outputStream()).use { out ->
            card().forEach { (name, bytes) -> out.putNextEntry(java.util.zip.ZipEntry(name)); out.write(bytes.toByteArray()); out.closeEntry() }
        }

        handler.placeUnitArchive(all, cardDir.path, 1L, "dolphin")

        coVerify(exactly = 1) { dao.insert(match { it.isLocked && it.isRollback }) }
    }

    @Test
    fun `a card whose files cannot be kept is not touched`() = runTest {
        twinnedCard()
        val before = card()
        com.nendo.argosy.util.AppPaths.saveCacheDir(root).apply { parentFile?.mkdirs(); deleteRecursively(); writeText("in the way") }

        assertTrue(handler.placeUnitArchive(incoming(), cardDir.path, 1L, "dolphin").isEmpty())
        assertFalse(handler.keepTwins(1L, "dolphin", File(cardDir, "b.gci").path))

        assertEquals(before, card())
    }
}
