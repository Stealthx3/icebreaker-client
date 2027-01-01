package com.nendo.argosy.data.repository

import com.nendo.argosy.data.local.dao.GameDao
import com.nendo.argosy.data.remote.romm.RomMApi
import com.nendo.argosy.util.Logger
import javax.inject.Inject
import javax.inject.Singleton
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import retrofit2.Response

/**
 * What RomM holds for one game right now: content hash by save number and size by state number.
 * Null where RomM gave no usable answer.
 */
data class ServerInventory(val saveHashes: Map<Long, String>?, val stateSizes: Map<Long, Long>?) {
    val isComplete: Boolean get() = saveHashes != null && stateSizes != null

    companion object {
        val UNKNOWN = ServerInventory(null, null)
    }
}

data class KeptVersions(val saves: Int = 0, val states: Int = 0, val serverAnswered: Boolean = true) {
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
    private val gameDao: GameDao
) {
    suspend fun read(gameId: Long): ServerInventory = withContext(Dispatchers.IO) {
        val rommId = gameDao.getById(gameId)?.rommId ?: return@withContext ServerInventory(emptyMap(), emptyMap())
        val api = apiClient.getApi() ?: return@withContext ServerInventory.UNKNOWN
        val saves = listOrNull("saves", gameId, api) { getSavesByRom(rommId) } ?: return@withContext ServerInventory.UNKNOWN
        val states = listOrNull("states", gameId, api) { getStatesByRom(rommId) }
        val hashes = if (apiClient.getCapabilities().trustsServerHash) {
            saves.mapNotNull { save -> save.contentHash?.takeIf { it.isNotBlank() }?.let { save.id to it } }.toMap()
        } else {
            emptyMap()
        }
        ServerInventory(hashes, states?.associate { it.id to it.fileSizeBytes })
    }

    private suspend fun <T> listOrNull(what: String, gameId: Long, api: RomMApi, request: suspend RomMApi.() -> Response<List<T>>): List<T>? =
        try {
            val response = api.request()
            if (!response.isSuccessful) Logger.warn(TAG, "RomM's $what of game $gameId are unknown | status=${response.code()}")
            response.takeIf { it.isSuccessful }?.body()
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Logger.warn(TAG, "RomM's $what of game $gameId are unknown: ${e.message}")
            null
        }

    private companion object {
        const val TAG = "ServerInventoryReader"
    }
}
