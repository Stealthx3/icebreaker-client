package com.nendo.argosy.data.repository

import android.content.Context
import com.nendo.argosy.data.local.entity.StateCacheEntity
import com.nendo.argosy.data.preferences.SyncPreferencesRepository
import com.nendo.argosy.data.remote.romm.RomMApi
import com.nendo.argosy.data.remote.romm.RomMState
import io.mockk.coEvery
import io.mockk.coVerify
import io.mockk.every
import io.mockk.mockk
import kotlinx.coroutines.test.runTest
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import java.time.Instant

class StateUploadInPlaceTest {

    @get:Rule
    val temp = TemporaryFolder()

    private val api = mockk<RomMApi>()
    private val preferences = mockk<SyncPreferencesRepository>(relaxed = true)
    private lateinit var manager: StateCacheManager

    @Before
    fun setUp() {
        val context = mockk<Context>(relaxed = true) { every { filesDir } returns temp.root }
        manager = StateCacheManager(
            context = context,
            gameDao = mockk(relaxed = true) { coEvery { getById(any()) } returns null },
            stateCacheDao = mockk(relaxed = true),
            stateTombstoneDao = mockk(relaxed = true),
            saveCacheDao = mockk(relaxed = true),
            saveSyncDao = mockk(relaxed = true),
            pendingSyncQueueDao = mockk(relaxed = true),
            emulatorSaveConfigDao = mockk(relaxed = true),
            preferencesRepository = mockk(relaxed = true),
            syncPreferencesRepository = preferences,
            coreVersionExtractor = mockk(relaxed = true),
            retroArchConfigParser = mockk(relaxed = true),
            retroArchPathResolver = mockk(relaxed = true),
            libretroStatePathResolver = mockk(relaxed = true),
            saveSyncApiClient = mockk(relaxed = true),
            payloadCodec = mockk(relaxed = true),
            attributionRepository = mockk(relaxed = true),
            stateOwnershipTracker = mockk(relaxed = true)
        )
        manager.createsOwnStates = true
        File(temp.root, "state_cache/s.state1").apply { parentFile?.mkdirs(); writeText("progress") }
        coEvery { api.uploadState(any(), any(), any(), any()) } returns retrofit2.Response.success(server(81L, SEEN))
        coEvery { api.updateState(any(), any(), any()) } returns retrofit2.Response.success(server(80L, SEEN))
    }

    private fun server(id: Long, at: String) = RomMState(id = id, romId = 1L, userId = 1L, fileName = "s.state1", updatedAt = at)

    private suspend fun upload(own: Boolean, serverUpdatedAt: String) {
        coEvery { preferences.isOwnServerState(80L) } returns own
        coEvery { api.getState(80L) } returns retrofit2.Response.success(server(80L, serverUpdatedAt))
        val state = StateCacheEntity(
            id = 5L, gameId = 7L, platformSlug = "snes", emulatorId = "retroarch", slotNumber = 1, cachedAt = Instant.EPOCH,
            stateSize = 8L, cachePath = "s.state1", rommSaveId = 80L, serverUpdatedAt = Instant.parse(SEEN)
        )
        manager.uploadStateToRomM(state, 1L, "Game", api)
    }

    @Test
    fun `a state this device made and nobody changed is updated`() = runTest {
        upload(own = true, serverUpdatedAt = SEEN)

        coVerify(exactly = 1) { api.updateState(80L, any(), any()) }
        coVerify(exactly = 0) { api.uploadState(any(), any(), any(), any()) }
    }

    @Test
    fun `a state from another device is left alone and ours becomes a new one`() = runTest {
        upload(own = false, serverUpdatedAt = SEEN)

        coVerify(exactly = 0) { api.updateState(any(), any(), any()) }
        coVerify(exactly = 1) { preferences.addOwnServerState(81L) }
    }

    @Test
    fun `our state another device has since changed is left alone`() = runTest {
        upload(own = true, serverUpdatedAt = "2026-12-16T11:00:00Z")

        coVerify(exactly = 0) { api.updateState(any(), any(), any()) }
        coVerify(exactly = 1) { api.uploadState(any(), any(), any(), any()) }
    }

    private companion object {
        const val SEEN = "2026-12-16T10:00:00Z"
    }
}
