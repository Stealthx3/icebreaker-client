package com.nendo.argosy.data.repository

import android.content.Context
import com.nendo.argosy.data.local.dao.GameDao
import com.nendo.argosy.data.local.dao.SaveCacheDao
import com.nendo.argosy.data.local.dao.SaveSyncDao
import com.nendo.argosy.data.local.entity.GameEntity
import com.nendo.argosy.data.local.entity.SaveCacheEntity
import com.nendo.argosy.data.local.entity.SaveSyncEntity
import com.nendo.argosy.data.model.GameSource
import com.nendo.argosy.data.remote.romm.RomMApi
import com.nendo.argosy.data.remote.romm.RomMSave
import com.nendo.argosy.data.sync.SaveArchiver
import com.nendo.argosy.data.sync.fixtures.notRoutedSigil
import com.nendo.argosy.data.sync.fixtures.realFsFal
import com.nendo.argosy.data.sync.platform.ExtractResult
import com.nendo.argosy.data.sync.platform.PlatformSaveHandlerRegistry
import io.mockk.coEvery
import io.mockk.coVerify
import io.mockk.every
import io.mockk.mockk
import io.mockk.spyk
import kotlinx.coroutines.test.runTest
import okhttp3.ResponseBody.Companion.toResponseBody
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import retrofit2.Response
import java.io.ByteArrayOutputStream
import java.io.File
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream
import kotlin.io.path.createTempDirectory
import kotlin.random.Random

class SaveDownloaderPutBackTest {
    private lateinit var tempDir: File
    private lateinit var downloader: SaveDownloader
    private lateinit var base: File

    private val context: Context = mockk(relaxed = true)
    private val api: RomMApi = mockk(relaxed = true)
    private val apiClient: SaveSyncApiClient = mockk(relaxed = true)
    private val gameDao: GameDao = mockk(relaxed = true)
    private val saveSyncDao: SaveSyncDao = mockk(relaxed = true)
    private val saveCacheDao: SaveCacheDao = mockk(relaxed = true)
    private val syncPreferences: com.nendo.argosy.data.preferences.SyncPreferencesRepository = mockk(relaxed = true)
    private val kept = mutableListOf<SaveCacheEntity>()

