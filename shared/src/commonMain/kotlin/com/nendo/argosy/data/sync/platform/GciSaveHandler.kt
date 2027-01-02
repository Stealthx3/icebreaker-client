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
    private val saveArchiver: SaveArchiver
) : PlatformSaveHandler {
    companion object {
        private const val TAG = "GciSaveHandler"
        private const val STAGED = ".icebreaker-new"
        private const val PLACING = ".icebreaker-placing-"
        private const val MAX_TITLE = 60

        fun isGciServerFileName(fileName: String): Boolean =
            fileName.endsWith(".gci", ignoreCase = true) || fileName.endsWith(".zip", ignoreCase = true)
    }

    internal var step: (String) -> Unit = {}
    internal var marksPlacing = com.nendo.argosy.platform.PlatformFeatures.asksBeforeReplacingSaves

    /**
     * The files of one game on one card that hold the same save, same maker, game and internal name,
     * with different content. Identical copies are no twins.
     */
    fun twinsAmong(paths: List<String>): List<String> =
        paths.mapNotNull { path -> identityOf(fal.getTransformedFile(path))?.let { (File(path).parent to it) to path } }
            .groupBy({ it.first }, { it.second }).values.firstOrNull { differ(it.map(fal::getTransformedFile)) }.orEmpty()

    private fun differ(files: List<File>): Boolean = files.size > 1 && files.map { saveArchiver.calculateFileHash(it) }.distinct().size > 1

    private fun identityOf(file: File): Triple<String, String, String>? =
        GameCubeHeaderParser.parseGciHeader(file)?.let { Triple(it.makerCode, it.gameId.uppercase(), it.internalFilename) }

    private fun placeCard(cardDir: String, incoming: Map<String, File>): Boolean {
        val code = incoming.values.firstNotNullOfOrNull { identityOf(it) }?.second ?: return false
        fal.mkdirs(cardDir)
        val existing = gameFilesIn(cardDir, code)
        val incomingTwins = incoming.values.groupBy(::identityOf).any { (identity, files) -> identity != null && differ(files) }
        if (twinsAmong(existing).isNotEmpty() || incomingTwins && existing.isNotEmpty()) {
            Logger.warn(TAG, "Two GameCube files hold the same save; the card is left alone | card=$cardDir")
            return false
        }
        removeLeftovers(cardDir, code)
        val staged = incoming.mapKeys { (name, _) -> "$cardDir/$name" }.mapValues { (target, source) -> source to target + STAGED }
        val ready = staged.all { (_, pair) -> fal.prepareSaveAccess(pair.second) && fal.copyFile(pair.first.absolutePath, pair.second) }
        if (!ready) {
            staged.values.forEach { fal.delete(it.second) }
            Logger.error(TAG, "The new GameCube files could not be written; the card is unchanged | card=$cardDir")
            return false
        }
        val names = incoming.keys.map { it.lowercase() }.toSet()
        return swapIn(cardDir, code, staged.mapValues { it.value.second }, existing.filter { File(it).name.lowercase() !in names })
    }

    private fun removeLeftovers(cardDir: String, code: String) = fal.listFiles(cardDir).orEmpty()
        .filter { it.isFile && it.name.endsWith(STAGED) && identityOf(fal.getTransformedFile(it.path))?.second == code }
        .forEach { fal.delete(it.path) }

    private fun swapIn(cardDir: String, code: String, staged: Map<String, String>, superseded: List<String>): Boolean {
        val placing = "$cardDir/$PLACING$code"
        if (marksPlacing && !fal.writeBytes(placing, code.toByteArray())) {
            staged.values.forEach { fal.delete(it) }
            Logger.error(TAG, "The card is not writable; it is unchanged | card=$cardDir")
            return false
        }
        for ((target, stagedPath) in staged) {
            step(target)
            fal.prepareSaveAccess(target)
            if (!moveOver(stagedPath, target)) return false
        }
        superseded.forEach { path ->
            step(path)
            if (!fal.delete(path)) return false
        }
        step(placing)
        if (marksPlacing) fal.delete(placing)
        return true
    }

    private fun placingMarkerOf(anyMemberPath: String): String? {
        if (!anyMemberPath.endsWith(".gci", ignoreCase = true)) return null
        val code = identityOf(fal.getTransformedFile(anyMemberPath))?.second ?: return null
        return "${File(anyMemberPath).parent}/$PLACING$code"
    }

    /**
     * The marker a cut off placing left on this game's card, which can hold new files beside old ones.
     */
    fun cutOffMarkerOf(anyMemberPath: String): String? = placingMarkerOf(anyMemberPath)?.takeIf(fal::exists)

    fun wasPlacingCutOff(anyMemberPath: String): Boolean = cutOffMarkerOf(anyMemberPath) != null

    fun forgetCutOff(anyMemberPath: String) {
        placingMarkerOf(anyMemberPath)?.let(fal::delete)
    }

    private fun moveOver(staged: String, target: String): Boolean {
        val from = fal.getTransformedFile(staged).toPath()
        val moved = runCatching {
            java.nio.file.Files.move(
                from, fal.getTransformedFile(target).toPath(),
                java.nio.file.StandardCopyOption.ATOMIC_MOVE, java.nio.file.StandardCopyOption.REPLACE_EXISTING
            )
        }.isSuccess || fal.copyFile(staged, target)
        fal.delete(staged)
        return moved && fal.commitSaveAccess(target)
    }

    private fun gameFilesIn(cardDir: String, gameCode: String): List<String> = fal.listFiles(cardDir).orEmpty()
        .filter { it.isFile && it.extension.equals("gci", ignoreCase = true) }
        .filter { identityOf(fal.getTransformedFile(it.path))?.second.equals(gameCode, ignoreCase = true) }
        .map { it.path }

    /**
     * Places one save file as the game's whole card, under the name of [target].
     */
    suspend fun placeSingle(source: File, target: String): Boolean = withContext(Dispatchers.IO) {
        val cardDir = File(target).parent ?: return@withContext false
        placeCard(cardDir, mapOf(File(target).name to source))
    }

    /**
     * Writes the GameCube files of [version] into a new folder beside the card folder of [cardFile],
     * for the player to take from. Returns that folder, or null when nothing could be written.
     */
    suspend fun writeBesideCard(version: File, cardFile: String, title: String): String? = withContext(Dispatchers.IO) {
        val regionDir = File(cardFile).parentFile?.parent ?: return@withContext null
        val stamp = java.time.LocalDateTime.now().format(java.time.format.DateTimeFormatter.ofPattern("yyyy-MM-dd HH-mm-ss"))
        val folder = "$regionDir/IceBreaker/${title.replace(Regex("[^\\p{L}\\p{N} ._-]"), "_").trim().take(MAX_TITLE)} $stamp"
        fal.mkdirs(folder)
        val written = if (isZipBundle(version)) {
            ZipFile(version).use { zip ->
                zip.entries.toList().filter { !it.isDirectory && it.name.endsWith(".gci", ignoreCase = true) }
                    .all { entry -> fal.writeBytes("$folder/${File(entry.name).name}", zip.getInputStream(entry).use { it.readBytes() }) }
            }
        } else {
            fal.copyFile(version.absolutePath, "$folder/${version.name}")
        }
        folder.takeIf { written }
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
     * The save unit [anyMemberPath] belongs to: every `.gci` in its card folder whose header carries
     * the same game code, ordered by file name.
     */
    fun unitMembers(anyMemberPath: String): List<String> {
        if (!fal.exists(anyMemberPath)) return emptyList()
        val gameId = GameCubeHeaderParser.parseGciHeader(fal.getTransformedFile(anyMemberPath))?.gameId
            ?: return listOf(anyMemberPath)
        val cardDir = File(anyMemberPath).parent ?: return listOf(anyMemberPath)
        return gameFilesIn(cardDir, gameId).filterNot { File(it).name.contains(".deleted") }.sortedBy { File(it).name }.ifEmpty { listOf(anyMemberPath) }
    }

    /**
     * Writes a GameCube unit archive into [cardDir]: the game's existing members are replaced by
     * exactly the archive's `.gci` entries, under their own names. Returns the written paths, or
     * an empty list when nothing readable was in it or the card was left alone.
     */
    suspend fun placeUnitArchive(zipFile: File, cardDir: String): List<String> =
        withContext(Dispatchers.IO) {
            val staged = File(this@GciSaveHandler.context.cacheDir, "gci_unit_${System.nanoTime()}")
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
                if (placeCard(cardDir, members.associateBy { it.name })) members.map { "$cardDir/${it.name}" } else emptyList()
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
                    tempFile, context.config, romPath, context.gameId, context.basePathOverride
                )
                if (paths.isEmpty()) {
                    return@withContext ExtractResult(false, null, "GCI bundle extraction failed")
                }
                ExtractResult(true, paths.first())
            } else {
                val path = extractSingleGci(
                    tempFile, romPath, context.config, context.basePathOverride
                )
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
        basePathOverride: String? = null
    ): List<String> = withContext(Dispatchers.IO) {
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

        val cardDir = File(GameCubeHeaderParser.buildGciPath(baseDir, romInfo.region, "x.gci")).parent
            ?: return@withContext emptyList()
        try {
            placeUnitArchive(zipFile, cardDir).also { Logger.debug(TAG, "Extraction complete | extractedFiles=${it.size}") }
        } catch (e: java.io.IOException) {
            Logger.error(TAG, "Extraction failed", e)
            emptyList()
        }
    }

    /**
     * Places one server save. It takes the place of every file on the card that holds the same save:
     * several identical copies are replaced as a whole. A card with different copies is left alone.
     */
    suspend fun extractSingleGci(
        tempGciFile: File,
        romPath: String,
        config: SavePathConfig,
        basePathOverride: String? = null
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
        val copies = existingCopiesOf(gciInfo, baseDir, File(ownPath).parent)
        val targetPath = copies.firstOrNull() ?: ownPath
        val cardDir = File(targetPath).parent ?: return@withContext null
        if (twinsAmong(gameFilesIn(cardDir, gciInfo.gameId)).isNotEmpty()) {
            Logger.warn(TAG, "Two GameCube files hold the same save; the card is left alone | card=$cardDir")
            return@withContext null
        }
        fal.mkdirs(cardDir)
        fal.prepareSaveAccess(targetPath)
        val staged = targetPath + STAGED

        val code = gciInfo.gameId.uppercase()
        removeLeftovers(cardDir, code)
        if (fal.copyFile(tempGciFile.absolutePath, staged) && swapIn(cardDir, code, mapOf(targetPath to staged), copies - targetPath)) {
            Logger.debug(TAG, "Extracted single GCI | $targetPath")
            targetPath
        } else {
            Logger.error(TAG, "Failed to copy single GCI | $targetPath")
            null
        }
    }

    private fun existingCopiesOf(save: GciSaveInfo, baseDir: String, cardDir: String?): List<String> =
        findGciFilesInPath(baseDir, save.gameId).filter { File(it).parent == cardDir }.filter { path ->
            val held = GameCubeHeaderParser.parseGciHeader(fal.getTransformedFile(path))
            held?.internalFilename == save.internalFilename && held.makerCode == save.makerCode
        }

    fun findGciFilesInPath(basePath: String, gameId: String): List<String> {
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
