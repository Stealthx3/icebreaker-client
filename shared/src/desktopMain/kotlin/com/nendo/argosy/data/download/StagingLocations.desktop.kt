package com.nendo.argosy.data.download

import com.nendo.argosy.platform.PlatformContext
import com.nendo.argosy.platform.filesDir
import java.io.File
import java.nio.file.Files

/**
 * Staging stays on the destination's file system, so a finished download moves by rename and the
 * system drive needs no room for it: the app's data folder when both share one, else a hidden
 * folder at the highest writable folder of that file system. [REGISTRY_NAME] in the data folder
 * remembers those folders across starts.
 */
actual class StagingLocations internal constructor(
    private val internal: File,
    private val storeOf: (File) -> Any?
) {
    actual constructor(context: PlatformContext) : this(context.filesDir, ::fileStoreOf)

    private val registry = File(internal, REGISTRY_NAME)

    actual fun volumeAppDirs(): List<File> =
        runCatching { registry.readLines() }.getOrDefault(emptyList())
            .filter { it.isNotBlank() }
            .map(::File)
            .filter { it.isDirectory }

    actual fun appDirFor(destination: File): File {
        val start = generateSequence(destination.absoluteFile) { it.parentFile }.firstOrNull { it.isDirectory } ?: return internal
        val store = storeOf(start) ?: return internal
        if (store == storeOf(internal)) return internal
        val top = generateSequence(start) { it.parentFile }
            .takeWhile { it.canWrite() && storeOf(it) == store }
            .lastOrNull() ?: return internal
        return File(top, FOLDER_NAME).takeIf { it.isDirectory || it.mkdirs() }?.also(::remember) ?: internal
    }

    private fun remember(dir: File) {
        synchronized(LOCK) {
            val known = runCatching { registry.readLines() }.getOrDefault(emptyList())
            if (dir.path !in known) {
                registry.parentFile?.mkdirs()
                registry.writeText((known + dir.path).joinToString("\n"))
            }
        }
    }

    private companion object {
        const val FOLDER_NAME = ".icebreaker-staging"
        const val REGISTRY_NAME = "staging_folders"
        val LOCK = Any()
    }
}

private fun fileStoreOf(dir: File): Any? = runCatching {
    Files.getFileStore((if (dir.exists()) dir else dir.parentFile).toPath())
}.getOrNull()
