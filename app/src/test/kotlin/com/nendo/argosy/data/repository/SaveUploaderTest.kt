package com.nendo.argosy.data.repository

import android.content.Context
import com.nendo.argosy.data.emulator.EmulatorResolver
import com.nendo.argosy.data.local.dao.GameDao
import com.nendo.argosy.data.local.dao.SaveCacheDao
import com.nendo.argosy.data.local.dao.SaveSyncDao
import com.nendo.argosy.data.local.entity.GameEntity
import com.nendo.argosy.data.local.entity.SaveCacheEntity
import com.nendo.argosy.data.local.entity.SaveSyncEntity
import com.nendo.argosy.data.model.GameSource
import com.nendo.argosy.data.remote.romm.RomMApi
import com.nendo.argosy.data.remote.romm.RomMSave
import com.nendo.argosy.data.storage.FileAccessLayer
import com.nendo.argosy.data.sync.SaveArchiver
import com.nendo.argosy.data.sync.SavePathResolver
import com.nendo.argosy.data.sync.platform.PlatformSaveHandler
import com.nendo.argosy.data.sync.platform.PreparedSave
import com.nendo.argosy.data.sync.platform.PlatformSaveHandlerRegistry
import com.nendo.argosy.data.titledb.TitleDbRepository
import io.mockk.coEvery
import io.mockk.coVerify
import io.mockk.every
import io.mockk.mockk
import kotlinx.coroutines.test.runTest
import okhttp3.MultipartBody
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import retrofit2.Response
import java.io.File
import java.time.Instant
import kotlin.io.path.createTempDirectory

class SaveUploaderTest {

    private lateinit var tempDir: File
    private lateinit var preparedFile: File

    private val context = mockk<Context>(relaxed = true)
    private val saveSyncDao = mockk<SaveSyncDao>(relaxed = true)
    private val saveCacheDao = mockk<SaveCacheDao>(relaxed = true)
    private val emulatorResolver = mockk<EmulatorResolver>(relaxed = true)
    private val gameDao = mockk<GameDao>(relaxed = true)
    private val titleDbRepository = mockk<TitleDbRepository>(relaxed = true)
    private val saveArchiver = mockk<SaveArchiver>(relaxed = true)
    private val savePathResolver = mockk<SavePathResolver>(relaxed = true)
    private val fal = mockk<FileAccessLayer>(relaxed = true)
    private val saveHandlerRegistry = mockk<PlatformSaveHandlerRegistry>(relaxed = true)
    private val conflictDetector = mockk<ConflictDetector>(relaxed = true)
    private val saveCacheManager = mockk<SaveCacheManager>(relaxed = true)
    private val romMApi = mockk<RomMApi>(relaxed = true)
    private val platformHandler = mockk<PlatformSaveHandler>(relaxed = true)
    private val apiClient = mockk<SaveSyncApiClient>(relaxed = true)
    private val ownershipTracker = mockk<com.nendo.argosy.data.sync.SaveOwnershipTracker>(relaxed = true)

    private val syncPreferences = mockk<com.nendo.argosy.data.preferences.SyncPreferencesRepository>(relaxed = true)
    private lateinit var uploader: SaveUploader

    private val gameId = 7L
    private val rommId = 99L
    private val emulatorId = "eden"
    private val deviceId = "device-1"

    private val game = GameEntity(
        id = gameId,
        platformId = 1L,
        platformSlug = "snes",
        title = "Super Mario World",
        sortTitle = "super mario world",
        localPath = "/roms/smw.sfc",
        rommId = rommId,
        igdbId = null,
        source = GameSource.ROMM_SYNCED
    )

    @Before
    fun setUp() {
        tempDir = createTempDirectory("save_uploader_test").toFile()
        preparedFile = File(tempDir, "smw.srm").apply {
            writeBytes(ByteArray(256) { 0x42 })
        }
        every { context.cacheDir } returns File(tempDir, "cache").apply { mkdirs() }

        every { apiClient.getApi() } returns romMApi
        every { apiClient.getDeviceId() } returns deviceId
        coEvery { apiClient.resolveEmulatorForGame(any()) } returns emulatorId
        coEvery { apiClient.resolveCoreForGame(any<GameEntity>()) } returns null
        every { apiClient.getHandler(any(), any(), any()) } returns platformHandler
        coEvery { apiClient.checkSavesForGame(any(), any()) } returns emptyList()

        coEvery { gameDao.getById(gameId) } returns game
        coEvery { ownershipTracker.otherGameAt(any(), any(), any()) } returns null
        coEvery { emulatorResolver.getEmulatorPackageForGame(any(), any(), any()) } returns null

        every { fal.exists(any()) } answers { File(firstArg<String>()).exists() }
        every { fal.isDirectory(any()) } answers { File(firstArg<String>()).isDirectory }
        every { fal.lastModified(any()) } answers { File(firstArg<String>()).lastModified() }

        coEvery { platformHandler.prepareForUpload(any(), any()) } returns PreparedSave(
            file = preparedFile,
            isTemporary = false
        )

        every { saveHandlerRegistry.isValidCachedSavePath(any(), any()) } returns true
        every { saveHandlerRegistry.sigil } returns com.nendo.argosy.data.sync.fixtures.notRoutedSigil()
        every { conflictDetector.detectUploadConflict(any(), any(), any(), any(), any(), any()) } returns null
        every { conflictDetector.pickLatestServerSave(any(), any(), any(), any()) } returns null

        coEvery { romMApi.downloadSaveContentWithDevice(any(), any(), any()) } answers { serverHolds(preparedFile.readBytes()) }

        uploader = SaveUploader(
            context = context,
            saveSyncDao = saveSyncDao,
            saveCacheDao = saveCacheDao,
            emulatorResolver = emulatorResolver,
            gameDao = gameDao,
            titleDbRepository = titleDbRepository,
            saveArchiver = saveArchiver,
            savePathResolver = savePathResolver,
            fal = fal,
            saveHandlerRegistry = saveHandlerRegistry,
            apiClient = dagger.Lazy { apiClient },
            conflictDetector = conflictDetector,
            saveCacheManager = dagger.Lazy { saveCacheManager },
            syncPreferencesRepository = syncPreferences,
            emulatorSaveConfigRepository = mockk(relaxed = true),
            saveOwnershipTracker = ownershipTracker
        )
    }

