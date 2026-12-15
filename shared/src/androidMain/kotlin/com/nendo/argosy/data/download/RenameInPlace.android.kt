package com.nendo.argosy.data.download

import android.system.ErrnoException
import android.system.Os
import com.nendo.argosy.util.Logger
import java.io.File

private const val TAG = "StagedFileMover"

internal actual fun renameInPlace(source: File, target: File): Boolean = try {
    Os.rename(source.absolutePath, target.absolutePath)
    true
} catch (e: ErrnoException) {
    Logger.info(TAG, "Rename refused, copying | ${source.name} errno=${e.errno}")
    false
}
