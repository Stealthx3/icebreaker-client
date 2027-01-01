package com.nendo.argosy.data.repository

import com.nendo.argosy.data.local.dao.GameDao
import com.nendo.argosy.data.local.dao.SaveCacheDao
import com.nendo.argosy.data.local.dao.StateCacheDao
import com.nendo.argosy.data.sync.SyncCoordinator
import javax.inject.Inject
import javax.inject.Singleton
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

sealed interface SavesAtStake {
    data object All : SavesAtStake
    data class OnPlatform(val platformId: Long) : SavesAtStake
    data class OfAccount(val accountId: Long) : SavesAtStake
    data object OfSignedInAccount : SavesAtStake
}

/**
 * The saves and states a deletion would take for good, and the games they belong to.
 */
data class SaveLoss(
    val saveIds: Set<Long>,
    val stateIds: Set<Long>,
    val gameTitles: List<String>,
    val serverAnswered: Boolean
) {
    val count: Int get() = saveIds.size + stateIds.size

    fun isMoreThan(other: SaveLoss): Boolean = (saveIds - other.saveIds).isNotEmpty() || (stateIds - other.stateIds).isNotEmpty()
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
            val gameStates = states[gameId].orEmpty().filter { stateCacheManager.isOnlyHere(it, onServer.stateSizes) }
            if (gameSaves.isEmpty() && gameStates.isEmpty()) continue
            lostSaves += gameSaves.map { it.id }
            lostStates += gameStates.map { it.id }
            games[gameId]?.let { titles += it.title }
            answered = answered && onServer.isComplete
        }
        SaveLoss(lostSaves, lostStates, titles.sortedWith(String.CASE_INSENSITIVE_ORDER), answered)
    }

    private companion object {
        const val MAX_IDS = 500
    }
}