    @After
    fun tearDown() {
        tempDir.deleteRecursively()
    }

    @Test
    fun `skip-check returns Success noOp without invoking remote upload when hash matches anchor`() = runTest {
        val syncEntity = SaveSyncEntity(
            id = 11L,
            gameId = gameId,
            rommId = rommId,
            emulatorId = emulatorId,
            channelName = null,
            rommSaveId = 555L,
            localSavePath = preparedFile.absolutePath,
            syncStatus = SaveSyncEntity.STATUS_SYNCED,
            lastUploadedHash = "deadbeef",
            localContentHash = "deadbeef"
        )
        coEvery {
            saveSyncDao.getByGameEmulatorAndChannel(gameId, emulatorId, SaveSyncApiClient.AUTOSAVE_SLOT_NAME, any())
        } returns syncEntity
        every { saveArchiver.calculateContentHash(any()) } returns "deadbeef"
        coEvery { saveCacheDao.getByGameAndHash(any(), any(), any()) } returns null

        val result = uploader.uploadSave(gameId, emulatorId, channelName = null)

        assertTrue("expected Success but got $result", result is SaveSyncResult.Success)
        assertEquals(true, (result as SaveSyncResult.Success).noOp)
        coVerify(exactly = 0) { romMApi.uploadSave(any(), any(), any(), any(), any(), any<MultipartBody.Part>(), any()) }
        coVerify(exactly = 0) { romMApi.uploadSaveWithDevice(any(), any(), any(), any(), any(), any(), any(), any<MultipartBody.Part>(), any()) }
    }

    @Test
    fun `a retroarch core without save sync uploads nothing even from an earlier core's cached path`() = runTest {
        coEvery { apiClient.resolveCoreForGame(any<GameEntity>(), "retroarch_64") } returns "mesen2"
        coEvery {
            saveSyncDao.getByGameEmulatorAndChannel(gameId, "retroarch_64", SaveSyncApiClient.AUTOSAVE_SLOT_NAME, any())
        } returns SaveSyncEntity(
            id = 12L, gameId = gameId, rommId = rommId, emulatorId = "retroarch_64", channelName = null,
            rommSaveId = 556L, localSavePath = preparedFile.absolutePath, syncStatus = SaveSyncEntity.STATUS_SYNCED
        )

        val result = uploader.uploadSave(gameId, "retroarch_64", channelName = null)

        assertTrue("expected NoSaveFound but got $result", result is SaveSyncResult.NoSaveFound)
        coVerify(exactly = 0) { romMApi.uploadSave(any(), any(), any(), any(), any(), any<MultipartBody.Part>(), any()) }
        coVerify(exactly = 0) { romMApi.uploadSaveWithDevice(any(), any(), any(), any(), any(), any(), any(), any<MultipartBody.Part>(), any()) }
    }

    @Test
    fun `a game that launches with an ad-hoc app is not configured and never uploads`() = runTest {
        coEvery { apiClient.resolveEmulatorForGame(any()) } returns null
        coEvery { apiClient.launchesAdHoc(any()) } returns true

        val result = uploader.uploadSave(gameId, "default", channelName = null)

        assertTrue("expected NotConfigured but got $result", result is SaveSyncResult.NotConfigured)
        coVerify(exactly = 0) { romMApi.uploadSaveWithDevice(any(), any(), any(), any(), any(), any(), any(), any<MultipartBody.Part>(), any()) }
    }

    @Test
    fun `a save another game last wrote at the shared path is never uploaded for this game`() = runTest {
        coEvery {
            saveSyncDao.getByGameEmulatorAndChannel(gameId, emulatorId, SaveSyncApiClient.AUTOSAVE_SLOT_NAME, any())
        } returns SaveSyncEntity(
            id = 11L, gameId = gameId, rommId = rommId, emulatorId = emulatorId,
            localSavePath = preparedFile.absolutePath, syncStatus = SaveSyncEntity.STATUS_PENDING_UPLOAD
        )
        coEvery { ownershipTracker.otherGameAt(preparedFile.absolutePath, emulatorId, gameId) } returns 8L

        val result = uploader.uploadSave(gameId, emulatorId, channelName = null)

        assertTrue("expected NoSaveFound but got $result", result is SaveSyncResult.NoSaveFound)
        coVerify(exactly = 0) { romMApi.uploadSave(any(), any(), any(), any(), any(), any<MultipartBody.Part>(), any()) }
        coVerify(exactly = 0) { romMApi.uploadSaveWithDevice(any(), any(), any(), any(), any(), any(), any(), any<MultipartBody.Part>(), any()) }
    }

