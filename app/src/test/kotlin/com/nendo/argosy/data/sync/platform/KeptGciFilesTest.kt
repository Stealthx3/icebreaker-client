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
    private val context = mockk<Context>(relaxed = true) { every { filesDir } returns root }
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

        assertTrue(keeper.keep(1L, "dolphin", files))

        assertTrue(row.captured.isLocked && row.captured.isRollback)
        ZipFile(stored().single()).use { zip ->
            assertEquals(setOf("a.gci", "twin.gci"), zip.entries().toList().map { it.name }.toSet())
            assertEquals(File(files[1]).readBytes().toList(), zip.getInputStream(zip.getEntry("twin.gci")).readBytes().toList())
        }
    }

    @Test
    fun `an incomplete copy is refused and leaves nothing behind`() = runTest {
        assertFalse(keeper.keep(1L, "dolphin", files + File(root, "card/gone.gci").absolutePath))

        assertTrue(stored().isEmpty())
        coVerify(exactly = 0) { dao.insert(any()) }
    }
}
