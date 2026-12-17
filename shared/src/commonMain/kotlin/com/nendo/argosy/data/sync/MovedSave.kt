package com.nendo.argosy.data.sync

import com.nendo.argosy.data.local.entity.SaveSyncEntity
import com.nendo.argosy.data.repository.SaveCacheManager
import java.io.File

/**
 * Whether sync last kept this save in another RetroArch folder than [currentPath], and the two files
 * differ. Versions before 1.0.2 placed saves for another core than the one that was started.
 */
suspend fun SaveCacheManager.movedAndDiffers(row: SaveSyncEntity, currentPath: String, activeHash: String?): Boolean {
    val stored = row.localSavePath ?: return false
    if (!row.emulatorId.startsWith("retroarch") || File(stored).parent == File(currentPath).parent || !File(stored).isFile) return false
    val current = calculateLocalSaveHash(currentPath, row.gameId, row.emulatorId)
    return current != activeHash && current != calculateLocalSaveHash(stored, row.gameId, row.emulatorId)
}