    @Test
    fun `a game with no emulator that is not ad-hoc still reports an error`() = runTest {
        coEvery { apiClient.resolveEmulatorForGame(any()) } returns null
        coEvery { apiClient.launchesAdHoc(any()) } returns false

        val result = uploader.uploadSave(gameId, "default", channelName = null)

        assertTrue("expected Error but got $result", result is SaveSyncResult.Error)
    }

    @Test
    fun `a save whose clock ticked but whose save data did not is skipped by identity`() = runTest {
        coEvery {
            saveSyncDao.getByGameEmulatorAndChannel(gameId, emulatorId, SaveSyncApiClient.AUTOSAVE_SLOT_NAME, any())
        } returns SaveSyncEntity(
            id = 11L, gameId = gameId, rommId = rommId, emulatorId = emulatorId, rommSaveId = 555L,
            localSavePath = preparedFile.absolutePath, syncStatus = SaveSyncEntity.STATUS_SYNCED,
            localContentHash = "ram-and-old-clock", localIdentityHash = "ram"
        )
        every { saveArchiver.calculateContentHash(any()) } returns "ram-and-new-clock"
        coEvery { saveCacheManager.calculateLocalSaveIdentity(any(), gameId, any()) } returns "ram"
        coEvery { saveCacheDao.getByGameAndHash(any(), any(), any()) } returns null

        val result = uploader.uploadSave(gameId, emulatorId, channelName = null)

        assertEquals(true, (result as SaveSyncResult.Success).noOp)
        coVerify(exactly = 0) { romMApi.uploadSaveWithDevice(any(), any(), any(), any(), any(), any(), any(), any<MultipartBody.Part>(), any()) }
        coVerify(exactly = 0) { romMApi.uploadSave(any(), any(), any(), any(), any(), any<MultipartBody.Part>(), any()) }
    }

    @Test
    fun `a save whose data changed is not skipped when only an old identity is recorded`() = runTest {
        coEvery {
            saveSyncDao.getByGameEmulatorAndChannel(gameId, emulatorId, SaveSyncApiClient.AUTOSAVE_SLOT_NAME, any())
        } returns SaveSyncEntity(
            id = 11L, gameId = gameId, rommId = rommId, emulatorId = emulatorId, rommSaveId = 555L,
            localSavePath = preparedFile.absolutePath, syncStatus = SaveSyncEntity.STATUS_SYNCED,
            localContentHash = "ram-and-old-clock", localIdentityHash = "ram"
        )
        every { saveArchiver.calculateContentHash(any()) } returns "played-and-new-clock"
        coEvery { saveCacheManager.calculateLocalSaveIdentity(any(), gameId, any()) } returns "played"
        coEvery { saveCacheDao.getByGameAndHash(any(), any(), any()) } returns null

        val result = uploader.uploadSave(gameId, emulatorId, channelName = null)

        assertTrue("expected an upload attempt, got noOp", result !is SaveSyncResult.Success || !result.noOp)
    }

    @Test
    fun `an unchanged upload links the active version to the server save it already is`() = runTest {
        coEvery {
            saveSyncDao.getByGameEmulatorAndChannel(gameId, emulatorId, SaveSyncApiClient.AUTOSAVE_SLOT_NAME, any())
        } returns SaveSyncEntity(
            id = 11L, gameId = gameId, rommId = rommId, emulatorId = emulatorId, channelName = "autosave",
            rommSaveId = 555L, localSavePath = preparedFile.absolutePath, syncStatus = SaveSyncEntity.STATUS_SYNCED,
            lastUploadedHash = "zip-md5", localContentHash = "zip-md5"
        )
        every { saveArchiver.calculateContentHash(any()) } returns "zip-md5"
        coEvery { saveCacheDao.getAllByGameChannelAndHash(any(), any(), any(), any()) } returns emptyList()
        coEvery { saveCacheDao.getActive(gameId, any()) } returns SaveCacheEntity(
            id = 42L, gameId = gameId, emulatorId = emulatorId, cachedAt = Instant.parse("2026-05-01T00:00:00Z"),
            saveSize = 256L, cachePath = "a/path", channelName = "autosave", contentHash = "folder-form", isActive = true
        )

        uploader.uploadSave(gameId, emulatorId, channelName = "autosave")

        coVerify { saveCacheDao.updateRommSaveId(42L, 555L) }
    }

