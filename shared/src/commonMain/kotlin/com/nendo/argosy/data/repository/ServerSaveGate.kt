package com.nendo.argosy.data.repository

import com.nendo.argosy.data.local.dao.SaveSyncDao
import com.nendo.argosy.data.preferences.SyncPreferencesRepository
import java.io.File
import java.time.Instant
import javax.inject.Inject
import javax.inject.Singleton

sealed interface ServerSaveHold {
    val reason: String

    data class InactiveSlot(val activeChannel: String?) : ServerSaveHold {
        override val reason: String get() = "slot is not the active one (active=$activeChannel)"
    }

    data class PinnedRestorePoint(val pinnedChannel: String?) : ServerSaveHold {
        override val reason: String get() = "the player restored the save on disk (slot=$pinnedChannel) and has not uploaded since"
    }

    data class Superseded(val serverTime: Instant, val activeCacheId: Long, val activeAt: Instant) : ServerSaveHold {
        override val reason: String
            get() = "server save ($serverTime) is not newer than the active save (cacheId=$activeCacheId, $activeAt)"
    }
}

/**
 * Decides whether a server save may replace what is on disk. A save the player restored by hand
 * holds its slot until the next upload, a save for a slot the game is not on stays on the server,
 * also when that slot is still empty, and a save in the active slot that is not newer than the
 * active save is superseded by it. A slot named after the ROM counts as the latest slot.
 */
@Singleton
class ServerSaveGate @Inject constructor(
    private val activeSaveRepository: ActiveSaveRepository,
    private val saveSyncDao: SaveSyncDao,
    private val syncPreferencesRepository: SyncPreferencesRepository
) {
    suspend fun holdFor(gameId: Long, romPath: String, channelName: String?, serverTime: Instant?): ServerSaveHold? {
        val romBaseName = File(romPath).nameWithoutExtension
        val bucket = SaveSyncApiClient.slotBucketOf(channelName, romBaseName)
        saveSyncDao.getByGame(gameId, syncPreferencesRepository.getRommUserId())
            .firstOrNull { it.userSelectedRestorePoint && SaveSyncApiClient.slotBucketOf(it.channelName, romBaseName) == bucket }
            ?.let { return ServerSaveHold.PinnedRestorePoint(it.channelName) }

        val active = activeSaveRepository.getActiveRow(gameId)
        val slotInPlay = if (active != null) active.channelName else activeSaveRepository.getActiveChannel(gameId) ?: return null
        if (bucket != SaveSyncApiClient.slotBucketOf(slotInPlay, romBaseName)) {
            return ServerSaveHold.InactiveSlot(slotInPlay)
        }
        if (active == null || serverTime == null) return null
        if (serverTime.isAfter(active.cachedAt)) return null
        return ServerSaveHold.Superseded(serverTime, active.id, active.cachedAt)
    }
}
