package com.nendo.argosy.domain.usecase.game

import com.nendo.argosy.data.emulator.OpenSessionGuard
import com.nendo.argosy.data.emulator.SessionHold
import com.nendo.argosy.data.local.entity.GameEntity
import com.nendo.argosy.data.local.entity.PendingSyncQueueEntity
import com.nendo.argosy.data.local.entity.SaveCacheEntity
import com.nendo.argosy.data.local.entity.SyncPriority
import com.nendo.argosy.data.local.entity.SyncType
import com.nendo.argosy.data.repository.ActiveSaveDiskJudge
import com.nendo.argosy.data.repository.GameRepository
import com.nendo.argosy.data.repository.SaveSyncOrchestrator
import com.nendo.argosy.data.repository.ServerInventoryReader
import com.nendo.argosy.data.repository.SteamRepository
import com.nendo.argosy.data.sync.Assembly
import com.nendo.argosy.data.sync.SaveClaim
import com.nendo.argosy.data.sync.SaveFilePayload
import com.nendo.argosy.data.sync.SaveLookup
import com.nendo.argosy.data.sync.SaveOwnershipTracker
import com.nendo.argosy.data.sync.SavePathResolver
import com.nendo.argosy.data.sync.SlotBench
import com.nendo.argosy.data.sync.SlotBench.Companion.EMULATOR
import com.nendo.argosy.data.sync.SlotBench.Companion.GAME
import com.nendo.argosy.data.sync.SlotServer
import com.nendo.argosy.data.sync.SyncPayloadCodec
import com.squareup.moshi.Moshi
import io.mockk.coEvery
import io.mockk.mockk
import java.io.File

/**
 * The classes that delete a download, around the real database and versions of [bench].
 */
class DeletionApp(private val bench: SlotBench, private val server: SlotServer) {
    private val codec = SyncPayloadCodec(Moshi.Builder().build())
    private val games = bench.db.gameDao()
    var platformFolder = File("/nowhere")
    var hold: SessionHold? = null
    var savePaths: SavePathResolver? = null
    var pathCleared: suspend () -> Unit = {}
    var beforeRemoval: (GameEntity) -> Unit = {}

    fun parts(): Assembly = Assembly(
        server.client, bench.db, bench.db.stateCacheDao(), codec,
        mockk<SteamRepository>(relaxed = true),
        mockk<OpenSessionGuard> { coEvery { holdOn(any()) } answers { hold } },
        mockk<GameRepository>(relaxed = true) {
            coEvery { getDownloadDirForPlatformId(any()) } answers { platformFolder }
            coEvery { downloadedGames(any()) } coAnswers { games.getDownloadedByPlatform(firstArg()) }
            coEvery { deleteLocalFile(any()) } coAnswers {
                val game = firstArg<GameEntity>()
                beforeRemoval(game)
                File(checkNotNull(game.localPath)).deleteRecursively()
                games.clearLocalPath(game.id)
                true
            }
            coEvery { clearLocalPath(any()) } coAnswers {
                games.clearLocalPath(firstArg())
                pathCleared()
            }
        },
        mockk<SaveOwnershipTracker>(relaxed = true) { coEvery { claim(any(), any()) } returns SaveClaim.Mine },
        savePaths ?: mockk<SavePathResolver>(relaxed = true) {
            coEvery { holdsTwinnedCard(any<GameEntity>(), any()) } returns false
            coEvery { constructSavePath(any(), any(), any(), any(), any(), any(), any(), any(), any()) } answers { bench.disk.path }
            coEvery { discoverSavePathChecked(any(), any(), any(), any(), any(), any(), any(), any()) } answers {
                if (bench.disk.exists()) SaveLookup.Found(bench.disk.path) else SaveLookup.Absent
            }
        }
    ).also {
        bench.parts.copyTo(it)
        it.build<ServerInventoryReader>()
        it.build<ActiveSaveDiskJudge>()
        it.build<SaveSyncOrchestrator>()
    }

    suspend fun delete() = parts().build<DeleteGameUseCase>()(GAME)

    suspend fun removeFilesOfPlatform() =
        parts().build<DeleteGameUseCase>().removeLocalFiles(checkNotNull(games.getById(GAME)).platformId)

    suspend fun rom() = File(checkNotNull(games.getById(GAME)?.localPath))

    suspend fun downloadAgain(rom: File) {
        rom.parentFile.mkdirs()
        rom.writeText("game")
        games.update(checkNotNull(games.getById(GAME)).copy(localPath = rom.path))
    }

    /**
     * Makes the version in play one RomM has not received, with its upload in the queue.
     */
    suspend fun playedOffline(channel: String?, pinned: Boolean): SaveCacheEntity {
        val unsent = checkNotNull(bench.slots.getActiveRow(GAME)).copy(rommSaveId = null)
        bench.db.saveCacheDao().update(unsent)
        if (bench.sent.isNotEmpty()) bench.sent.removeLast()
        queue(channel, unsent.id.takeIf { pinned })
        return unsent
    }

    suspend fun queue(channel: String?, cacheId: Long?) {
        bench.db.pendingSyncQueueDao().insert(
            PendingSyncQueueEntity(
                gameId = GAME, rommId = 100, syncType = SyncType.SAVE_FILE, priority = SyncPriority.SAVE_FILE,
                payloadJson = codec.encode(SaveFilePayload(emulatorId = EMULATOR, channelName = channel)),
                cacheId = cacheId
            )
        )
    }

    suspend fun queued() = bench.db.pendingSyncQueueDao().getByGameId(GAME).count { it.syncType == SyncType.SAVE_FILE }

    suspend fun isWaiting(version: SaveCacheEntity) =
        checkNotNull(bench.db.saveCacheDao().getById(version.id)).needsRemoteSync
}