    @Test
    fun `post-upload reconcile discards just-uploaded cache row when an older row already has the server hash`() = runTest {
        val older = SaveCacheEntity(
            id = 10L,
            gameId = gameId,
            emulatorId = emulatorId,
            cachedAt = Instant.parse("2026-05-01T00:00:00Z"),
            saveSize = 256L,
            cachePath = "older/path",
            channelName = "manual",
            contentHash = "abc123",
            rommSaveId = null
        )
        val newlyUploaded = SaveCacheEntity(
            id = 20L,
            gameId = gameId,
            emulatorId = emulatorId,
            cachedAt = Instant.parse("2026-05-02T00:00:00Z"),
            saveSize = 256L,
            cachePath = "newer/path",
            channelName = "manual",
            contentHash = "abc123",
            rommSaveId = null
        )

        coEvery {
            saveSyncDao.getByGameEmulatorAndChannel(gameId, emulatorId, "manual", any())
        } returns SaveSyncEntity(
            id = 1L,
            gameId = gameId,
            rommId = rommId,
            emulatorId = emulatorId,
            channelName = "manual",
            localSavePath = preparedFile.absolutePath,
            syncStatus = SaveSyncEntity.STATUS_PENDING_UPLOAD,
            lastUploadedHash = null
        )
        every { saveArchiver.calculateContentHash(any()) } returns "abc123"
        coEvery { saveCacheDao.getByGameAndHash(any(), any(), any()) } returns newlyUploaded
        coEvery {
            saveCacheDao.getAllByGameChannelAndHash(gameId, any(), "manual", "abc123")
        } returns listOf(older, newlyUploaded)

        val serverSave = serverSaveOf(id = 999L, contentHash = "abc123")
        coEvery {
            romMApi.uploadSaveWithDevice(any(), any(), any(), any(), any(), any(), any(), any<MultipartBody.Part>(), any())
        } returns Response.success(serverSave)

        val result = uploader.uploadSave(gameId, emulatorId, channelName = "manual", uploadedCacheId = 20L)

        assertTrue("expected Success but got $result", result is SaveSyncResult.Success)
        coVerify(exactly = 1) { saveCacheManager.deleteCachedSave(20L) }
        coVerify(exactly = 1) { saveCacheDao.updateRommSaveId(10L, 999L) }
        coVerify(exactly = 0) { saveCacheDao.updateRommSaveId(20L, any()) }
    }

    @Test
    fun `bytes already matching the server's current save are a no-op, never an upload or a conflict`() = runTest {
        coEvery {
            saveSyncDao.getByGameEmulatorAndChannel(gameId, emulatorId, "autosave", any())
        } returns SaveSyncEntity(
            id = 1L,
            gameId = gameId,
            rommId = rommId,
            emulatorId = emulatorId,
            channelName = "autosave",
            localSavePath = preparedFile.absolutePath,
            rommSaveId = 50L,
            localContentHash = "stale-local-form",
            syncStatus = SaveSyncEntity.STATUS_SYNCED
        )
        every { saveArchiver.calculateContentHash(any()) } returns "head-hash"
        every { apiClient.getCapabilities() } returns com.nendo.argosy.data.remote.romm.RomMCapabilities.from("5.3.1")
        every { conflictDetector.pickLatestServerSave(any(), any(), any(), any()) } returns
            serverSaveOf(id = 77L, contentHash = "head-hash")

        val result = uploader.uploadSave(gameId, emulatorId, channelName = "autosave")

        assertTrue("expected a no-op but got $result", result is SaveSyncResult.Success && result.noOp)
        coVerify(exactly = 0) {
            romMApi.uploadSaveWithDevice(any(), any(), any(), any(), any(), any(), any(), any<MultipartBody.Part>(), any())
        }
        coVerify {
            saveSyncDao.upsert(match { it.rommSaveId == 77L && it.lastUploadedHash == "head-hash" && it.localContentHash == "head-hash" })
        }
    }

    @Test
    fun `post-upload reconcile keeps and pairs the just-uploaded row when it is the only match`() = runTest {
        val newlyUploaded = SaveCacheEntity(
            id = 20L,
            gameId = gameId,
            emulatorId = emulatorId,
            cachedAt = Instant.parse("2026-05-02T00:00:00Z"),
            saveSize = 256L,
            cachePath = "newer/path",
            channelName = "manual",
            contentHash = "xyz789",
            rommSaveId = null
        )

        coEvery {
            saveSyncDao.getByGameEmulatorAndChannel(gameId, emulatorId, "manual", any())
        } returns SaveSyncEntity(
            id = 1L,
            gameId = gameId,
            rommId = rommId,
            emulatorId = emulatorId,
            channelName = "manual",
            localSavePath = preparedFile.absolutePath,
            syncStatus = SaveSyncEntity.STATUS_PENDING_UPLOAD,
            lastUploadedHash = null
        )
        every { saveArchiver.calculateContentHash(any()) } returns "xyz789"
        coEvery { saveCacheDao.getByGameAndHash(any(), any(), any()) } returns newlyUploaded
        coEvery {
            saveCacheDao.getAllByGameChannelAndHash(gameId, any(), "manual", "xyz789")
        } returns listOf(newlyUploaded)

        val serverSave = serverSaveOf(id = 999L, contentHash = "xyz789")
        coEvery {
            romMApi.uploadSaveWithDevice(any(), any(), any(), any(), any(), any(), any(), any<MultipartBody.Part>(), any())
        } returns Response.success(serverSave)

        val result = uploader.uploadSave(gameId, emulatorId, channelName = "manual", uploadedCacheId = 20L)

        assertTrue("expected Success but got $result", result is SaveSyncResult.Success)
        coVerify(exactly = 0) { saveCacheManager.deleteCachedSave(any()) }
        coVerify(exactly = 1) { saveCacheDao.updateRommSaveId(20L, 999L) }
    }

