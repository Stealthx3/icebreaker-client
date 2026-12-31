package com.nendo.argosy.data.repository

import com.nendo.argosy.data.sync.movedAndDiffers
import com.nendo.argosy.platform.PlatformContext as Context
import com.nendo.argosy.platform.getLaunchIntentForPackage
import com.nendo.argosy.platform.addFlags
import com.nendo.argosy.platform.externalCacheDir
import com.nendo.argosy.platform.dataDir
import com.nendo.argosy.platform.startActivity
import com.nendo.argosy.platform.getApplicationInfo
import com.nendo.argosy.platform.getApplicationLabel
import com.nendo.argosy.platform.applicationContext
import com.nendo.argosy.platform.packageName
import com.nendo.argosy.platform.getSystemService
import com.nendo.argosy.platform.getExternalFilesDir
import com.nendo.argosy.platform.packageManager
import com.nendo.argosy.platform.getPackageInfo
import com.nendo.argosy.platform.versionName
import com.nendo.argosy.platform.assets
import com.nendo.argosy.platform.contentResolver
import com.nendo.argosy.platform.getSharedPreferences
import com.nendo.argosy.platform.list
import com.nendo.argosy.platform.open
import com.nendo.argosy.platform.cacheDir
import com.nendo.argosy.platform.filesDir
import com.nendo.argosy.platform.getQuantityString
import com.nendo.argosy.platform.getString
import com.nendo.argosy.platform.resources
import com.nendo.argosy.data.emulator.EmulatorRegistry
import com.nendo.argosy.data.emulator.GameCubeHeaderParser
import com.nendo.argosy.data.emulator.EmulatorResolver
import com.nendo.argosy.data.emulator.SavePathConfig
import com.nendo.argosy.data.emulator.SavePathRegistry
import com.nendo.argosy.data.local.dao.GameDao
import com.nendo.argosy.data.local.dao.SaveCacheDao
import com.nendo.argosy.data.local.dao.SaveSyncDao
import com.nendo.argosy.data.local.entity.SaveSyncEntity
import com.nendo.argosy.data.preferences.SyncPreferencesRepository
import com.nendo.argosy.data.remote.romm.AccountApi
import com.nendo.argosy.data.remote.romm.RomMApi
import com.nendo.argosy.data.remote.romm.RomMDeleteSavesRequest
import com.nendo.argosy.data.remote.romm.RomMSave
import com.nendo.argosy.data.remote.romm.originDeviceName
import com.nendo.argosy.data.storage.FileAccessLayer
import com.nendo.argosy.data.sync.SaveArchiver
import com.nendo.argosy.data.sync.SavePathResolver
import com.nendo.argosy.data.sync.platform.SaveContext
import com.nendo.argosy.data.sync.platform.PlatformSaveHandlerRegistry
import com.nendo.argosy.data.sync.platform.SigilSaveHandler
import com.nendo.argosy.data.sync.platform.UnitSaveHandler
import com.nendo.argosy.data.titledb.TitleDbRepository
import com.nendo.argosy.util.Logger
import com.nendo.argosy.util.SaveDebugLogger
import com.nendo.argosy.di.ApplicationContext
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.MultipartBody
import okhttp3.RequestBody.Companion.asRequestBody
import java.io.File
import java.time.Instant
import javax.inject.Inject
import kotlinx.coroutines.CancellationException
import javax.inject.Singleton

