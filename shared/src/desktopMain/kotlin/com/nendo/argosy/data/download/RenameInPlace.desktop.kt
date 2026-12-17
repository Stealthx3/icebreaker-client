package com.nendo.argosy.data.download

import com.nendo.argosy.util.Logger
import java.io.File
import java.io.IOException
import java.nio.file.Files
import java.nio.file.StandardCopyOption

internal actual fun renameInPlace(source: File, target: File): Boolean = try {
    Files.move(source.toPath(), target.toPath(), StandardCopyOption.ATOMIC_MOVE)
    true
} catch (e: IOException) {
    Logger.info("StagedFileMover", "Rename refused, copying | ${source.name} error=${e.javaClass.simpleName}")
    false
}
