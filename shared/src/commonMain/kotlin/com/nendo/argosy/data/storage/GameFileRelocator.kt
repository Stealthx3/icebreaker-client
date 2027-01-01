package com.nendo.argosy.data.storage

import com.nendo.argosy.data.emulator.OpenSessionGuard
import com.nendo.argosy.data.local.dao.GameFileDao
import com.nendo.argosy.data.local.entity.GameEntity
import com.nendo.argosy.data.music.MusicDirectoryManager
import com.nendo.argosy.data.platform.PlatformDefinitions
import com.nendo.argosy.util.DiscSheets
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File
import java.io.IOException
import javax.inject.Inject

enum class RelocationOutcome { MOVED, ALREADY_MOVED, MISSING }

class GameFileRelocator @Inject constructor(
    private val gameFileDao: GameFileDao,
    private val musicDirectoryManager: MusicDirectoryManager,
    private val pathRewriter: GamePathRewriter,
    private val openSessions: OpenSessionGuard
) {
    /**
     * Moves everything [game] keeps on disk to where [target] maps it, and repoints every stored
     * path under a moved location, other games' included. A game already under [destinationRoot]
     * is left alone. A folder already at the new place is renamed and given to [onFolderKept]. Throws when a copy fails,
     * after removing the copies it made, and while the game runs or its save is not filed.
     */
    suspend fun relocate(
        game: GameEntity,
        platformFolder: File,
        destinationRoot: File,
        onFolderKept: (File) -> Unit,
        target: (File) -> File
    ): RelocationOutcome = withContext(Dispatchers.IO) {
        val launch = File(game.localPath ?: return@withContext RelocationOutcome.MISSING)
        if (isUnder(launch, destinationRoot)) return@withContext RelocationOutcome.ALREADY_MOVED
        if (!launch.exists()) return@withContext RelocationOutcome.MISSING
        openSessions.holdOn(game.id)?.let { throw IOException("${game.title} stays where it is: $it") }

        val unit = unitMembers(launch, platformFolder, game.platformSlug)
        val musicDir = musicDirectoryManager.resolveMusicDir()
        val addOns = gameFileDao.getFilesForGame(game.id)
            .mapNotNull { it.localPath?.let(::File) }
            .filter { it.isFile && !isUnder(it, musicDir) && unit.none { member -> isUnder(it, member) } }
            .distinctBy { it.canonicalPath }
        val moves = (unit + addOns)
            .map { it to target(it) }
            .filterNot { (from, to) -> from.canonicalPath == to.canonicalPath }

        val copied = mutableListOf<File>()
        val kept = mutableListOf<Pair<File, File>>()
        try {
            for ((from, to) in moves) {
                to.parentFile?.mkdirs()
                clearTheWay(to)?.let { kept += it to to }
                copied += to
                if (!from.copyRecursively(to, overwrite = true)) {
                    throw IOException("Copy failed: ${from.absolutePath} -> ${to.absolutePath}")
                }
            }
        } catch (e: Exception) {
            copied.forEach { it.deleteRecursively() }
            kept.forEach { (aside, place) -> aside.renameTo(place) }
            throw e
        }

        pathRewriter.rewrite(moves.map { (from, to) -> from.absolutePath to to.absolutePath })
        moves.forEach { (from, _) -> from.deleteRecursively() }
        kept.forEach { (aside, _) -> onFolderKept(aside) }
        RelocationOutcome.MOVED
    }

    private fun clearTheWay(target: File): File? {
        if (!target.exists()) return null
        if (target.isFile || target.listFiles().isNullOrEmpty()) {
            if (!target.delete()) throw IOException("Could not replace ${target.absolutePath}")
            return null
        }
        val aside = generateSequence(1) { it + 1 }.map { File(target.parentFile, "${target.name}.kept-$it") }.first { !it.exists() }
        if (!target.renameTo(aside)) throw IOException("Could not rename ${target.absolutePath}")
        return aside
    }

    companion object {
        fun unitMembers(launch: File, platformFolder: File, platformSlug: String): List<File> {
            if (launch.isDirectory) return listOf(launch)
            val parent = launch.parentFile
            if (parent != null && parent.canonicalPath != platformFolder.canonicalPath && isUnder(parent, platformFolder)) {
                return listOf(parent)
            }
            val romExtensions = PlatformDefinitions.definitionFor(platformSlug)?.extensions.orEmpty()
            return listOf(launch) + DiscSheets.companions(launch, romExtensions)
        }

        fun isUnder(file: File, root: File): Boolean {
            val path = file.canonicalPath
            val rootPath = root.canonicalPath
            return path == rootPath || path.startsWith(rootPath + File.separator)
        }

        fun mapped(file: File, oldRoot: File, newRoot: File, platformFolder: File, fallbackDir: File): File =
            when {
                isUnder(file, oldRoot) -> File(newRoot, file.canonicalFile.toRelativeString(oldRoot.canonicalFile))
                isUnder(file, platformFolder) ->
                    File(fallbackDir, file.canonicalFile.toRelativeString(platformFolder.canonicalFile))
                else -> File(fallbackDir, file.name)
            }
    }
}
