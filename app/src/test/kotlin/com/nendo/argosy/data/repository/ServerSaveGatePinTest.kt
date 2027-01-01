package com.nendo.argosy.data.repository

import com.nendo.argosy.data.local.dao.SaveSyncDao
import com.nendo.argosy.data.local.entity.SaveCacheEntity
import com.nendo.argosy.data.local.entity.SaveSyncEntity
import com.nendo.argosy.data.preferences.SyncPreferencesRepository
import io.mockk.coEvery
import io.mockk.mockk
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import java.time.Instant

class ServerSaveGatePinTest {

    private val gameId = 32831L
    private val romPath = "/roms/psx/Tony Hawk's Pro Skater 2 (USA).chd"
    private val romChannel = "Tony Hawk's Pro Skater 2 (USA)"
    private val oldServerTime = Instant.parse("2026-03-05T05:23:04Z")

    private val saveSyncDao: SaveSyncDao = mockk()
    private val activeSaves: ActiveSaveRepository = mockk()
    private val prefs: SyncPreferencesRepository = mockk()
    private val gate = ServerSaveGate(activeSaves, saveSyncDao, prefs)

    private fun row(channel: String, pinned: Boolean) = SaveSyncEntity(
        gameId = gameId,
        rommId = 8615,
        emulatorId = "argosy",
        channelName = channel,
        syncStatus = SaveSyncEntity.STATUS_SERVER_NEWER,
        userSelectedRestorePoint = pinned
    )

    private fun given(rows: List<SaveSyncEntity>, activeAt: Instant? = null, emptySlot: String? = null) {
        coEvery { prefs.getRommUserId() } returns 1L
        coEvery { activeSaves.getActiveChannel(gameId) } returns emptySlot
        coEvery { saveSyncDao.getByGame(gameId, 1L) } returns rows
        coEvery { activeSaves.getActiveRow(gameId) } returns activeAt?.let {
            SaveCacheEntity(id = 7L, gameId = gameId, emulatorId = "argosy", cachedAt = it, saveSize = 1, cachePath = "x", channelName = "autosave")
        }
    }

    @Test
    fun `a restore point in autosave holds the ROM-named slot that shares its bucket`() = runBlocking {
        given(listOf(row("autosave", pinned = true), row(romChannel, pinned = false)))

        val hold = gate.holdFor(gameId, romPath, romChannel, oldServerTime)

        assertEquals(ServerSaveHold.PinnedRestorePoint("autosave"), hold)
    }

    @Test
    fun `a restore point holds even when the server time is unknown and no save is active`() = runBlocking {
        given(listOf(row("autosave", pinned = true)))

        assertEquals(ServerSaveHold.PinnedRestorePoint("autosave"), gate.holdFor(gameId, romPath, "autosave", null))
    }

    @Test
    fun `a restore point in another slot does not hold this one`() = runBlocking {
        given(listOf(row("Boss rush", pinned = true)))

        assertNull(gate.holdFor(gameId, romPath, "autosave", Instant.parse("2026-11-01T00:00:00Z")))
    }

    @Test
    fun `without a restore point a newer server save is let through`() = runBlocking {
        given(listOf(row("autosave", pinned = false)), activeAt = Instant.parse("2026-10-27T01:42:39Z"))

        assertNull(gate.holdFor(gameId, romPath, "autosave", Instant.parse("2026-11-01T00:00:00Z")))
    }

    @Test
    fun `a new empty slot holds a newer server save of the default slot, under each of its names`() = runBlocking {
        given(emptyList(), emptySlot = "Second")
        val newer = Instant.parse("2026-11-01T00:00:00Z")

        assertEquals(ServerSaveHold.InactiveSlot("Second"), gate.holdFor(gameId, romPath, "autosave", newer))
        assertEquals(ServerSaveHold.InactiveSlot("Second"), gate.holdFor(gameId, romPath, null, newer))
        assertEquals(ServerSaveHold.InactiveSlot("Second"), gate.holdFor(gameId, romPath, romChannel, null))
    }

    @Test
    fun `an empty slot lets its own server save through`() = runBlocking {
        given(emptyList(), emptySlot = "Second")

        assertNull(gate.holdFor(gameId, romPath, "Second", Instant.parse("2026-11-01T00:00:00Z")))
    }

    @Test
    fun `a game without a save or a slot takes any server save`() = runBlocking {
        given(emptyList())

        assertNull(gate.holdFor(gameId, romPath, "autosave", Instant.parse("2026-11-01T00:00:00Z")))
        assertNull(gate.holdFor(gameId, romPath, "Second", Instant.parse("2026-11-01T00:00:00Z")))
    }

    private suspend fun inPlay(channel: String?, activeChannel: String?, registered: String? = null): Boolean {
        val caches = mockk<com.nendo.argosy.data.local.dao.SaveCacheDao>()
        val channels = mockk<com.nendo.argosy.data.local.dao.SaveChannelDao>()
        coEvery { caches.getActive(any(), any()) } returns com.nendo.argosy.data.local.entity.SaveCacheEntity(
            id = 1L, gameId = 1L, emulatorId = "mgba", cachedAt = java.time.Instant.EPOCH, saveSize = 1L, cachePath = "a", channelName = activeChannel
        )
        coEvery { channels.getActiveChannel(any(), any()) } returns registered
        return ActiveSaveRepository(caches, channels, mockk(relaxed = true)).isInPlay(1L, channel, "/roms/Harbor.gba")
    }

    @Test
    fun `a slot is in play under each of its names and no other slot is`() = runBlocking {
        assertEquals(true, inPlay(null, "autosave"))
        assertEquals(true, inPlay("autosave", "Harbor"))
        assertEquals(true, inPlay("Harbor", "autosave"))
        assertEquals(true, inPlay("Second", "Second"))
        assertEquals(true, inPlay("autosave", null, registered = "Second"))
        assertEquals(false, inPlay("autosave", "Second"))
        assertEquals(false, inPlay("Second", "autosave"))
    }
}
