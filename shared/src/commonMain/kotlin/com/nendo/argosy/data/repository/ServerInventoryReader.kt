package com.nendo.argosy.data.repository

import com.nendo.argosy.data.local.dao.GameDao
import com.nendo.argosy.data.local.dao.SaveCacheDao
import com.nendo.argosy.data.local.dao.StateCacheDao
import com.nendo.argosy.data.preferences.SyncPreferencesRepository
import com.nendo.argosy.data.remote.romm.RomMApi
import com.nendo.argosy.data.remote.romm.RomMApiProvider
import com.nendo.argosy.util.Logger
import java.time.Instant
import javax.inject.Inject
import javax.inject.Singleton
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import retrofit2.Response

data class ServerState(val size: Long, val updatedAt: Instant?) {
    fun isUnchangedSince(seen: Instant?): Boolean =
        seen != null && updatedAt != null && updatedAt.toEpochMilli() <= seen.toEpochMilli()
}

/**
 * What RomM holds for one game right now: content hash by save number and, as RomM gives no hash
 * for states, size and last change by state number. Not [isComplete] when RomM could not say it for every
 * account with a version of the game.
 */
data class ServerInventory(val saveHashes: Map<Long, String>, val states: Map<Long, ServerState>, val isComplete: Boolean)

/**
 * Why nothing was deleted.
 */
enum class DeletionRefusal { GAME_RUNNING, SAVE_NOT_FILED, SAVE_NOT_KEPT }

data class KeptVersions(
    val saves: Int = 0,
    val states: Int = 0,
    val serverAnswered: Boolean = true,
    val refusal: DeletionRefusal? = null,
    val uncopied: UncopiedSave? = null
) {
    val isEmpty: Boolean get() = saves + states == 0

    operator fun plus(other: KeptVersions) =
        KeptVersions(saves + other.saves, states + other.states, serverAnswered && other.serverAnswered)
}

/**
 * Reads what RomM still holds, for deciding which local versions may be removed.
 */
@Singleton
class ServerInventoryReader @Inject constructor(
    private val apiClient: SaveSyncApiClient,
    private val apiProvider: RomMApiProvider,
    private val syncPreferences: SyncPreferencesRepository,
    private val gameDao: GameDao,
    private val saveCacheDao: SaveCacheDao,
    private val stateCacheDao: StateCacheDao
) {
    private sealed interface Answer<out T> {
        data class Listed<T>(val items: List<T>) : Answer<T>
        data object Refused : Answer<Nothing>
        data object Silent : Answer<Nothing>
    }

    /**
     * Asks for every account with a version of [gameId]. Accounts in [silent] are left out, and one
     * that cannot be reached is added to it; pass the same set when reading several games.
     */
    suspend fun read(gameId: Long, silent: MutableSet<Long?> = mutableSetOf()): ServerInventory = withContext(Dispatchers.IO) {
        val rommId = gameDao.getById(gameId)?.rommId ?: return@withContext ServerInventory(emptyMap(), emptyMap(), isComplete = true)
        val signedIn = syncPreferences.getRommUserId()
        val owners = (saveCacheDao.getByGame(gameId).map { it.ownerUserId } + stateCacheDao.getAllByGameForTeardown(gameId).map { it.ownerUserId })
            .map { it ?: signedIn }.toSet()
        val hashesCount = apiClient.getCapabilities().trustsServerHash
        val hashes = mutableMapOf<Long, String>()
        val serverStates = mutableMapOf<Long, ServerState>()
        var complete = hashesCount
        for (owner in owners) {
            val api = if (owner == signedIn) apiClient.getApi() else owner?.let { apiProvider.forRommUser(it) }?.api
            val saves = ask("saves", gameId, owner, api, silent) { getSavesByRom(rommId) }
            val states = ask("states", gameId, owner, api, silent) { getStatesByRom(rommId) }
            for (save in saves.orEmpty()) {
                val hash = save.contentHash
                if (hash.isNullOrBlank()) complete = false else if (hashesCount) hashes[save.id] = hash
            }
            states?.forEach { serverStates[it.id] = ServerState(it.fileSizeBytes, SaveSyncApiClient.parseTimestampOrNull(it.updatedAt)) }
            if (saves == null || states == null) complete = false
        }
        ServerInventory(hashes, serverStates, complete)
    }

    private suspend fun <T> ask(
        what: String,
        gameId: Long,
        owner: Long?,
        api: RomMApi?,
        silent: MutableSet<Long?>,
        request: suspend RomMApi.() -> Response<List<T>>
    ): List<T>? {
        if (api == null || owner in silent) return null
        val answer = withTimeoutOrNull(ANSWER_LIMIT_MS) { request(api, request) } ?: Answer.Silent
        if (answer is Answer.Listed) return answer.items
        Logger.warn(TAG, "RomM's $what of game $gameId for user $owner are unknown: $answer")
        if (answer is Answer.Silent) silent += owner
        return null
    }

    private suspend fun <T> request(api: RomMApi, request: suspend RomMApi.() -> Response<List<T>>): Answer<T> =
        try {
            val items = api.request().takeIf { it.isSuccessful }?.body()
            if (items == null) Answer.Refused else Answer.Listed(items)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Logger.warn(TAG, "RomM gave no answer: ${e.message}")
            Answer.Silent
        }

    private companion object {
        const val TAG = "ServerInventoryReader"
        const val ANSWER_LIMIT_MS = 15_000L
    }
}
