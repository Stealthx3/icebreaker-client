package com.nendo.argosy.data.sync

import com.nendo.argosy.data.local.entity.GameEntity
import com.nendo.argosy.data.repository.SaveCacheManager
import com.nendo.argosy.data.repository.SaveSyncApiClient
import com.nendo.argosy.util.Logger
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.withContext

/**
 * Puts the save that hashed to [hashBefore] back at [path] after its replacement failed. Nothing
 * happens when it is still there.
 */
suspend fun SaveCacheManager.putBack(
    client: SaveSyncApiClient,
    game: GameEntity,
    emulatorId: String,
    path: String,
    hashBefore: String
): Boolean = withContext(NonCancellable) {
    if (calculateLocalSaveHash(path, game.id, emulatorId) == hashBefore) return@withContext true
    val kept = keptVersionOf(game.id, hashBefore)
    val done = kept != null &&
        client.clearSavesBeforeRestore(path, game.platformSlug, game.saveId ?: game.titleId, archiveRootNames(kept.id), game.id, emulatorId) &&
        restoreSave(kept.id, path, emulatorId)
    Logger.warn("PutBack", "[SaveSync] gameId=${game.id} | replacing the save failed; put the earlier one back from cache id=${kept?.id} ok=$done | path=$path")
    done
}