    @Test
    fun `skip-check self-heal must scope to caller channel (audit Bug A3)`() = runTest {
        val channelACache = SaveCacheEntity(
            id = 100L,
            gameId = gameId,
            emulatorId = emulatorId,
            cachedAt = Instant.parse("2026-05-01T00:00:00Z"),
            saveSize = 256L,
            cachePath = "a/path",
            channelName = "channel-A",
            contentHash = "shared-hash",
            rommSaveId = null,
        )
        val channelBCache = SaveCacheEntity(
            id = 200L,
            gameId = gameId,
            emulatorId = emulatorId,
            cachedAt = Instant.parse("2026-05-02T00:00:00Z"),
            saveSize = 256L,
            cachePath = "b/path",
            channelName = "channel-B",
            contentHash = "shared-hash",
            rommSaveId = null,
        )

        coEvery {
            saveSyncDao.getByGameEmulatorAndChannel(gameId, emulatorId, "channel-A", any())
        } returns SaveSyncEntity(
            id = 11L,
            gameId = gameId,
            rommId = rommId,
            emulatorId = emulatorId,
            channelName = "channel-A",
            rommSaveId = 555L,
            localSavePath = preparedFile.absolutePath,
            syncStatus = SaveSyncEntity.STATUS_SYNCED,
            lastUploadedHash = "shared-hash",
            localContentHash = "shared-hash"
        )
        every { saveArchiver.calculateContentHash(any()) } returns "shared-hash"
        coEvery { saveCacheDao.getByGameAndHash(gameId, any(), "shared-hash") } returns channelBCache
        coEvery {
            saveCacheDao.getAllByGameChannelAndHash(gameId, any(), "channel-A", "shared-hash")
        } returns listOf(channelACache)

        val result = uploader.uploadSave(gameId, emulatorId, channelName = "channel-A")

        assertTrue("expected Success but got $result", result is SaveSyncResult.Success)
        assertEquals(true, (result as SaveSyncResult.Success).noOp)
        coVerify(exactly = 1) {
            saveCacheDao.updateRommSaveId(100L, 555L)
        }
        coVerify(exactly = 0) {
            saveCacheDao.updateRommSaveId(200L, any())
        }
    }

    @Test
    fun `skip-check adopt-by-older-row updates older row rommSaveId with no discard (coverage gap)`() = runTest {
        val older = SaveCacheEntity(
            id = 10L,
            gameId = gameId,
            emulatorId = emulatorId,
            cachedAt = Instant.parse("2026-05-01T00:00:00Z"),
            saveSize = 256L,
            cachePath = "older/path",
            channelName = "manual",
            contentHash = "h-older",
            rommSaveId = null,
        )

        coEvery {
            saveSyncDao.getByGameEmulatorAndChannel(gameId, emulatorId, "manual", any())
        } returns SaveSyncEntity(
            id = 1L,
            gameId = gameId,
            rommId = rommId,
            emulatorId = emulatorId,
            channelName = "manual",
            localSavePath = preparedFile.absolutePath,
            syncStatus = SaveSyncEntity.STATUS_PENDING_UPLOAD,
            lastUploadedHash = null
        )
        every { saveArchiver.calculateContentHash(any()) } returns "h-older"
        coEvery { saveCacheDao.getByGameAndHash(gameId, any(), "h-older") } returns older
        coEvery {
            saveCacheDao.getAllByGameChannelAndHash(gameId, any(), "manual", "h-older")
        } returns listOf(older)

        val serverSave = serverSaveOf(id = 999L, contentHash = "h-older")
        coEvery {
            romMApi.uploadSaveWithDevice(any(), any(), any(), any(), any(), any(), any(), any<MultipartBody.Part>(), any())
        } returns Response.success(serverSave)

        val result = uploader.uploadSave(
            gameId = gameId,
            emulatorId = emulatorId,
            channelName = "manual",
            uploadedCacheId = null
        )

        assertTrue("expected Success but got $result", result is SaveSyncResult.Success)
        coVerify(exactly = 1) { saveCacheDao.updateRommSaveId(10L, 999L) }
        coVerify(exactly = 0) { saveCacheManager.deleteCachedSave(any()) }
    }

    @Test
    fun `serverSave with null contentHash does not leak local hash into SaveSyncEntity write (coverage gap)`() = runTest {
        coEvery {
            saveSyncDao.getByGameEmulatorAndChannel(gameId, emulatorId, "manual", any())
        } returns SaveSyncEntity(
            id = 1L,
            gameId = gameId,
            rommId = rommId,
            emulatorId = emulatorId,
            channelName = "manual",
            localSavePath = preparedFile.absolutePath,
            syncStatus = SaveSyncEntity.STATUS_PENDING_UPLOAD,
            lastUploadedHash = null
        )
        every { saveArchiver.calculateContentHash(any()) } returns "local-hash"
        coEvery { saveCacheDao.getByGameAndHash(any(), any(), any()) } returns null
        coEvery {
            saveCacheDao.getAllByGameChannelAndHash(any(), any(), any(), any())
        } returns emptyList()

        val serverSave = RomMSave(
            id = 999L,
            romId = rommId,
            userId = 1L,
            emulator = emulatorId,
            fileName = "manual.srm",
            updatedAt = "2026-05-02T00:00:00Z",
            contentHash = null
        )
        coEvery {
            romMApi.uploadSaveWithDevice(any(), any(), any(), any(), any(), any(), any(), any<MultipartBody.Part>(), any())
        } returns Response.success(serverSave)

        val capturedEntities = mutableListOf<SaveSyncEntity>()
        coEvery { saveSyncDao.upsert(capture(capturedEntities)) } returns 1L

        val result = uploader.uploadSave(
            gameId = gameId,
            emulatorId = emulatorId,
            channelName = "manual",
            uploadedCacheId = null
        )

        assertTrue("expected Success but got $result", result is SaveSyncResult.Success)
        assertTrue("upsert must have been called", capturedEntities.isNotEmpty())
        val written = capturedEntities.last()
        assertEquals(
            "When server reports null contentHash, SaveSyncEntity.lastUploadedHash must stay null (no local-hash leak)",
            null,
            written.lastUploadedHash
        )
    }

