package com.nendo.argosy.data.sync.platform

import com.nendo.argosy.data.emulator.GciSaveInfo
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
import com.nendo.argosy.data.emulator.GameCubeHeaderParser
import com.nendo.argosy.data.emulator.GameCubeGameInfo
import com.nendo.argosy.data.emulator.SavePathConfig
import com.nendo.argosy.data.emulator.SavePathRegistry
import com.nendo.argosy.data.storage.FileAccessLayer
import com.nendo.argosy.data.sync.SaveArchiver
import com.nendo.argosy.util.Logger
import com.nendo.argosy.di.ApplicationContext
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.apache.commons.compress.archivers.zip.ZipFile
import java.io.File
import javax.inject.Inject
import javax.inject.Singleton

@Singleton
class GciSaveHandler @Inject constructor(
    @ApplicationContext private val context: Context,
    private val fal: FileAccessLayer,
    private val saveArchiver: SaveArchiver,
    private val keptGciFiles: KeptGciFiles
) : PlatformSaveHandler {
    companion object {
        private const val TAG = "GciSaveHandler"

        fun isGciServerFileName(fileName: String): Boolean =
            fileName.endsWith(".gci", ignoreCase = true) || fileName.endsWith(".zip", ignoreCase = true)
    }

    internal var swapsWholeCard = com.nendo.argosy.platform.PlatformFeatures.asksBeforeReplacingSaves
    private val cardSwap by lazy { CardSwap(File(context.filesDir, "gci-swap")) }

    fun finishInterruptedSwap(): Boolean = !swapsWholeCard || cardSwap.finishInterrupted()

    /**
     * Puts [source] at [target], on desktop in one step that cannot leave a partial file.
     */
    fun replaceFile(source: File, target: String): Boolean {
        if (!swapsWholeCard) return fal.copyFile(source.absolutePath, target) && fal.commitSaveAccess(target)
        val file = File(target)
        return cardSwap.replace(file.parentFile, mapOf(file.name to source), emptySet())
    }

    override fun isValidCachedSavePath(path: String): Boolean =
        File(path).extension.let { it.isEmpty() || it.equals("gci", ignoreCase = true) }

    override suspend fun prepareForUpload(localPath: String, context: SaveContext): PreparedSave? =
        withContext(Dispatchers.IO) {
            if (GameCubeHeaderParser.parseGciHeader(fal.getTransformedFile(localPath)) == null) {
                Logger.warn(TAG, "prepareForUpload: not a GCI, refusing to upload it as a GameCube save | localPath=$localPath")
                return@withContext null
            }
            val gciPaths = unitMembers(localPath)
            if (gciPaths.isEmpty()) {
                Logger.debug(TAG, "prepareForUpload: No GCI files found | localPath=$localPath")
                return@withContext null
            }
            if (gciPaths.size == 1) {
                return@withContext PreparedSave(fal.getTransformedFile(gciPaths[0]), isTemporary = false, gciPaths)
            }

            val outputFile = File(this@GciSaveHandler.context.cacheDir, "gci_bundle_${System.currentTimeMillis()}.zip")
            if (!createBundle(gciPaths, outputFile)) {
                Logger.error(TAG, "prepareForUpload: Bundle creation failed")
                return@withContext null
            }

            PreparedSave(outputFile, isTemporary = true, gciPaths)
        }

    override suspend fun sourcePathsFor(localPath: String, context: SaveContext): List<String> =
        withContext(Dispatchers.IO) { unitMembers(localPath).ifEmpty { listOf(localPath) } }

    /**
     * The save unit [anyMemberPath] belongs to: every `.gci` in its card folder whose header
     * carries the same game code, one entry per GCI identity, ordered by file name.
     */
    fun unitMembers(anyMemberPath: String): List<String> {
        finishInterruptedSwap()
        if (!fal.exists(anyMemberPath)) return emptyList()
        val gameId = GameCubeHeaderParser.parseGciHeader(fal.getTransformedFile(anyMemberPath))?.gameId
            ?: return listOf(anyMemberPath)
        val cardDir = File(anyMemberPath).parent ?: return listOf(anyMemberPath)
        val seen = mutableSetOf<Triple<String, String, String>>()
        return fal.listFiles(cardDir).orEmpty()
            .filter { it.isFile && it.extension.equals("gci", ignoreCase = true) && !it.name.contains(".deleted") }
            .sortedBy { it.name }
            .mapNotNull { file ->
                val header = GameCubeHeaderParser.parseGciHeader(fal.getTransformedFile(file.path))
                    ?.takeIf { it.gameId.equals(gameId, ignoreCase = true) }
                    ?: return@mapNotNull null
                file.path.takeIf { seen.add(Triple(header.makerCode, header.gameId, header.internalFilename)) }
            }
            .ifEmpty { listOf(anyMemberPath) }
    }

    /**
     * Writes a GameCube unit archive into [cardDir]: the game's existing members are replaced by
     * exactly the archive's `.gci` entries, under their own names. Returns the written paths, or
     * an empty list when the archive holds no readable GCI or the files it replaces could not be kept.
     */
    suspend fun placeUnitArchive(zipFile: File, cardDir: String, gameId: Long, emulatorId: String): List<String> =
        withContext(Dispatchers.IO) {
            val staged = File(this@GciSaveHandler.context.cacheDir, "gci_unit_${System.currentTimeMillis()}")
            staged.mkdirs()
            try {
                val members = ZipFile(zipFile).use { zip ->
                    zip.entries.toList()
                        .filter { !it.isDirectory && it.name.endsWith(".gci", ignoreCase = true) }
                        .map { entry ->
                            File(staged, File(entry.name).name).also { out ->
                                zip.getInputStream(entry).use { input -> out.outputStream().use { input.copyTo(it) } }
                            }
                        }
                }
                val gameCode = members.firstNotNullOfOrNull { GameCubeHeaderParser.parseGciHeader(it)?.gameId }
                    ?: return@withContext emptyList()
                fal.mkdirs(cardDir)
                if (!finishInterruptedSwap()) return@withContext emptyList()
                val existing = fal.listFiles(cardDir).orEmpty()
                    .filter { it.isFile && it.extension.equals("gci", ignoreCase = true) }
                    .filter {
                        GameCubeHeaderParser.parseGciHeader(fal.getTransformedFile(it.path))?.gameId
                            .equals(gameCode, ignoreCase = true)
                    }
                    .map { it.path }
                if (!keepsSuperseded(gameId, emulatorId, existing, members.map { it.name })) return@withContext emptyList()
                if (swapsWholeCard) {
                    val names = members.map { it.name.lowercase() }.toSet()
                    val removed = existing.map { File(it).name }.filter { it.lowercase() !in names }.toSet()
                    val swapped = cardSwap.replace(File(cardDir), members.associateBy { it.name }, removed)
                    return@withContext if (swapped) members.map { "$cardDir/${it.name}" } else emptyList()
                }
                val placed = members.mapNotNull { member ->
                    val target = "$cardDir/${member.name}"
                    fal.prepareSaveAccess(target)
                    target.takeIf { fal.copyFile(member.absolutePath, target) && fal.commitSaveAccess(target) }
                }
                removeSupersededGcis(existing, placed, members.size)
                placed
            } finally {
                staged.deleteRecursively()
            }
        }

    override suspend fun extractDownload(tempFile: File, context: SaveContext): ExtractResult =
        withContext(Dispatchers.IO) {
            val romPath = context.romPath
            if (romPath == null) {
                return@withContext ExtractResult(false, null, "ROM path required for GCI extraction")
            }

            if (isZipBundle(tempFile)) {
                val paths = extractBundle(
                    tempFile, context.config, romPath, context.gameId, context.basePathOverride, context.emulatorId
                )
                if (paths.isEmpty()) {
                    return@withContext ExtractResult(false, null, "GCI bundle extraction failed")
                }
                ExtractResult(true, paths.first())
            } else {
                val path = extractSingleGci(
                    tempFile, romPath, context.config, context.basePathOverride
                ) { target -> keepTwins(context.gameId, context.emulatorId, target) }
                if (path == null) {
                    return@withContext ExtractResult(false, null, "Single GCI extraction failed")
                }
                ExtractResult(true, path)
            }
        }

    fun parseRomHeader(romPath: String): GameCubeGameInfo? {
        val romFile = fal.getTransformedFile(romPath)
        if (!romFile.exists()) {
            Logger.debug(TAG, "ROM file does not exist | path=$romPath")
            return null
        }
        return GameCubeHeaderParser.parseRomHeader(romFile)
    }

    fun discoverSavePath(
        config: SavePathConfig,
        romPath: String,
        basePathOverride: String? = null
    ): String? {
        val gameInfo = parseRomHeader(romPath)
        if (gameInfo == null) {
            Logger.debug(TAG, "Failed to parse ROM header | romPath=$romPath")
            return null
        }

        Logger.debug(TAG, "Parsed ROM | gameId=${gameInfo.gameId}, region=${gameInfo.region}, name=${gameInfo.gameName}")

        val resolvedPaths = if (basePathOverride != null) {
            listOf(basePathOverride)
        } else {
            SavePathRegistry.resolvePath(config, "ngc", context.filesDir.absolutePath)
        }
        Logger.debug(TAG, "Searching ${resolvedPaths.size} paths for GCI saves${if (basePathOverride != null) " (user override)" else ""}")

        for (basePath in resolvedPaths) {
            if (!fal.exists(basePath) || !fal.isDirectory(basePath)) {
                Logger.verbose(TAG) { "Save dir does not exist | path=$basePath" }
                continue
            }

            val gciFiles = findGciFilesInPath(basePath, gameInfo.gameId)
            if (gciFiles.isNotEmpty()) {
                val firstGci = gciFiles.first()
                Logger.debug(TAG, "Found ${gciFiles.size} GCI file(s), using: $firstGci")
                return firstGci
            }
        }

        Logger.debug(TAG, "No GCI saves found for gameId=${gameInfo.gameId}")
        return null
    }

    fun discoverAllSavePaths(
        config: SavePathConfig,
        romPath: String,
        basePathOverride: String? = null
    ): List<String> {
        val gameInfo = parseRomHeader(romPath)
        if (gameInfo == null) {
            Logger.debug(TAG, "Failed to parse ROM header | romPath=$romPath")
            return emptyList()
        }

        Logger.debug(TAG, "Parsed ROM | gameId=${gameInfo.gameId}, region=${gameInfo.region}")

        val resolvedPaths = if (basePathOverride != null) {
            listOf(basePathOverride)
        } else {
            SavePathRegistry.resolvePath(config, "ngc", context.filesDir.absolutePath)
        }

        val allGciFiles = mutableListOf<String>()
        for (basePath in resolvedPaths) {
            if (!fal.exists(basePath) || !fal.isDirectory(basePath)) continue
            allGciFiles.addAll(findGciFilesInPath(basePath, gameInfo.gameId))
        }

        Logger.debug(TAG, "Found ${allGciFiles.size} total GCI file(s) for gameId=${gameInfo.gameId}")
        return allGciFiles
    }

    suspend fun createBundle(
        gciPaths: List<String>,
        outputFile: File
    ): Boolean = withContext(Dispatchers.IO) {
        if (gciPaths.isEmpty()) {
            Logger.warn(TAG, "No GCI files to bundle")
            return@withContext false
        }

        try {
            Logger.debug(TAG, "Creating bundle with ${gciPaths.size} file(s)")
            val files = gciPaths.map { fal.getTransformedFile(it) }
            saveArchiver.zipFiles(files, outputFile)
            Logger.debug(TAG, "Bundle created | path=${outputFile.absolutePath}, size=${outputFile.length()}")
            true
        } catch (e: Exception) {
            Logger.error(TAG, "Failed to create bundle", e)
            false
        }
    }

    /**
     * [basePathOverride] is the folder the user pointed this emulator at, and it must be honoured
     * here as well as during discovery. Extracting to the packaged default while discovery reads
     * the override writes the save somewhere the next sync will not look, so the stale copy keeps
     * winning and the user is told the download succeeded.
     */
    suspend fun extractBundle(
        zipFile: File,
        config: SavePathConfig,
        romPath: String,
        gameId: Long,
        basePathOverride: String? = null,
        emulatorId: String = config.emulatorId
    ): List<String> = withContext(Dispatchers.IO) {
        val extractedPaths = mutableListOf<String>()

        val romInfo = parseRomHeader(romPath)
        if (romInfo == null) {
            Logger.error(TAG, "Failed to parse ROM header for extraction | romPath=$romPath")
            return@withContext emptyList()
        }

        val basePaths = basePathOverride?.let { listOf(it) }
            ?: SavePathRegistry.resolvePath(config, "ngc", context.filesDir.absolutePath)
        val baseDir = basePaths.firstOrNull { fal.exists(it) && fal.isDirectory(it) }
            ?: basePaths.firstOrNull()
            ?: run {
                Logger.error(TAG, "No valid base path for GCI extraction")
                return@withContext emptyList()
            }

        Logger.debug(TAG, "Extracting bundle | zipFile=${zipFile.name}, baseDir=$baseDir, region=${romInfo.region}, gameId=${romInfo.gameId}")

        try {
            val cardDir = File(GameCubeHeaderParser.buildGciPath(baseDir, romInfo.region, "x.gci")).parent
            if (swapsWholeCard && cardDir != null) return@withContext placeUnitArchive(zipFile, cardDir, gameId, emulatorId)
            val existingFiles = findGciFilesInPath(baseDir, romInfo.gameId)
                .filter { File(it).parent == cardDir }
            var entryCount = 0

            ZipFile(zipFile).use { zip ->
                val entries = zip.entries.toList().filter { !it.isDirectory && it.name.endsWith(".gci", ignoreCase = true) }
                entryCount = entries.size
                Logger.debug(TAG, "Found ${entries.size} GCI entries in bundle")
                if (!keepsSuperseded(gameId, emulatorId, existingFiles, entries.map { File(it.name).name })) {
                    return@withContext emptyList()
                }

                for (entry in entries) {
                    val entryName = File(entry.name).name
                    val tempGciFile = File(context.cacheDir, "temp_$entryName")
                    try {
                        zip.getInputStream(entry).use { input ->
                            tempGciFile.outputStream().use { output ->
                                input.copyTo(output)
                            }
                        }

                        val targetPath = GameCubeHeaderParser.buildGciPath(baseDir, romInfo.region, entryName)
                        val parentDir = File(targetPath).parent
                        if (parentDir != null) fal.mkdirs(parentDir)
                        fal.prepareSaveAccess(targetPath)

                        if (fal.copyFile(tempGciFile.absolutePath, targetPath) && fal.commitSaveAccess(targetPath)) {
                            extractedPaths.add(targetPath)
                            Logger.debug(TAG, "Extracted | entry=$entryName -> $targetPath")
                        } else {
                            Logger.error(TAG, "Failed to copy | entry=$entryName -> $targetPath")
                        }
                    } finally {
                        tempGciFile.delete()
                    }
                }
            }

            removeSupersededGcis(existingFiles, extractedPaths, entryCount)
            Logger.debug(TAG, "Extraction complete | extractedFiles=${extractedPaths.size}")
            extractedPaths
        } catch (e: Exception) {
            Logger.error(TAG, "Extraction failed", e)
            emptyList()
        }
    }

    suspend fun extractSingleGci(
        tempGciFile: File,
        romPath: String,
        config: SavePathConfig,
        basePathOverride: String? = null,
        mayReplace: suspend (String) -> Boolean
    ): String? = withContext(Dispatchers.IO) {
        val romInfo = parseRomHeader(romPath)
        if (romInfo == null) {
            Logger.error(TAG, "Failed to parse ROM header | romPath=$romPath")
            return@withContext null
        }

        val gciInfo = GameCubeHeaderParser.parseGciHeader(tempGciFile)
        if (gciInfo == null) {
            Logger.error(TAG, "Failed to parse GCI header")
            return@withContext null
        }

        if (!gciInfo.gameId.equals(romInfo.gameId, ignoreCase = true)) {
            Logger.error(
                TAG,
                "Refusing a gci that belongs to another game | archive=${gciInfo.gameId}, rom=${romInfo.gameId}"
            )
            return@withContext null
        }

        val gciFilename = GameCubeHeaderParser.buildGciFilename(
            gciInfo.makerCode,
            gciInfo.gameId,
            gciInfo.internalFilename
        )

        val basePaths = basePathOverride?.let { listOf(it) }
            ?: SavePathRegistry.resolvePath(config, "ngc", context.filesDir.absolutePath)
        val baseDir = basePaths.firstOrNull { fal.exists(it) && fal.isDirectory(it) }
            ?: basePaths.firstOrNull()
            ?: return@withContext null

        val ownPath = GameCubeHeaderParser.buildGciPath(baseDir, romInfo.region, gciFilename)
        val targetPath = existingCopyOf(gciInfo, baseDir, File(ownPath).parent) ?: ownPath
        if (!mayReplace(targetPath)) return@withContext null
        val parentDir = File(targetPath).parent
        if (parentDir != null) fal.mkdirs(parentDir)
        fal.prepareSaveAccess(targetPath)

        if (replaceFile(tempGciFile, targetPath)) {
            Logger.debug(TAG, "Extracted single GCI | $targetPath")
            targetPath
        } else {
            Logger.error(TAG, "Failed to copy single GCI | $targetPath")
            null
        }
    }

    /**
     * The file that already holds this save, which may carry another name: the emulator goes by the
     * header, so a second file beside it would leave the old save in use.
     */
    private fun existingCopyOf(save: GciSaveInfo, baseDir: String, cardDir: String?): String? =
        findGciFilesInPath(baseDir, save.gameId).filter { File(it).parent == cardDir }.firstOrNull { path ->
            val held = GameCubeHeaderParser.parseGciHeader(fal.getTransformedFile(path))
            held?.internalFilename == save.internalFilename && held.makerCode == save.makerCode
        }

    private suspend fun keepsSuperseded(gameId: Long, emulatorId: String, existing: List<String>, incoming: List<String>): Boolean {
        val names = incoming.map { it.lowercase() }.toSet()
        val removes = existing.any { File(it).name.lowercase() !in names }
        if (incoming.isEmpty() || !removes && !holdsTwins(existing)) return true
        return keepAll(gameId, emulatorId, existing)
    }

    /**
     * Keeps every file of [target]'s game on its card when two of them hold the same save. True when
     * they are kept or there are none; false when [target] must not be written.
     */
    suspend fun keepTwins(gameId: Long, emulatorId: String, target: String): Boolean = withContext(Dispatchers.IO) {
        val cardDir = File(target).parent ?: return@withContext true
        val code = fal.takeIf { it.exists(target) }?.let { GameCubeHeaderParser.parseGciHeader(it.getTransformedFile(target))?.gameId }
            ?: return@withContext true
        val existing = fal.listFiles(cardDir).orEmpty()
            .filter { it.isFile && it.extension.equals("gci", ignoreCase = true) }
            .filter { GameCubeHeaderParser.parseGciHeader(fal.getTransformedFile(it.path))?.gameId.equals(code, ignoreCase = true) }
            .map { it.path }
        !holdsTwins(existing) || keepAll(gameId, emulatorId, existing)
    }

    private fun holdsTwins(paths: List<String>): Boolean {
        val saves = paths.mapNotNull { GameCubeHeaderParser.parseGciHeader(fal.getTransformedFile(it)) }
            .map { Triple(it.makerCode, it.gameId, it.internalFilename) }
        return saves.size != saves.toSet().size
    }

    private suspend fun keepAll(gameId: Long, emulatorId: String, existing: List<String>): Boolean {
        val unit = existing.firstOrNull()?.let(::unitMembers).orEmpty()
        if (keptGciFiles.keep(gameId, emulatorId, existing, unit)) return true
        Logger.error(TAG, "Placing stopped: the GameCube files it replaces could not be kept | gameId=$gameId")
        return false
    }

    private fun removeSupersededGcis(existing: List<String>, placed: List<String>, expected: Int) {
        if (expected == 0 || placed.size < expected) {
            Logger.warn(TAG, "Kept ${existing.size} existing GCI file(s): placed ${placed.size} of $expected")
            return
        }
        val placedNames = placed.map { File(it).name.lowercase() }.toSet()
        existing.filter { File(it).name.lowercase() !in placedNames }.forEach { path ->
            if (fal.delete(path)) Logger.debug(TAG, "Removed superseded GCI | path=$path")
        }
    }

    fun findGciFilesInPath(basePath: String, gameId: String): List<String> {
        finishInterruptedSwap()
        val results = mutableListOf<String>()

        for (region in GameCubeHeaderParser.REGION_FOLDERS) {
            val regionPath = "$basePath/$region"
            if (!fal.exists(regionPath) || !fal.isDirectory(regionPath)) continue

            fal.listFiles(regionPath)
                ?.filter { it.isDirectory && it.name.startsWith("Card", ignoreCase = true) }
                ?.forEach { cardDir -> searchGciInDirectory(cardDir.path, gameId, results) }

            searchGciInDirectory(regionPath, gameId, results)
        }

        if (results.isEmpty()) {
            searchGciInDirectory(basePath, gameId, results)
            results.removeAll { !GameCubeHeaderParser.isValidGciPath(it) }
        }

        return results
    }

    private fun searchGciInDirectory(dirPath: String, gameId: String, results: MutableList<String>) {
        fal.listFiles(dirPath)?.forEach { file ->
            if (!file.isFile) return@forEach
            if (!file.extension.equals("gci", ignoreCase = true)) return@forEach
            if (file.name.contains(".deleted")) return@forEach

            val matches = file.name.contains(gameId, ignoreCase = true) ||
                GameCubeHeaderParser.parseGciHeader(fal.getTransformedFile(file.path))?.gameId.equals(gameId, ignoreCase = true)
            if (matches) results.add(file.path)
        }
    }

    fun isZipBundle(file: File): Boolean {
        if (file.length() < 4) return false
        return try {
            file.inputStream().use { stream ->
                val magic = ByteArray(2)
                stream.read(magic)
                magic[0] == 0x50.toByte() && magic[1] == 0x4B.toByte()
            }
        } catch (e: Exception) {
            false
        }
    }

    fun buildTargetPath(baseDir: String, region: String, gciFilename: String): String {
        return GameCubeHeaderParser.buildGciPath(baseDir, region, gciFilename)
    }
}
