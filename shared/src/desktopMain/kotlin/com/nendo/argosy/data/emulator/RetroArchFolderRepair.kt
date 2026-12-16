package com.nendo.argosy.data.emulator

import com.nendo.argosy.util.Logger
import java.io.File
import java.nio.file.Files
import java.nio.file.StandardCopyOption

/**
 * Brings saves and states that earlier versions put into folders RetroArch does not read to the
 * per-core folder it does read: from a folder named after the core's id (`gambatte` for `Gambatte`)
 * and from the plain saves folder. Files are only copied, never moved, changed or replaced. Where
 * RetroArch's folder already holds a different file, both stay and the launch asks.
 */
class RetroArchFolderRepair(
    private val coreFolderName: (String) -> String?,
    private val coreIds: Set<String>,
    private val coreOfContent: suspend (String) -> String?
) {
    data class Pair(val old: File, val current: File)

    /**
     * [differing] holds saves only; states that differ are kept in both folders and logged.
     */
    data class Report(val copied: List<Pair>, val differing: List<Pair>, val same: List<Pair> = emptyList(), val failed: Int = 0) {
        operator fun plus(other: Report) =
            Report(copied + other.copied, differing + other.differing, same + other.same, failed + other.failed)
    }

    /**
     * [handled] holds the old files an earlier run already dealt with.
     */
    suspend fun repair(saves: File, states: File, handled: Set<String> = emptySet()): Report {
        val playedBefore = exactFolders(saves).flatMap { it.listFiles().orEmpty().toList() }
            .mapTo(mutableSetOf()) { "${it.parentFile.name}/${it.contentName()}" }
        return repairTree(saves) { file, _ -> file.path !in handled } + repairTree(states) { file, folder ->
            file.path !in handled && (!file.isAutoState() || "$folder/${file.contentName()}" !in playedBefore)
        }.let { it.copy(differing = emptyList(), same = it.same + it.differing) }
    }

    private suspend fun repairTree(root: File, wanted: (File, String) -> Boolean): Report {
        if (!root.isDirectory) return NOTHING
        val exact = coreIds.mapNotNullTo(mutableSetOf(), coreFolderName)
        val misnamed = coreIds.flatMap { id ->
            val folder = coreFolderName(id) ?: return@flatMap emptyList()
            setOf(id, EmulatorRegistry.sharedCoreFolderName(id))
                .filter { it !in exact }
                .map { File(root, it) }
                .filter { it.isDirectory }
                .flatMap { it.listFiles().orEmpty().filter(File::isFile) }
                .map { it to folder }
        }
        val plain = root.listFiles().orEmpty().filter(File::isFile).mapNotNull { file ->
            val inUse = exact.filter { File(root, "$it/${file.name}").isFile }
            (inUse.singleOrNull() ?: coreOfContent(file.contentName())?.let(coreFolderName))?.let { file to it }
        }
        return (misnamed + plain).filter { (file, folder) -> wanted(file, folder) }
            .map { (file, folder) -> bring(file, File(root, "$folder/${file.name}")) }
            .fold(NOTHING, Report::plus)
    }

    private fun bring(source: File, target: File): Report = runCatching {
        val pair = Pair(source, target)
        when {
            !target.exists() -> {
                Files.createDirectories(target.parentFile.toPath())
                val partial = File(target.parentFile, ".${target.name}.icebreaker-part")
                Files.copy(source.toPath(), partial.toPath(), StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.COPY_ATTRIBUTES)
                Files.move(partial.toPath(), target.toPath())
                Logger.info(TAG, "Copied ${source.path} to ${target.path}")
                NOTHING.copy(copied = listOf(pair))
            }
            sameBytes(source, target) -> NOTHING.copy(same = listOf(pair))
            else -> {
                Logger.info(TAG, "Kept both: ${source.path} differs from ${target.path}")
                NOTHING.copy(differing = listOf(pair))
            }
        }
    }.getOrElse {
        Logger.warn(TAG, "Could not bring ${source.path} to ${target.path}", it)
        NOTHING.copy(failed = 1)
    }

    private fun exactFolders(root: File): List<File> =
        coreIds.mapNotNull(coreFolderName).distinct().map { File(root, it) }.filter { it.isDirectory }

    private fun sameBytes(a: File, b: File) = Files.mismatch(a.toPath(), b.toPath()) == -1L

    private fun File.isAutoState() = ".state.auto" in name

    private fun File.contentName() = STATE_SUFFIX.replace(name, "").let { if (it == name) nameWithoutExtension else it }

    companion object {
        private const val TAG = "RetroArchFolderRepair"
        private val NOTHING = Report(emptyList(), emptyList())
        private val STATE_SUFFIX = Regex("\\.state(\\d*|\\.auto)(\\.png)?$")
    }
}