@Singleton
class SaveUploader @Inject constructor(
    @ApplicationContext private val context: Context,
    private val saveSyncDao: SaveSyncDao,
    private val saveCacheDao: SaveCacheDao,
    private val emulatorResolver: EmulatorResolver,
    private val gameDao: GameDao,
    private val titleDbRepository: TitleDbRepository,
    private val saveArchiver: SaveArchiver,
    private val savePathResolver: SavePathResolver,
    private val fal: FileAccessLayer,
    private val saveHandlerRegistry: PlatformSaveHandlerRegistry,
    private val apiClient: dagger.Lazy<SaveSyncApiClient>,
    private val conflictDetector: ConflictDetector,
    private val saveCacheManager: dagger.Lazy<SaveCacheManager>,
    private val syncPreferencesRepository: SyncPreferencesRepository,
    private val emulatorSaveConfigRepository: EmulatorSaveConfigRepository
) {

    suspend fun uploadSave(
        gameId: Long,
        emulatorId: String,
        channelName: String? = null,
        forceOverwrite: Boolean = false,
        isHardcore: Boolean = false,
        uploadedCacheId: Long? = null,
        savePath: String? = null
    ): SaveSyncResult = withContext(Dispatchers.IO) {
        com.nendo.argosy.data.sync.SaveFolderGate.await()
        Logger.debug(TAG, "[SaveSync] UPLOAD gameId=$gameId emulator=$emulatorId channel=$channelName | Starting upload")
        val client = apiClient.get()
        val api = client.getApi()
        if (api == null) {
            Logger.debug(TAG, "[SaveSync] UPLOAD gameId=$gameId | No API connection")
            return@withContext SaveSyncResult.NotConfigured
        }
        val deviceId = client.getDeviceId()

        val game = gameDao.getById(gameId)
        if (game == null) {
            Logger.warn(TAG, "[SaveSync] UPLOAD gameId=$gameId | Game not found in database")
            return@withContext SaveSyncResult.Error("Game not found")
        }
        val rommId = game.rommId
        if (rommId == null) {
            Logger.debug(TAG, "[SaveSync] UPLOAD gameId=$gameId | No rommId, game not synced with RomM")
            return@withContext SaveSyncResult.NotConfigured
        }

        val resolvedEmulatorId = if (emulatorId.isBlank() || emulatorId == "default") {
            client.resolveEmulatorForGame(game) ?: run {
                Logger.warn(TAG, "[SaveSync] UPLOAD gameId=$gameId | Cannot resolve emulator from config")
                return@withContext SaveSyncResult.Error("Cannot determine emulator")
            }
        } else {
            emulatorId
        }
        if (savePathResolver.holdsBackSync(game, resolvedEmulatorId)) {
            Logger.warn(TAG, "[SaveSync] UPLOAD gameId=$gameId | The GameCube card waits for the player, uploading nothing")
            return@withContext SaveSyncResult.NotConfigured
        }
        if (resolvedEmulatorId != emulatorId) {
            Logger.debug(TAG, "[SaveSync] UPLOAD gameId=$gameId | Canonical emulator=$resolvedEmulatorId (original=$emulatorId)")
        }

        val ownerUserId = syncPreferencesRepository.getRommUserId()
        val syncEntity = saveSyncDao.getByGameEmulatorAndChannel(
            gameId, resolvedEmulatorId, SaveSyncApiClient.syncKeyOf(channelName), ownerUserId
        )

        if (!forceOverwrite && awaitsChoice(syncEntity)) {
            Logger.info(TAG, "[SaveSync] UPLOAD gameId=$gameId | The player has yet to choose between two saves, uploading nothing")
            return@withContext SaveSyncResult.NoSaveFound
        }

        val emulatorPackage = emulatorResolver.getEmulatorPackageForGame(gameId, game.platformId, game.platformSlug)
        val preferredCore = client.resolveCoreForGame(game, resolvedEmulatorId)
        val serverEmulator = EmulatorRegistry.toServerEmulator(resolvedEmulatorId, preferredCore)

        if (savePath != null && !fal.exists(savePath)) {
            Logger.warn(TAG, "[SaveSync] UPLOAD gameId=$gameId | The chosen save is gone | path=$savePath")
            return@withContext SaveSyncResult.NoSaveFound
        }
        val cachedPath = savePath ?: syncEntity?.localSavePath?.takeIf { path ->
            saveHandlerRegistry.isValidCachedSavePath(game.platformSlug, path) && fal.exists(path)
        }?.takeUnless { path ->
            asksBeforeReplacing && savePathResolver.isOutsideCoreFolder(path, game, resolvedEmulatorId, preferredCore, emulatorPackage)
        }
        if (syncEntity?.localSavePath != null && cachedPath == null) {
            Logger.debug(TAG, "[SaveSync] UPLOAD gameId=$gameId | Cached path no longer valid on disk, re-discovering | stalePath=${syncEntity.localSavePath}")
        }
        var localPath = cachedPath
            ?: savePathResolver.discoverSavePath(
                emulatorId = resolvedEmulatorId,
                gameTitle = game.title,
                platformSlug = game.platformSlug,
                romPath = game.localPath,
                cachedSaveId = game.saveId ?: game.titleId,
                coreName = preferredCore,
                emulatorPackage = emulatorPackage,
                gameId = gameId
            )

        if (localPath == null && (game.titleId != null || titleDbRepository.getCachedCandidates(gameId).isNotEmpty())) {
            Logger.debug(TAG, "[SaveSync] UPLOAD gameId=$gameId | Clearing stale titleId cache and retrying")
            titleDbRepository.clearTitleIdCache(gameId)
            localPath = savePathResolver.discoverSavePath(
                emulatorId = resolvedEmulatorId,
                gameTitle = game.title,
                platformSlug = game.platformSlug,
                romPath = game.localPath,
                cachedSaveId = null,
                coreName = preferredCore,
                emulatorPackage = emulatorPackage,
                gameId = gameId
            )
        }

        if (localPath == null) {
            Logger.debug(TAG, "[SaveSync] UPLOAD gameId=$gameId | Could not discover save path | emulator=$emulatorId, platform=${game.platformSlug}")
            return@withContext SaveSyncResult.NoSaveFound
        }

        if (!fal.exists(localPath)) {
            Logger.debug(TAG, "[SaveSync] UPLOAD gameId=$gameId | Save file does not exist | path=$localPath")
            return@withContext SaveSyncResult.NoSaveFound
        }

        if (asksBeforeReplacing && !forceOverwrite && savePath == null && syncEntity != null &&
            saveCacheManager.get().movedAndDiffers(syncEntity, localPath, saveCacheDao.getActive(gameId, ownerUserId)?.contentHash)
        ) {
            Logger.warn(TAG, "[SaveSync] UPLOAD gameId=$gameId | Another save for this game is in ${syncEntity.localSavePath}, asking before uploading $localPath")
            saveSyncDao.upsert(syncEntity.copy(localSavePath = localPath, syncStatus = SaveSyncEntity.STATUS_CONFLICT))
            return@withContext SaveSyncResult.NoSaveFound
        }

        val config = SavePathRegistry.getConfigForPlatform(resolvedEmulatorId, game.platformSlug)
        val isDirectory = fal.isDirectory(localPath)
        val isFolderBased = config?.usesFolderBasedSaves == true && isDirectory
        val isGciBundle = config?.usesGciFormat == true

        val handler = saveHandlerRegistry.sigil.takeIf { it.route(gameId, resolvedEmulatorId) != null }
            ?: client.getHandler(config, game.platformSlug, resolvedEmulatorId)
        val saveContext = SaveContext(
            config = config ?: SavePathConfig(
                emulatorId = resolvedEmulatorId,
                defaultPaths = emptyList(),
                saveExtensions = listOf("sav", "srm")
            ),
            romPath = game.localPath,
            saveId = game.saveId ?: game.titleId,
            emulatorPackage = emulatorPackage,
            gameId = gameId,
            gameTitle = game.title,
            platformSlug = game.platformSlug,
            emulatorId = resolvedEmulatorId,
            localSavePath = localPath,
            coreName = preferredCore,
            basePathOverride = config?.emulatorId?.let {
                emulatorSaveConfigRepository.resolveEffectiveSavePath(it, game.platformSlug)
            }?.takeIf { it.isNotBlank() }
        )

        val unitPaths = handler.sourcePathsFor(localPath, saveContext) + localPath
        fal.prepareSaveAccess(*unitPaths.toTypedArray())
        val localModified = if (isDirectory) {
            Instant.ofEpochMilli(unitPaths.maxOf { savePathResolver.findNewestFileTime(it) })
        } else {
            Instant.ofEpochMilli(unitPaths.maxOf { fal.lastModified(it) })
        }
        Logger.debug(TAG, "[SaveSync] UPLOAD gameId=$gameId | Local modified time | localModified=$localModified")

        val prepared = handler.prepareForUpload(localPath, saveContext)
        if (prepared == null) {
            Logger.debug(TAG, "[SaveSync] UPLOAD gameId=$gameId | Handler returned no prepared save")
            return@withContext SaveSyncResult.NoSaveFound
        }

        val fileToUpload = prepared.file
        Logger.debug(TAG, "[SaveSync] UPLOAD gameId=$gameId | Save prepared | file=${fileToUpload.absolutePath}, size=${fileToUpload.length()}bytes, isTemporary=${prepared.isTemporary}")

        if (fileToUpload.length() <= SaveSyncApiClient.MIN_VALID_SAVE_SIZE_BYTES) {
            Logger.warn(TAG, "[SaveSync] UPLOAD gameId=$gameId | Rejecting empty save | size=${fileToUpload.length()}bytes, minRequired=${SaveSyncApiClient.MIN_VALID_SAVE_SIZE_BYTES}")
            if (prepared.isTemporary) fileToUpload.delete()
            return@withContext SaveSyncResult.NoSaveFound
        }

        var tempTrailerFile: File? = null

        try {
            val uploadFile = if (isHardcore) {
                if (prepared.isTemporary) {
                    saveArchiver.appendHardcoreTrailer(fileToUpload)
                    Logger.debug(TAG, "[SaveSync] UPLOAD gameId=$gameId | Appended hardcore trailer to prepared file")
                    fileToUpload
                } else {
                    tempTrailerFile = File(context.cacheDir, "upload_${fileToUpload.name}")
                    fileToUpload.copyTo(tempTrailerFile, overwrite = true)
                    saveArchiver.appendHardcoreTrailer(tempTrailerFile)
                    Logger.debug(TAG, "[SaveSync] UPLOAD gameId=$gameId | Appended hardcore trailer to copy")
                    tempTrailerFile
                }
            } else {
                fileToUpload
            }

            val contentHash = saveArchiver.calculateContentHash(uploadFile)

            run {
                val matchingCache = saveCacheDao.getByGameAndHash(gameId, ownerUserId, contentHash)
                SaveDebugLogger.logUploadHash(
                    gameId = gameId,
                    channel = channelName,
                    sourcePath = localPath,
                    diskHash = contentHash,
                    expectedCacheId = matchingCache?.id,
                    expectedCacheHash = matchingCache?.contentHash
                )
            }

            val identityMappedHash = if (handler is UnitSaveHandler && syncEntity?.localContentHash != null) {
                saveCacheManager.get().calculateLocalSaveHash(localPath, gameId, resolvedEmulatorId)
            } else null
            val unchangedByIdentity = identityMappedHash != null && identityMappedHash == syncEntity?.localContentHash

            if (!forceOverwrite && (syncEntity?.localContentHash == contentHash || unchangedByIdentity)) {
                Logger.debug(TAG, "[SaveSync] UPLOAD gameId=$gameId | Skipped - content unchanged (hash=$contentHash, byIdentity=$unchangedByIdentity)")
                if (prepared.isTemporary) fileToUpload.delete()
                tempTrailerFile?.delete()
                syncEntity.rommSaveId?.let { knownId ->
                    val cache = saveCacheDao.getAllByGameChannelAndHash(gameId, ownerUserId, channelName, contentHash).firstOrNull()
                        ?: saveCacheDao.getActive(gameId, ownerUserId)
                            ?.takeIf { SaveSyncApiClient.syncKeyOf(it.channelName) == SaveSyncApiClient.syncKeyOf(channelName) && it.rommSaveId == null }
                    if (cache != null && cache.rommSaveId != knownId) {
                        saveCacheDao.updateRommSaveId(cache.id, knownId)
                        Logger.debug(TAG, "[SaveSync] UPLOAD gameId=$gameId | Self-healed orphan cache row | cacheId=${cache.id}, rommSaveId=$knownId")
                    }
                }
                val localMtime = localPath?.let { File(it).takeIf { f -> f.exists() }?.lastModified()?.let(Instant::ofEpochMilli) }
                recordUnlessAsked(
                    syncEntity,
                    syncEntity.copy(
                        localUpdatedAt = localMtime ?: syncEntity.localUpdatedAt,
                        lastSyncedAt = Instant.now(),
                        localContentHash = if (unchangedByIdentity) syncEntity.localContentHash else contentHash
                    )
                )
                prepared.sigilState?.let { saveHandlerRegistry.sigil.commit(it) }
                return@withContext SaveSyncResult.Success(noOp = true)
            }

            val romFile = game.localPath?.let { File(it) }
            val romBaseName = romFile?.nameWithoutExtension
            val latestSlotName = romBaseName ?: SaveSyncApiClient.DEFAULT_SAVE_NAME

            val isUnitBundle = prepared.isTemporary && !isDirectory && !isGciBundle &&
                saveArchiver.isZipArchive(fileToUpload)
            val isGciArchive = isGciBundle && saveArchiver.isZipArchive(fileToUpload)
            val uploadFileName = SaveSyncApiClient.computeUploadFileName(
                localSavePath = when {
                    handler is SigilSaveHandler -> fileToUpload.path
                    isUnitBundle || isGciArchive -> null
                    else -> localPath
                },
                channelName = channelName,
                romBaseName = romBaseName
            )

            val serverSaves = client.checkSavesForGame(gameId, rommId)
            Logger.debug(TAG, "[SaveSync] UPLOAD gameId=$gameId | Server saves found | count=${serverSaves.size}, files=${serverSaves.map { it.fileName }}")

            val latestServerSave = conflictDetector.pickLatestServerSave(serverSaves, channelName, romBaseName, isGciBundle)

            val headHash = latestServerSave?.contentHash?.takeIf { client.getCapabilities().trustsServerHash }
            val serverHoldsThis = latestServerSave != null && headHash == contentHash &&
                StoredSaveCheck.isStored(api, latestServerSave.id, deviceId, uploadFile)
            val replacesMissingFile = latestServerSave != null && headHash == contentHash && !serverHoldsThis
            if (replacesMissingFile) {
                Logger.warn(TAG, "[SaveSync] UPLOAD gameId=$gameId | Server save id=${latestServerSave?.id} has no file, sending it again")
            }
            val overwrites = forceOverwrite || replacesMissingFile || wasDeclined(gameId, latestServerSave?.id)
            if (!forceOverwrite && latestServerSave != null && serverHoldsThis && syncEntity != null) {
                Logger.debug(TAG, "[SaveSync] UPLOAD gameId=$gameId | Skipped - bytes match the server's current save id=${latestServerSave.id}")
                recordUnlessAsked(
                    syncEntity,
                    syncEntity.copy(
                        rommSaveId = latestServerSave.id,
                        serverUpdatedAt = SaveSyncApiClient.parseTimestamp(latestServerSave.updatedAt),
                        lastSyncedAt = Instant.now(),
                        lastUploadedHash = headHash,
                        localContentHash = contentHash,
                        syncStatus = SaveSyncEntity.STATUS_SYNCED
                    )
                )
                prepared.sigilState?.let { saveHandlerRegistry.sigil.commit(it) }
                return@withContext SaveSyncResult.Success(rommSaveId = latestServerSave.id, noOp = true)
            }

            val conflictDecision = conflictDetector.detectUploadConflict(
                gameId = gameId,
                channelName = channelName,
                forceOverwrite = overwrites,
                currentDeviceId = deviceId,
                latestServerSave = latestServerSave,
                localModified = localModified
            )
            if (conflictDecision != null && conflictDecision.isConflict) {
                return@withContext SaveSyncResult.Conflict(
                    gameId = gameId,
                    localTimestamp = conflictDecision.localTimestamp,
                    serverTimestamp = conflictDecision.serverTimestamp,
                    serverDeviceName = conflictDecision.serverDeviceName,
                    serverSaveId = latestServerSave?.id,
                    localContentHash = contentHash,
                    serverContentHash = latestServerSave?.contentHash
                )
            }

            val uploadStartTime = System.currentTimeMillis()
            Logger.debug(TAG, "[SaveSync] UPLOAD gameId=$gameId | HTTP request | fileName=$uploadFileName, size=${uploadFile.length()}bytes, serverSavesCount=${serverSaves.size}")

            SaveDebugLogger.logSyncUploadStarted(
                gameId = gameId,
                gameName = game.title,
                channel = channelName,
                sizeBytes = uploadFile.length(),
                contentHash = contentHash
            )

            val requestBody = uploadFile.asRequestBody("application/octet-stream".toMediaType())
            val filePart = MultipartBody.Part.createFormData("saveFile", uploadFileName, requestBody)

            val slotForUpload = channelName ?: SaveSyncApiClient.AUTOSAVE_SLOT_NAME
            val isAutosaveSlot = SaveSyncApiClient.isAutosaveChannel(channelName)
            val response = if (deviceId != null) {
                api.uploadSaveWithDevice(rommId, serverEmulator, deviceId, overwrite = overwrites, slot = slotForUpload, saveFile = filePart)
            } else {
                api.uploadSave(rommId, serverEmulator, slot = slotForUpload, saveFile = filePart)
            }

            if (response.code() == 409) {
                val serverTime = latestServerSave?.let { SaveSyncApiClient.parseTimestamp(it.updatedAt) } ?: Instant.now()
                val conflictLocalTime = syncEntity?.lastSyncedAt ?: localModified
                Logger.debug(TAG, "[SaveSync] UPLOAD gameId=$gameId | Decision=CONFLICT | Server returned 409 (device out of sync)")
                return@withContext SaveSyncResult.Conflict(
                    gameId = gameId,
                    localTimestamp = conflictLocalTime,
                    serverTimestamp = serverTime,
                    serverDeviceName = conflictDetector.extractUploaderDeviceName(latestServerSave, deviceId),
                    serverSaveId = latestServerSave?.id,
                    localContentHash = contentHash,
                    serverContentHash = latestServerSave?.contentHash
                )
            }

            if (response.isSuccessful) {
                val serverSave = response.body()
                    ?: return@withContext SaveSyncResult.Error("Empty response from server")
                if (!StoredSaveCheck.isStored(api, serverSave.id, deviceId, uploadFile)) {
                    Logger.warn(TAG, "[SaveSync] UPLOAD gameId=$gameId | Server accepted save id=${serverSave.id} but holds no matching file")
                    return@withContext SaveSyncResult.Error("The server did not keep the save")
                }
                Logger.info(TAG, "[SaveSync] UPLOAD gameId=$gameId | Complete | serverSaveId=${serverSave.id}, fileName=$uploadFileName")
                val serverTimestamp = SaveSyncApiClient.parseTimestamp(serverSave.updatedAt)
                val currentDeviceSync = serverSave.deviceSyncs?.firstOrNull { it.isCurrent }
                recordUnlessAsked(
                    syncEntity,
                    SaveSyncEntity(
                        id = syncEntity?.id ?: 0,
                        gameId = gameId,
                        rommId = rommId,
                        emulatorId = resolvedEmulatorId,
                        channelName = SaveSyncApiClient.syncKeyOf(channelName),
                        rommSaveId = serverSave.id,
                        localSavePath = localPath,
                        localUpdatedAt = serverTimestamp,
                        serverUpdatedAt = serverTimestamp,
                        lastSyncedAt = Instant.now(),
                        syncStatus = SaveSyncEntity.STATUS_SYNCED,
                        lastUploadedHash = serverSave.contentHash?.takeIf { client.getCapabilities().trustsServerHash },
                        localContentHash = contentHash,
                        lastSyncDeviceId = serverSave.originDeviceId ?: currentDeviceSync?.deviceId ?: deviceId ?: syncEntity?.lastSyncDeviceId,
                        lastSyncDeviceName = serverSave.originDeviceName() ?: currentDeviceSync?.deviceName ?: syncEntity?.lastSyncDeviceName,
                        userSelectedRestorePoint = false,
                        ownerUserId = syncEntity?.ownerUserId ?: ownerUserId
                    )
                )

                prepared.sigilState?.let { saveHandlerRegistry.sigil.commit(it) }
                Logger.debug(TAG, "[SaveSync] UPLOAD gameId=$gameId | wrote lastUploadedHash=${serverSave.contentHash} (server-verified; localHash=$contentHash)")
                if (serverSave.contentHash != null && serverSave.contentHash != contentHash) {
                    Logger.warn(TAG, "[SaveSync] HASH-MISMATCH gameId=$gameId | localHash=$contentHash serverHash=${serverSave.contentHash} file=${uploadFile.name} size=${uploadFile.length()} - client zip-hash algorithm has drifted from server _compute_zip_hash")
                }

                val recordedId = if (asksBeforeReplacing && uploadedCacheId == null) {
                    recordUploadedDisk(gameId, ownerUserId, resolvedEmulatorId, channelName, localPath, contentHash)
                } else null
                reconcileCacheRowsAfterUpload(
                    gameId = gameId,
                    ownerUserId = ownerUserId,
                    channelName = channelName,
                    uploadedCacheId = uploadedCacheId ?: recordedId,
                    serverSave = serverSave
                )

                SaveDebugLogger.logSyncUploadCompleted(
                    gameId = gameId,
                    gameName = game.title,
                    channel = channelName,
                    serverId = serverSave.id,
                    durationMs = System.currentTimeMillis() - uploadStartTime
                )

                if (isAutosaveSlot) pruneSlot(api, gameId, rommId, slotForUpload, deviceId, ownerUserId, ownerApi = null)
                SaveSyncResult.Success(rommSaveId = serverSave.id, serverTimestamp = serverTimestamp)
            } else {
                val errorBody = response.errorBody()?.string()
                Logger.error(TAG, "[SaveSync] UPLOAD gameId=$gameId | HTTP failed | status=${response.code()}, body=$errorBody")

                SaveDebugLogger.logSyncUploadFailed(
                    gameId = gameId,
                    gameName = game.title,
                    channel = channelName,
                    error = "HTTP ${response.code()}: $errorBody"
                )

                if (response.code() == 404 && dropSyncStateIfRomIsGone(gameId, rommId, game.title, ownerUserId)) {
                    SaveSyncResult.NotConfigured
                } else {
                    SaveSyncResult.Error("Upload failed: ${response.code()}")
                }
            }
        } catch (e: Exception) {
            Logger.error(TAG, "[SaveSync] UPLOAD gameId=$gameId | Exception during upload", e)

            SaveDebugLogger.logSyncUploadFailed(
                gameId = gameId,
                gameName = game.title,
                channel = channelName,
                error = e.message ?: "Unknown exception"
            )

            SaveSyncResult.Error(e.message ?: "Upload failed")
        } finally {
            if (prepared.isTemporary) fileToUpload.delete()
            tempTrailerFile?.delete()
        }
    }

    /**
     * Uploads the bytes held by a cache row rather than whatever is on the live save path.
     *
     * [ownerApi], when set, is the client of the account that owns the cache row: a queued upload
     * belongs to the account that created it, and negotiation is evaluated against that account's
     * token and device row, so the live connection must not stand in for it.
     */
    suspend fun uploadCacheEntry(
        gameId: Long,
        rommId: Long,
        emulatorId: String,
        channelName: String,
        cacheFile: File,
        contentHash: String?,
        overwrite: Boolean = false,
        uploadedCacheId: Long? = null,
        ownerApi: AccountApi? = null
    ): SaveSyncResult = withContext(Dispatchers.IO) {
        com.nendo.argosy.data.sync.SaveFolderGate.await()
        Logger.debug(TAG, "[SaveSync] UPLOAD_CACHE gameId=$gameId channel=$channelName | Starting cache upload | file=${cacheFile.name}, size=${cacheFile.length()}, overwrite=$overwrite, owner=${ownerApi?.rommUserId}")
        val client = apiClient.get()
        val api = ownerApi?.api ?: client.getApi()
            ?: return@withContext SaveSyncResult.NotConfigured
        val deviceId = ownerApi?.deviceId ?: client.getDeviceId()
        val ownerUserId = ownerApi?.rommUserId ?: syncPreferencesRepository.getRommUserId()

        if (!cacheFile.exists() || cacheFile.length() <= SaveSyncApiClient.MIN_VALID_SAVE_SIZE_BYTES) {
            Logger.warn(TAG, "[SaveSync] UPLOAD_CACHE gameId=$gameId | Cache file missing or empty | exists=${cacheFile.exists()}, size=${cacheFile.length()}")
            uploadedCacheId?.let { saveCacheDao.clearRemoteSyncFlag(it) }
            return@withContext SaveSyncResult.NotConfigured
        }

        val game = gameDao.getById(gameId)
            ?: return@withContext SaveSyncResult.Error("Game not found")
        val resolvedEmulatorId = if (emulatorId == "default" || emulatorId.isBlank()) {
            client.resolveEmulatorForGame(game) ?: return@withContext SaveSyncResult.Error("Cannot determine emulator")
        } else {
            emulatorId
        }
        if (savePathResolver.holdsBackSync(game, resolvedEmulatorId) || com.nendo.argosy.data.sync.platform.holdsTwinnedSaves(cacheFile)) {
            Logger.warn(TAG, "[SaveSync] UPLOAD_CACHE gameId=$gameId | The GameCube card waits for the player, uploading nothing")
            return@withContext SaveSyncResult.NotConfigured
        }
        val trackedRow = saveSyncDao.getByGameEmulatorAndChannel(gameId, resolvedEmulatorId, SaveSyncApiClient.syncKeyOf(channelName), ownerUserId)
        if (!overwrite && awaitsChoice(trackedRow)) {
            Logger.info(TAG, "[SaveSync] UPLOAD_CACHE gameId=$gameId | The player has yet to choose between two saves, uploading nothing")
            return@withContext SaveSyncResult.NotConfigured
        }
        val serverEmulator = EmulatorRegistry.toServerEmulator(resolvedEmulatorId, client.resolveCoreForGame(game, resolvedEmulatorId))

        val config = SavePathRegistry.getConfigForPlatform(resolvedEmulatorId, game.platformSlug)
        val gciGame = config?.usesGciFormat == true &&
            !client.isSigilRoutedFor(gameId, config, game.platformSlug, resolvedEmulatorId)
        if (gciGame && !saveArchiver.isZipArchive(cacheFile) && GameCubeHeaderParser.parseGciHeader(cacheFile) == null) {
            Logger.warn(TAG, "[SaveSync] UPLOAD_CACHE gameId=$gameId | Cache file is not a GameCube memory card file, not uploading | file=${cacheFile.name}")
            uploadedCacheId?.let { saveCacheDao.clearRemoteSyncFlag(it) }
            return@withContext SaveSyncResult.NotConfigured
        }

        try {
            val ext = cacheFile.extension
            val uploadFileName = if (ext.isNotEmpty()) "$channelName.$ext" else channelName

            val requestBody = cacheFile.asRequestBody("application/octet-stream".toMediaType())
            val filePart = MultipartBody.Part.createFormData("saveFile", uploadFileName, requestBody)

            val response = if (deviceId != null) {
                api.uploadSaveWithDevice(
                    romId = rommId,
                    emulator = serverEmulator,
                    deviceId = deviceId,
                    overwrite = overwrite,
                    slot = channelName,
                    saveFile = filePart
                )
            } else {
                api.uploadSave(
                    romId = rommId,
                    emulator = serverEmulator,
                    slot = channelName,
                    saveFile = filePart
                )
            }

            if (response.code() == 409) {
                val conflictSaves = try { serverSavesFor(gameId, rommId, ownerApi) } catch (_: Exception) { emptyList() }
                val conflictSlotSave = conflictSaves
                    .filter { it.slot != null && SaveSyncApiClient.equalsNormalized(it.slot, channelName) }
                    .maxByOrNull { SaveSyncApiClient.parseTimestamp(it.updatedAt) }
                if (!overwrite && wasDeclined(gameId, conflictSlotSave?.id)) {
                    return@withContext uploadCacheEntry(
                        gameId, rommId, emulatorId, channelName, cacheFile, contentHash,
                        overwrite = true, uploadedCacheId = uploadedCacheId, ownerApi = ownerApi
                    )
                }
                val serverTime = conflictSlotSave?.let { SaveSyncApiClient.parseTimestamp(it.updatedAt) } ?: Instant.now()
                val conflictLocalTime = saveSyncDao.getByGameEmulatorAndChannel(gameId, emulatorId, SaveSyncApiClient.syncKeyOf(channelName), ownerUserId)?.lastSyncedAt
                    ?: Instant.ofEpochMilli(cacheFile.lastModified())
                Logger.debug(TAG, "[SaveSync] UPLOAD_CACHE gameId=$gameId | Server returned 409 (device out of sync for slot=$channelName) | preSyncTime=$conflictLocalTime, server=$serverTime")
                return@withContext SaveSyncResult.Conflict(
                    gameId = gameId,
                    localTimestamp = conflictLocalTime,
                    serverTimestamp = serverTime,
                    serverDeviceName = conflictDetector.extractUploaderDeviceName(conflictSlotSave, deviceId),
                    serverSaveId = conflictSlotSave?.id,
                    localContentHash = contentHash,
                    serverContentHash = conflictSlotSave?.contentHash
                )
            }

            if (response.isSuccessful) {
                val serverSave = response.body()
                    ?: return@withContext SaveSyncResult.Error("Empty response from server")
                if (!StoredSaveCheck.isStored(api, serverSave.id, deviceId, cacheFile)) {
                    Logger.warn(TAG, "[SaveSync] UPLOAD_CACHE gameId=$gameId | Server accepted save id=${serverSave.id} but holds no matching file")
                    return@withContext SaveSyncResult.Error("The server did not keep the save")
                }
                val serverTime = SaveSyncApiClient.parseTimestamp(serverSave.updatedAt)
                Logger.info(TAG, "[SaveSync] UPLOAD_CACHE gameId=$gameId | Complete | serverSaveId=${serverSave.id}, channel=$channelName, serverTime=$serverTime")
                reconcileCacheRowsAfterUpload(
                    gameId = gameId,
                    ownerUserId = ownerUserId,
                    channelName = channelName,
                    uploadedCacheId = uploadedCacheId,
                    serverSave = serverSave
                )
                com.nendo.argosy.data.sync.SaveSendGate.onQuestion(gameId) {
                    val row = saveSyncDao.getByGameEmulatorAndChannel(gameId, resolvedEmulatorId, SaveSyncApiClient.syncKeyOf(channelName), ownerUserId)
                    if (row == null || askedMeanwhile(trackedRow, row)) return@onQuestion
                    saveSyncDao.updateLocalContentHash(row.id, saveArchiver.calculateContentHash(cacheFile))
                    serverSave.contentHash?.takeIf { client.getCapabilities().trustsServerHash }?.let {
                        saveSyncDao.updateLastUploadedHash(row.id, it)
                    }
                    trackedRow?.takeIf { awaitsChoice(it) }?.let { saveSyncDao.upsert(it.copy(syncStatus = SaveSyncEntity.STATUS_SYNCED)) }
                }
                clearUserSelectedRestorePointIfSet(gameId, resolvedEmulatorId, channelName, ownerUserId)
                pruneSlot(api, gameId, rommId, channelName, deviceId, ownerUserId, ownerApi)
                SaveSyncResult.Success(rommSaveId = serverSave.id, serverTimestamp = serverTime)
            } else {
                val errorBody = response.errorBody()?.string()
                Logger.error(TAG, "[SaveSync] UPLOAD_CACHE gameId=$gameId | HTTP failed | status=${response.code()}, body=$errorBody")
                if (response.code() == 404 && dropSyncStateIfRomIsGone(gameId, rommId, game.title, ownerUserId)) {
                    SaveSyncResult.NotConfigured
                } else {
                    SaveSyncResult.Error("Upload failed: ${response.code()}")
                }
            }
        } catch (e: Exception) {
            Logger.error(TAG, "[SaveSync] UPLOAD_CACHE gameId=$gameId | Exception during upload", e)
            SaveSyncResult.Error(e.message ?: "Upload failed")
        }
    }

    /**
     * A 404 from an upload is ambiguous, so the rom is asked for directly before anything is
     * removed: only a rom the server also denies is treated as gone. Its sync rows and the
     * server half of its cached saves go with it, because they address a rom that will never
     * answer again and every retry is another failure the user has no way to clear. A
     * negative id is Argosy's own marker for a rom that left the library and needs no call.
     *
     * Returns whether the sync state was dropped. Cached save files are never removed; only
     * their link to the server is.
     */
    private suspend fun dropSyncStateIfRomIsGone(
        gameId: Long,
        rommId: Long,
        gameTitle: String,
        ownerUserId: Long?
    ): Boolean {
        val confirmedGone = rommId < 0 || apiClient.get().romIsMissing(rommId)
        if (!confirmedGone) {
            Logger.debug(TAG, "[SaveSync] UPLOAD gameId=$gameId | 404 but rom $rommId still exists, leaving sync state alone")
            return false
        }

        saveSyncDao.deleteByGameForOwner(gameId, ownerUserId)
        saveCacheDao.clearRemoteLinkage(gameId, ownerUserId)
        Logger.warn(
            TAG,
            "[SaveSync] UPLOAD gameId=$gameId | rom $rommId is gone from the server; dropped sync state for $gameTitle, kept its cached saves"
        )
        return true
    }

    private suspend fun serverSavesFor(gameId: Long, rommId: Long, ownerApi: AccountApi?): List<RomMSave> {
        val client = apiClient.get()
        return if (ownerApi != null) {
            client.checkSavesForGame(gameId, rommId, ownerApi)
        } else {
            client.checkSavesForGame(gameId, rommId)
        }
    }

    private suspend fun clearUserSelectedRestorePointIfSet(
        gameId: Long,
        emulatorId: String,
        channelName: String?,
        ownerUserId: Long?
    ) {
        val row = saveSyncDao.getByGameEmulatorAndChannel(
            gameId, emulatorId, SaveSyncApiClient.syncKeyOf(channelName), ownerUserId
        )
        if (row?.userSelectedRestorePoint == true) {
            saveSyncDao.clearUserSelectedRestorePoint(row.id)
        }
    }

    internal var asksBeforeReplacing = com.nendo.argosy.platform.PlatformFeatures.asksBeforeReplacingSaves

    private fun askedMeanwhile(before: SaveSyncEntity?, now: SaveSyncEntity?): Boolean =
        asksBeforeReplacing && now?.syncStatus == SaveSyncEntity.STATUS_CONFLICT &&
            (before?.syncStatus != SaveSyncEntity.STATUS_CONFLICT || before.rommSaveId != now.rommSaveId)

    private suspend fun recordUnlessAsked(before: SaveSyncEntity?, uploaded: SaveSyncEntity) =
        com.nendo.argosy.data.sync.SaveSendGate.onQuestion(uploaded.gameId) {
            val now = saveSyncDao.getByGameEmulatorAndChannel(uploaded.gameId, uploaded.emulatorId, SaveSyncApiClient.syncKeyOf(uploaded.channelName), uploaded.ownerUserId)
            if (askedMeanwhile(before, now)) {
                Logger.info(TAG, "[SaveSync] UPLOAD gameId=${uploaded.gameId} | A question about two saves opened during this upload and stays open")
            } else {
                saveSyncDao.upsert(uploaded)
            }
        }

    private suspend fun awaitsChoice(row: SaveSyncEntity?): Boolean =
        asksBeforeReplacing && row?.syncStatus == SaveSyncEntity.STATUS_CONFLICT &&
            !wasDeclined(row.gameId, row.rommSaveId)

    private suspend fun wasDeclined(gameId: Long, serverSaveId: Long?): Boolean =
        asksBeforeReplacing && serverSaveId != null && syncPreferencesRepository.isServerSaveDeclined(gameId, serverSaveId)

    private suspend fun pruneSlot(
        api: RomMApi,
        gameId: Long,
        rommId: Long,
        slot: String,
        deviceId: String?,
        ownerUserId: Long?,
        ownerApi: AccountApi?
    ) {
        try {
            val slotSaves = serverSavesFor(gameId, rommId, ownerApi)
                .filter { it.slot != null && SaveSyncApiClient.equalsNormalized(it.slot, slot) }
            if (slotSaves.size <= SaveSyncApiClient.AUTOCLEANUP_LIMIT) return
            val locked = saveCacheDao.getByGame(gameId)
                .filter { it.isLocked && (it.ownerUserId == null || it.ownerUserId == ownerUserId) }
                .mapNotNullTo(mutableSetOf()) { it.rommSaveId }
            val removable = ServerSaveRetention.removable(slotSaves, deviceId, SaveSyncApiClient.AUTOCLEANUP_LIMIT, locked)
            if (removable.isEmpty()) return
            val response = api.deleteSaves(RomMDeleteSavesRequest(removable))
            Logger.info(TAG, "[SaveSync] PRUNE gameId=$gameId slot=$slot | removed=$removable | status=${response.code()}")
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Logger.warn(TAG, "[SaveSync] PRUNE gameId=$gameId slot=$slot | skipped: ${e.message}")
        }
    }

    /**
     * A save uploaded straight from disk that no version records would look like one that never
     * reached the server. Returns the id of the version made for it, now the active one.
     */
    private suspend fun recordUploadedDisk(
        gameId: Long,
        ownerUserId: Long?,
        emulatorId: String,
        channelName: String?,
        localPath: String,
        contentHash: String
    ): Long? {
        if (saveCacheDao.getAllByGameAndHash(gameId, ownerUserId, contentHash).isNotEmpty()) return null
        val active = saveCacheDao.getActive(gameId, ownerUserId)
        val isActiveSlot = active == null || SaveSyncApiClient.syncKeyOf(active.channelName) == SaveSyncApiClient.syncKeyOf(channelName)
        val created = saveCacheManager.get().cacheCurrentSave(
            gameId = gameId,
            emulatorId = emulatorId,
            savePath = localPath,
            channelName = channelName ?: SaveSyncApiClient.AUTOSAVE_SLOT_NAME
        ) as? SaveCacheManager.CacheResult.Created ?: return null
        if (created.cacheId <= 0L) return null
        if (isActiveSlot) saveCacheDao.setActiveRow(gameId, ownerUserId, created.cacheId)
        return created.cacheId
    }

    private suspend fun reconcileCacheRowsAfterUpload(
        gameId: Long,
        ownerUserId: Long?,
        channelName: String?,
        uploadedCacheId: Long?,
        serverSave: RomMSave
    ) {
        uploadedCacheId?.let { saveCacheDao.updateServerCurrentAtSync(it, true) }
        val verifiedHash = serverSave.contentHash ?: return
        val serverTimestamp = SaveSyncApiClient.parseTimestamp(serverSave.updatedAt)
        val matches = saveCacheDao.getAllByGameChannelAndHash(gameId, ownerUserId, channelName, verifiedHash)
        val older = matches.firstOrNull {
            it.id != uploadedCacheId && saveCacheManager.get().isRestorable(it) && saveCacheManager.get().verifyCachedArchive(it.id)
        }
        if (uploadedCacheId != null && older != null) {
            saveCacheManager.get().deleteCachedSave(uploadedCacheId)
            if (older.rommSaveId != serverSave.id) {
                saveCacheDao.updateRommSaveId(older.id, serverSave.id)
            }
            saveCacheDao.markSynced(older.id, Instant.now())
            if (serverTimestamp != null && older.cachedAt != serverTimestamp) {
                saveCacheDao.updateCachedAt(older.id, serverTimestamp)
            }
            Logger.debug(TAG, "[SaveSync] UPLOAD gameId=$gameId | Discarded duplicate cache row | cacheId=$uploadedCacheId (existingCacheId=${older.id})")
            return
        }
        val keeper = matches.firstOrNull { uploadedCacheId != null && it.id == uploadedCacheId }
            ?: matches.firstOrNull()
            ?: uploadedCacheId?.let { saveCacheDao.getById(it) }
            ?: return
        saveCacheDao.updateServerCurrentAtSync(keeper.id, true)
        if (keeper.rommSaveId != serverSave.id) {
            saveCacheDao.updateRommSaveId(keeper.id, serverSave.id)
            Logger.debug(TAG, "[SaveSync] UPLOAD gameId=$gameId | Self-healed orphan cache row | cacheId=${keeper.id}, rommSaveId=${serverSave.id}")
        }
        if (serverSave.contentHash != null && keeper.contentHash != serverSave.contentHash) {
            saveCacheDao.updateContentHash(keeper.id, serverSave.contentHash)
            Logger.debug(TAG, "[SaveSync] UPLOAD gameId=$gameId | Adopted server hash on cache row | cacheId=${keeper.id}, serverHash=${serverSave.contentHash}")
        }
        if (serverTimestamp != null && keeper.cachedAt != serverTimestamp) {
            saveCacheDao.updateCachedAt(keeper.id, serverTimestamp)
            Logger.debug(TAG, "[SaveSync] UPLOAD gameId=$gameId | Aligned cache cachedAt to server updatedAt | cacheId=${keeper.id}, serverTimestamp=$serverTimestamp")
        }
    }

    companion object {
        private const val TAG = "SaveUploader"
    }
}