    @Test
    fun `post-upload reconcile with multiple older rows in channel picks the first (pin current behavior)`() = runTest {
        val olderA = SaveCacheEntity(
            id = 10L,
            gameId = gameId,
            emulatorId = emulatorId,
            cachedAt = Instant.parse("2026-05-01T00:00:00Z"),
            saveSize = 256L,
            cachePath = "older-a/path",
            channelName = "manual",
            contentHash = "shared",
            rommSaveId = null,
        )
        val olderB = SaveCacheEntity(
            id = 11L,
            gameId = gameId,
            emulatorId = emulatorId,
            cachedAt = Instant.parse("2026-05-01T12:00:00Z"),
            saveSize = 256L,
            cachePath = "older-b/path",
            channelName = "manual",
            contentHash = "shared",
            rommSaveId = null,
        )
        val newlyUploaded = SaveCacheEntity(
            id = 20L,
            gameId = gameId,
            emulatorId = emulatorId,
            cachedAt = Instant.parse("2026-05-02T00:00:00Z"),
            saveSize = 256L,
            cachePath = "newer/path",
            channelName = "manual",
            contentHash = "shared",
            rommSaveId = null,
        )

        coEvery {
            saveSyncDao.getByGameEmulatorAndChannel(gameId, emulatorId, "manual", any())
        } returns SaveSyncEntity(
            id = 1L,
            gameId = gameId,
            rommId = rommId,
            emulatorId = emulatorId,
            channelName = "manual",
            localSavePath = preparedFile.absolutePath,
            syncStatus = SaveSyncEntity.STATUS_PENDING_UPLOAD,
            lastUploadedHash = null
        )
        every { saveArchiver.calculateContentHash(any()) } returns "shared"
        coEvery { saveCacheDao.getByGameAndHash(any(), any(), any()) } returns olderA
        coEvery {
            saveCacheDao.getAllByGameChannelAndHash(gameId, any(), "manual", "shared")
        } returns listOf(olderA, olderB, newlyUploaded)

        val serverSave = serverSaveOf(id = 999L, contentHash = "shared")
        coEvery {
            romMApi.uploadSaveWithDevice(any(), any(), any(), any(), any(), any(), any(), any<MultipartBody.Part>(), any())
        } returns Response.success(serverSave)

        val result = uploader.uploadSave(
            gameId = gameId,
            emulatorId = emulatorId,
            channelName = "manual",
            uploadedCacheId = 20L
        )

        assertTrue("expected Success but got $result", result is SaveSyncResult.Success)
        coVerify(exactly = 1) { saveCacheManager.deleteCachedSave(20L) }
        coVerify(exactly = 1) { saveCacheDao.updateRommSaveId(10L, 999L) }
        coVerify(exactly = 0) { saveCacheDao.updateRommSaveId(11L, any()) }
        coVerify(exactly = 0) { saveCacheDao.updateRommSaveId(20L, any()) }
    }

    @Test
    fun `hardcore upload with null channelName threads through without misbehavior (coverage gap)`() = runTest {
        coEvery {
            saveSyncDao.getByGameEmulatorAndChannel(gameId, emulatorId, SaveSyncApiClient.AUTOSAVE_SLOT_NAME, any())
        } returns SaveSyncEntity(
            id = 1L,
            gameId = gameId,
            rommId = rommId,
            emulatorId = emulatorId,
            channelName = null,
            localSavePath = preparedFile.absolutePath,
            syncStatus = SaveSyncEntity.STATUS_PENDING_UPLOAD,
            lastUploadedHash = null
        )
        every { saveArchiver.calculateContentHash(any()) } returns "hc-hash"
        coEvery { saveCacheDao.getByGameAndHash(any(), any(), any()) } returns null
        coEvery {
            saveCacheDao.getAllByGameChannelAndHash(gameId, any(), null, "hc-hash")
        } returns emptyList()

        val serverSave = serverSaveOf(id = 7L, contentHash = "hc-hash")
        coEvery {
            romMApi.uploadSaveWithDevice(any(), any(), any(), any(), any(), any(), any(), any<MultipartBody.Part>(), any())
        } returns Response.success(serverSave)

        val result = uploader.uploadSave(
            gameId = gameId,
            emulatorId = emulatorId,
            channelName = null,
            isHardcore = true,
            uploadedCacheId = null
        )

        assertTrue("expected Success but got $result", result is SaveSyncResult.Success)
        coVerify(exactly = 1) {
            saveCacheDao.getAllByGameChannelAndHash(gameId, any(), null, "hc-hash")
        }
    }