    @Before
    fun setup() {
        tempDir = createTempDirectory("put_back").toFile()
        base = File(tempDir, "emulator/saves").apply { mkdirs() }
        every { context.filesDir } returns tempDir
        every { context.cacheDir } returns File(tempDir, "cache").apply { mkdirs() }
        val fal = realFsFal()
        val archiver = SaveArchiver(mockk(relaxed = true), fal)
        val sigil = notRoutedSigil()
        val registry = PlatformSaveHandlerRegistry(
            context = context, fal = fal, saveArchiver = archiver, switchSaveHandler = mockk(relaxed = true),
            gciSaveHandler = mockk(relaxed = true), retroArchSaveHandler = mockk(relaxed = true),
            defaultSaveHandler = mockk(relaxed = true), unitSaveHandler = mockk(relaxed = true),
            sigilSaveHandler = sigil, dreamcastSaveHandler = mockk(relaxed = true)
        )
        coEvery { syncPreferences.isSecureSaves() } returns true
        coEvery { syncPreferences.getRommUserId() } returns 1L
        coEvery { saveCacheDao.insert(any()) } answers {
            kept += firstArg<SaveCacheEntity>().copy(id = kept.size + 1L)
            kept.size.toLong()
        }
        coEvery { saveCacheDao.getById(any()) } answers { kept.firstOrNull { it.id == firstArg<Long>() } }
        coEvery { saveCacheDao.getAllByGameAndHash(any(), any(), any()) } answers { kept.filter { it.contentHash == thirdArg<String>() } }
        coEvery { saveCacheDao.getAllByGameChannelAndHash(any(), any(), any(), any()) } returns emptyList()
        val manager = SaveCacheManager(
            context = context, saveCacheDao = saveCacheDao, saveChannelDao = mockk(relaxed = true), saveSyncDao = saveSyncDao, pendingSyncQueueDao = mockk(relaxed = true),
            gameDao = gameDao, preferencesRepository = mockk(relaxed = true), syncPreferencesRepository = syncPreferences,
            savePathResolver = mockk(relaxed = true), saveArchiver = archiver, fal = fal, saveHandlerRegistry = registry,
            saveOwnershipTracker = mockk(relaxed = true), saveOwnershipDao = mockk(relaxed = true),
            saveUnitResolver = mockk(relaxed = true), gciSaveHandler = mockk(relaxed = true), sigilSaveHandler = sigil
        )
        every { apiClient.getApi() } returns api
        every { apiClient.getDeviceId() } returns null
        every { apiClient.hasEnoughDiskSpace(any(), any()) } returns true
        every { apiClient.getHandler(any(), any(), any()) } answers { registry.getFolderHandler(secondArg())!! }
        coEvery { apiClient.isSigilRoutedFor(any(), any(), any(), any()) } returns false
        coEvery { apiClient.withRetry<Any?>(any(), any(), any(), any()) } coAnswers { arg<suspend () -> Any?>(3).invoke() }
        coEvery { apiClient.clearSavesBeforeRestore(any(), any(), any(), any()) } answers {
            registry.getFolderHandler(secondArg())!!.findAllSaveFoldersBySaveId(firstArg(), thirdArg()).all { File(it).deleteRecursively() }
        }
        coEvery { saveSyncDao.getCorruptZipTimestamp(any(), any(), any(), any()) } returns null
        downloader = SaveDownloader(
            context = context, saveSyncDao = saveSyncDao, saveCacheDao = saveCacheDao, emulatorResolver = mockk(relaxed = true),
            gameDao = gameDao, activeSaveRepository = mockk(relaxed = true), titleDbRepository = mockk(relaxed = true),
            titleIdExtractor = mockk(relaxed = true), saveArchiver = archiver, savePathResolver = mockk(relaxed = true),
            syncPreferencesRepository = syncPreferences, saveCacheManager = dagger.Lazy { manager }, fal = fal,
            switchSaveHandler = mockk(relaxed = true), gciSaveHandler = mockk(relaxed = true), apiClient = dagger.Lazy { apiClient },
            emulatorSaveConfigRepository = mockk(relaxed = true),
            unitSaveHandler = mockk(relaxed = true), saveUnitResolver = mockk(relaxed = true), sigilSaveHandler = sigil
        )
    }

    @After
    fun tearDown() {
        tempDir.deleteRecursively()
    }

    private fun game(platform: String, emulatorId: String, saveId: String) {
        coEvery { gameDao.getById(5L) } returns GameEntity(
            id = 5L, platformId = 1L, title = "Game", sortTitle = "game", localPath = "/roms/game.iso", rommId = 200L,
            igdbId = null, source = GameSource.ROMM_SYNCED, platformSlug = platform, saveId = saveId
        )
        coEvery { saveSyncDao.getByGameEmulatorAndChannel(5L, emulatorId, any(), any()) } returns SaveSyncEntity(
            id = 1L, gameId = 5L, rommId = 200L, emulatorId = emulatorId, channelName = "autosave",
            rommSaveId = 9L, localSavePath = base.path, syncStatus = SaveSyncEntity.STATUS_SERVER_NEWER
        )
        coEvery { api.getSave(9L) } returns Response.success(
            RomMSave(
                id = 9L, romId = 200L, userId = 1L, emulator = emulatorId, fileName = "save.zip",
                downloadPath = "/saves/save.zip", updatedAt = "2026-10-01T00:00:00Z"
            )
        )
    }

