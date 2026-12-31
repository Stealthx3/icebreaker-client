package com.nendo.argosy.data.sync.platform

import com.nendo.argosy.data.emulator.GameCubeHeaderParser
import java.io.File
import java.time.Instant
import java.util.zip.ZipFile

/**
 * A GameCube card on which two files hold the same save of one game, with different content. Sync neither writes to it nor
 * uploads from it until a single file is left.
 */
data class TwinnedCard(val gameId: Long, val gameTitle: String, val folder: String, val files: List<TwinFile>)

data class TwinFile(val name: String, val changedAt: Instant)

/**
 * Whether [archive], a kept GameCube version, holds two different files for the same save.
 */
fun holdsTwinnedSaves(archive: File): Boolean {
    if (!archive.isFile || archive.extension != "zip") return false
    val zipFile = try {
        ZipFile(archive)
    } catch (_: java.io.IOException) {
        return false
    }
    return zipFile.use { zip ->
        val saves = zip.entries().toList().filter { !it.isDirectory && it.name.endsWith(".gci", ignoreCase = true) }.mapNotNull { entry ->
            val copy = File.createTempFile("gci", ".head")
            try {
                zip.getInputStream(entry).use { input -> copy.outputStream().use { input.copyTo(it) } }
                GameCubeHeaderParser.parseGciHeader(copy)?.let { Triple(it.makerCode, it.gameId.uppercase(), it.internalFilename) to entry.crc }
            } finally {
                copy.delete()
            }
        }
        saves.distinct().groupBy { it.first }.values.any { it.size > 1 }
    }
}