    private fun serverSaveOf(id: Long, contentHash: String): RomMSave = RomMSave(
        id = id,
        romId = rommId,
        userId = 1L,
        emulator = emulatorId,
        fileName = "manual.srm",
        updatedAt = "2026-05-02T00:00:00Z",
        contentHash = contentHash
    )

    private fun serverHolds(bytes: ByteArray): retrofit2.Response<okhttp3.ResponseBody> =
        retrofit2.Response.success(okhttp3.ResponseBody.create(null, bytes))

    private val missing: retrofit2.Response<okhttp3.ResponseBody>
        get() = retrofit2.Response.error(404, okhttp3.ResponseBody.create(null, """{"detail":"Save file not found on disk"}"""))

    private fun serverSave(id: Long, hash: String) = com.nendo.argosy.data.remote.romm.RomMSave(
        id = id, romId = rommId, userId = 1L, fileName = "smw.srm", updatedAt = "2026-12-16T10:00:00Z",
        slot = "autosave", contentHash = hash, originDeviceId = deviceId
    )

    private fun pendingUpload() {
        coEvery {
            saveSyncDao.getByGameEmulatorAndChannel(gameId, emulatorId, SaveSyncApiClient.AUTOSAVE_SLOT_NAME, any())
        } returns SaveSyncEntity(
            id = 11L, gameId = gameId, rommId = rommId, emulatorId = emulatorId, channelName = null,
            localSavePath = preparedFile.absolutePath, syncStatus = SaveSyncEntity.STATUS_PENDING_UPLOAD
        )
        every { saveArchiver.calculateContentHash(any()) } returns "new"
        every { apiClient.getCapabilities() } returns mockk(relaxed = true) { every { trustsServerHash } returns true }
        coEvery {
            romMApi.uploadSaveWithDevice(any(), any(), any(), any(), any(), any(), any(), any<MultipartBody.Part>(), any())
        } returns retrofit2.Response.success(serverSave(70L, "new"))
    }

    @Test
    fun `an accepted upload whose file the server lacks is not a backup`() = runTest {
        pendingUpload()
        coEvery { romMApi.downloadSaveContentWithDevice(70L, any(), any()) } returns missing

        val result = uploader.uploadSave(gameId, emulatorId, channelName = null)

        assertTrue("expected Error but got $result", result is SaveSyncResult.Error)
        coVerify(exactly = 0) { saveSyncDao.upsert(match { it.syncStatus == SaveSyncEntity.STATUS_SYNCED }) }
    }

    @Test
    fun `a matching checksum without its file is uploaded again`() = runTest {
        pendingUpload()
        every { conflictDetector.pickLatestServerSave(any(), any(), any(), any()) } returns serverSave(60L, "new")
        coEvery { romMApi.downloadSaveContentWithDevice(60L, any(), any()) } returns missing

        val result = uploader.uploadSave(gameId, emulatorId, channelName = null)

        assertEquals(70L, (result as SaveSyncResult.Success).rommSaveId)
        coVerify(exactly = 1) {
            romMApi.uploadSaveWithDevice(any(), any(), any(), true, any(), any(), any(), any<MultipartBody.Part>(), any())
        }
    }

    @Test
    fun `the server is never asked to prune by itself`() = runTest {
        pendingUpload()

        uploader.uploadSave(gameId, emulatorId, channelName = null)

        coVerify(exactly = 1) {
            romMApi.uploadSaveWithDevice(any(), any(), any(), any(), any(), false, null, any<MultipartBody.Part>(), any())
        }
    }

    private fun openChoice() {
        pendingUpload()
        uploader.asksBeforeReplacing = true
        coEvery { saveSyncDao.getByGameEmulatorAndChannel(gameId, emulatorId, any(), any()) } returns SaveSyncEntity(
            id = 11L, gameId = gameId, rommId = rommId, emulatorId = emulatorId, channelName = "autosave",
            rommSaveId = 60L, localSavePath = preparedFile.absolutePath, syncStatus = SaveSyncEntity.STATUS_CONFLICT
        )
    }

    @Test
    fun `a save with an open choice is not uploaded`() = runTest {
        openChoice()

        uploader.uploadSave(gameId, emulatorId, channelName = null)
        uploader.uploadCacheEntry(gameId, rommId, emulatorId, "autosave", preparedFile, "new")

        coVerify(exactly = 0) {
            romMApi.uploadSaveWithDevice(any(), any(), any(), any(), any(), any(), any(), any<MultipartBody.Part>(), any())
        }
    }

    @Test
    fun `the player's own answer uploads it`() = runTest {
        openChoice()

        val result = uploader.uploadSave(gameId, emulatorId, channelName = null, forceOverwrite = true)

        assertEquals(70L, (result as SaveSyncResult.Success).rommSaveId)
    }