    private fun serverSends(vararg files: String, isWhole: Boolean = false) {
        val whole = ByteArrayOutputStream().also { out ->
            ZipOutputStream(out).use { zip ->
                files.forEach {
                    zip.putNextEntry(ZipEntry(it))
                    zip.write(Random(1).nextBytes(20_000))
                    zip.closeEntry()
                }
            }
        }.toByteArray()
        coEvery { api.downloadRaw(any()) } answers {
            Response.success(whole.copyOf(if (isWhole) whole.size else whole.size - 12_000).toResponseBody())
        }
    }

    private fun holds(folder: String, text: String) = File(base, "$folder/DATA.BIN").apply { parentFile.mkdirs(); writeText(text) }

    private fun onDisk() = base.walkTopDown().filter { it.isFile }.associate { it.relativeTo(base).path to it.readText(Charsets.ISO_8859_1) }

    private suspend fun assertPutBack(emulatorId: String) {
        val before = onDisk()

        downloader.putsBack = false
        assertTrue(downloader.downloadSave(5L, emulatorId, "autosave") is SaveSyncResult.Error)
        assertNotEquals("the broken archive never reached the disk, so this proves nothing", before, onDisk())

        base.listFiles()?.forEach { it.deleteRecursively() }
        before.forEach { (path, text) -> File(base, path).apply { parentFile.mkdirs(); writeText(text, Charsets.ISO_8859_1) } }
        downloader.putsBack = true
        assertTrue(downloader.downloadSave(5L, emulatorId, "autosave") is SaveSyncResult.Error)
        assertEquals(before, onDisk())
    }

    @Test
    fun `a PSP save returns with all its folders when the server's archive breaks off`() = runTest {
        game("psp", "ppsspp", "ULUS10064")
        holds("ULUS10064DATA00", "progress")
        holds("ULUS10064SETTINGS", "settings")
        holds("UCUS98765DATA00", "another game")
        serverSends("ULUS10064DATA00/DATA.BIN", "ULUS10064SETTINGS/DATA.BIN")

        assertPutBack("ppsspp")
    }

    private fun ps2Card() {
        game("ps2", "pcsx2", "BASLUS-20152")
        File(base, "_pcsx2_superblock").writeBytes(com.nendo.argosy.data.sync.platform.Ps2FolderCardSuperblock.formatted8Mb())
        holds("BASLUS-20152AC04", "progress")
        holds("BASLUS-20152AC04/ICON", "icon")
        holds("BASLUS-21050", "another game")
    }

    @Test
    fun `a PS2 folder card returns as it was when a file cannot be written halfway`() = runTest {
        ps2Card()
        serverSends("BASLUS-20152AC04/DATA.BIN", "BASLUS-20152AC04/ICON", isWhole = true)

        assertPutBack("pcsx2")
    }

    @Test
    fun `a PS2 archive that breaks off is refused before the card is touched`() = runTest {
        ps2Card()
        val before = onDisk()
        serverSends("BASLUS-20152AC04/DATA.BIN", "BASLUS-20152AC05/DATA.BIN")

        assertTrue(downloader.downloadSave(5L, "pcsx2", "autosave") is SaveSyncResult.Error)

        assertEquals(before, onDisk())
    }

    @Test
    fun `an archive reported as damaged is repaired through the upload that checks the slot`() = runTest {
        game("psp", "ppsspp", "ULUS10064")
        holds("ULUS10064DATA00", "progress")
        serverSends("ULUS10064DATA00/DATA.BIN", isWhole = true)
        val handler = spyk(apiClient.getHandler(null, "psp", "ppsspp"))
        coEvery { handler.extractDownload(any(), any()) } returns ExtractResult(false, null, "damaged", corruptZip = true)
        every { apiClient.getHandler(any(), any(), any()) } returns handler
        coEvery { apiClient.uploadSave(any(), any(), any(), any(), any(), any(), any()) } returns SaveSyncResult.Success()

        assertEquals(SaveSyncResult.Success(), downloader.downloadSave(5L, "ppsspp", "autosave"))

        coVerify(exactly = 1) { apiClient.uploadSave(5L, "ppsspp", "autosave", true, false, any(), any()) }
    }
}
