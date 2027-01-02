package com.nendo.argosy.data.repository

import com.nendo.argosy.data.local.dao.GameDao
import com.nendo.argosy.data.local.dao.SaveCacheDao
import com.nendo.argosy.data.local.dao.StateCacheDao
import com.nendo.argosy.data.model.GameSource
import com.nendo.argosy.data.sync.SyncCoordinator
import com.nendo.argosy.util.Logger
import java.io.File
import javax.inject.Inject
import javax.inject.Singleton
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/**
 * What a larger deletion covers. [AllWithGameFiles] deletes the downloaded games from disk too.
 */
sealed interface SavesAtStake {
    data object All : SavesAtStake
    data object AllWithGameFiles : SavesAtStake
    data class OnPlatform(val platformId: Long) : SavesAtStake
    data class OfAccount(val accountId: Long) : SavesAtStake
    data object OfSignedInAccount : SavesAtStake
}

/**
 * The saves and states a deletion would take for good, and the games they belong to. [uncopied] holds
 * the games, by id, with a save in their folder that could not be copied.
 */
data class SaveLoss(
    val saveIds: Set<Long>,
    val stateIds: Set<Long>,
    val gameTitles: List<String>,
    val serverAnswered: Boolean,
    val uncopied: Map<Long, UncopiedSave> = emptyMap()
) {
    val count: Int get() = saveIds.size + stateIds.size + uncopied.size

    fun isMoreThan(other: SaveLoss): Boolean = (saveIds - other.saveIds).isNotEmpty() ||
        (stateIds - other.stateIds).isNotEmpty() || (uncopied.entries - other.uncopied.entries).isNotEmpty()
}

/**
 * Finds the local versions a larger deletion would take that RomM does not confirm, those of every
 * account the deletion covers included.
 */
@Singleton
class SaveLossReader @Inject constructor(
    private val saveCacheDao: SaveCacheDao,
    private val stateCacheDao: StateCacheDao,
    private val gameDao: GameDao,
    private val saveCacheManager: SaveCacheManager,
    private val stateCacheManager: StateCacheManager,
    private val serverInventory: ServerInventoryReader,
    private val accounts: RomMAccountRepository,
    private val saveSync: dagger.Lazy<SaveSyncOrchestrator>,
    private val syncCoordinator: dagger.Lazy<SyncCoordinator>
) {
    suspend fun read(stake: SavesAtStake): SaveLoss = withContext(Dispatchers.IO) {
        val account = when (stake) {
            is SavesAtStake.OfAccount -> accounts.accounts().firstOrNull { it.id == stake.accountId }
            SavesAtStake.OfSignedInAccount -> accounts.activeAccount()
            else -> null
        }
        val byAccount = stake is SavesAtStake.OfAccount || stake is SavesAtStake.OfSignedInAccount
        if (byAccount) syncCoordinator.get().processQueue()
        val uncopied = if (stake == SavesAtStake.AllWithGameFiles) keepSavesInGameFolders() else emptyMap()
        val saves = saveCacheDao.getAll().filter { !byAccount || it.ownerUserId == account?.rommUserId }.groupBy { it.gameId }
        val states = stateCacheDao.getAll().filter { !byAccount || it.ownerUserId == account?.rommUserId }.groupBy { it.gameId }
        val games = (saves.keys + states.keys).chunked(MAX_IDS).flatMap { gameDao.getByIds(it) }.associateBy { it.id }
        val silent = mutableSetOf<Long?>()
        val lostSaves = mutableSetOf<Long>()
        val lostStates = mutableSetOf<Long>()
        val titles = mutableListOf<String>()
        var answered = true
        for (gameId in saves.keys + states.keys) {
            if (stake is SavesAtStake.OnPlatform && games[gameId]?.platformId != stake.platformId) continue
            val onServer = serverInventory.read(gameId, silent)
            val gameSaves = saves[gameId].orEmpty().filter { saveCacheManager.isOnlyHere(it, onServer.saveHashes) }
            val gameStates = states[gameId].orEmpty().filter { stateCacheManager.isOnlyHere(it, onServer.states) }
            if (gameSaves.isEmpty() && gameStates.isEmpty()) continue
            lostSaves += gameSaves.map { it.id }
            lostStates += gameStates.map { it.id }
            games[gameId]?.let { titles += it.title }
            answered = answered && onServer.isComplete
        }
        val named = (titles + uncopied.values.map { it.title }).distinct().sortedWith(String.CASE_INSENSITIVE_ORDER)
        SaveLoss(lostSaves, lostStates, named, answered, uncopied)
    }

    private suspend fun keepSavesInGameFolders(): Map<Long, UncopiedSave> {
        val uncopied = mutableMapOf<Long, UncopiedSave>()
        for (game in gameDao.getDownloadedBySources(GameSource.entries).filter { it.fileOrigin.deletedOnReset }) {
            val folder = game.localPath?.let(::File)?.takeIf { it.isDirectory } ?: continue
            val files = try {
                saveSync.get().uncopiedSavesIn(folder, game.id).map { it.name }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Logger.error(TAG, "The save of game ${game.id} in its folder could not be copied", e)
                listOf(folder.name)
            }
            if (files.isNotEmpty()) uncopied[game.id] = UncopiedSave(game.title, files)
        }
        return uncopied
    }

    private companion object {
        const val TAG = "SaveLossReader"
        const val MAX_IDS = 500
    }
}