    @Test
    fun `a later upload still replaces the server save the player turned down`() = runTest {
        pendingUpload()
        uploader.asksBeforeReplacing = true
        coEvery { syncPreferences.isServerSaveDeclined(gameId, 60L) } returns true
        coEvery { apiClient.checkSavesForGame(any(), any()) } returns listOf(serverSave(60L, "other"))
        coEvery {
            romMApi.uploadSaveWithDevice(any(), any(), any(), false, any(), any(), any(), any<MultipartBody.Part>(), any())
        } returns retrofit2.Response.error(409, okhttp3.ResponseBody.create(null, "{}"))

        val result = uploader.uploadCacheEntry(gameId, rommId, emulatorId, "autosave", preparedFile, "new")

        assertEquals(70L, (result as SaveSyncResult.Success).rommSaveId)
    }

    @Test
    fun `a server save the player never saw still stops the upload`() = runTest {
        pendingUpload()
        uploader.asksBeforeReplacing = true
        coEvery { syncPreferences.isServerSaveDeclined(gameId, 60L) } returns true
        coEvery { apiClient.checkSavesForGame(any(), any()) } returns listOf(serverSave(61L, "other"))
        coEvery {
            romMApi.uploadSaveWithDevice(any(), any(), any(), false, any(), any(), any(), any<MultipartBody.Part>(), any())
        } returns retrofit2.Response.error(409, okhttp3.ResponseBody.create(null, "{}"))

        val result = uploader.uploadCacheEntry(gameId, rommId, emulatorId, "autosave", preparedFile, "new")

        assertEquals(61L, (result as SaveSyncResult.Conflict).serverSaveId)
    }

    @Test
    fun `a save uploaded straight from disk becomes the recorded active version`() = runTest {
        pendingUpload()
        uploader.asksBeforeReplacing = true
        coEvery { saveCacheDao.getAllByGameAndHash(any(), any(), any()) } returns emptyList()
        coEvery { saveCacheDao.getActive(any(), any()) } returns null
        coEvery {
            saveCacheManager.cacheCurrentSave(gameId, emulatorId, preparedFile.absolutePath, "autosave", any(), any(), any(), any(), any(), any(), any(), any(), any())
        } returns SaveCacheManager.CacheResult.Created(timestamp = 0L, cacheId = 44L)

        uploader.uploadSave(gameId, emulatorId, channelName = null)

        coVerify { saveCacheDao.setActiveRow(gameId, any(), 44L) }
        coVerify { saveCacheDao.updateServerCurrentAtSync(44L, true) }
    }

    @Test
    fun `a save in another core's folder is neither uploaded nor replaced unasked`() = runTest {
        pendingUpload()
        uploader.asksBeforeReplacing = true
        val old = File(tempDir, "old/smw.srm").apply { parentFile?.mkdirs(); writeText("good") }
        coEvery { saveSyncDao.getByGameEmulatorAndChannel(gameId, any(), any(), any()) } returns SaveSyncEntity(
            id = 11L, gameId = gameId, rommId = rommId, emulatorId = "retroarch", channelName = "autosave",
            rommSaveId = 60L, localSavePath = old.path, syncStatus = SaveSyncEntity.STATUS_SYNCED
        )
        coEvery { savePathResolver.isOutsideCoreFolder(old.path, any(), any(), any(), any()) } returns true
        coEvery { savePathResolver.discoverSavePath(any(), any(), any(), any(), any(), any(), any(), any()) } returns preparedFile.path
        coEvery { saveCacheManager.calculateLocalSaveHash(old.path, any(), any()) } returns "good"
        coEvery { saveCacheManager.calculateLocalSaveHash(preparedFile.path, any(), any()) } returns "blank"
        coEvery { saveCacheDao.getActive(any(), any()) } returns null

        assertEquals(SaveSyncResult.NoSaveFound, uploader.uploadSave(gameId, "retroarch", channelName = null))

        coVerify { saveSyncDao.upsert(match { it.syncStatus == SaveSyncEntity.STATUS_CONFLICT && it.localSavePath == preparedFile.path }) }
        coVerify(exactly = 0) {
            romMApi.uploadSaveWithDevice(any(), any(), any(), any(), any(), any(), any(), any<MultipartBody.Part>(), any())
        }
    }

    @Test
    fun `the chosen file is uploaded even when it is outside the core's folder`() = runTest {
        pendingUpload()
        uploader.asksBeforeReplacing = true
        val written = File(tempDir, "elsewhere/smw.srm").apply { parentFile?.mkdirs(); writeText("played on") }
        coEvery { savePathResolver.isOutsideCoreFolder(any(), any(), any(), any(), any()) } returns true
        coEvery { savePathResolver.discoverSavePath(any(), any(), any(), any(), any(), any(), any(), any()) } returns preparedFile.path

        uploader.uploadSave(gameId, emulatorId, channelName = null, forceOverwrite = true, savePath = written.path)

        coVerify(exactly = 1) { platformHandler.prepareForUpload(written.path, any()) }
        coVerify(exactly = 0) { platformHandler.prepareForUpload(preparedFile.path, any()) }
    }

    @Test
    fun `a chosen file that is gone uploads nothing in its stead`() = runTest {
        pendingUpload()

        val result = uploader.uploadSave(gameId, emulatorId, channelName = null, forceOverwrite = true, savePath = "/gone/smw.srm")

        assertEquals(SaveSyncResult.NoSaveFound, result)
        coVerify(exactly = 0) { platformHandler.prepareForUpload(any(), any()) }
    }
}
