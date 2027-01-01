package com.nendo.argosy.domain.usecase.game

import com.nendo.argosy.data.remote.romm.RomMApi
import com.nendo.argosy.data.remote.romm.RomMCapabilities
import com.nendo.argosy.data.remote.romm.RomMSave
import com.nendo.argosy.data.repository.GameRepository
import com.nendo.argosy.data.repository.KeptVersions
import com.nendo.argosy.data.repository.SaveCacheRepository
import com.nendo.argosy.data.repository.SaveSyncApiClient
import com.nendo.argosy.data.repository.ServerInventoryReader
import com.nendo.argosy.data.repository.SteamRepository
import com.nendo.argosy.data.sync.Assembly
import com.nendo.argosy.data.sync.SlotBench
import com.nendo.argosy.data.sync.SlotBench.Companion.GAME
import io.mockk.coEvery
import io.mockk.every
import io.mockk.mockk
import java.io.File
import java.io.IOException
import java.security.MessageDigest
import kotlin.test.AfterTest
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlinx.coroutines.runBlocking
import okhttp3.ResponseBody.Companion.toResponseBody
import retrofit2.Response

class DeleteDownloadSavesTest {
    private val bench = SlotBench()
    private var answer: () -> Response<List<RomMSave>> = { Response.success(listAfterCleanUp()) }
    private var gone = emptySet<Long>()
    private var changed = emptyMap<Long, String?>()
    private var trustsHash = true

    private val api = mockk<RomMApi>(relaxed = true) {
        coEvery { getSavesByRom(100) } answers { answer() }
        coEvery { getStatesByRom(100) } returns Response.success(emptyList())
    }
    private val client = mockk<SaveSyncApiClient>(relaxed = true) {
        every { getApi() } returns api
        every { getCapabilities() } answers { RomMCapabilities.NONE.copy(trustsServerHash = trustsHash) }
    }

    @BeforeTest
    fun setUp() = runBlocking {
        bench.open()
        bench.play("default 1")
        bench.newSlot("Second")
        repeat(SESSIONS) { bench.play("second ${it + 1}") }
    }

    @AfterTest
    fun tearDown() = bench.close()

    private fun listAfterCleanUp(): List<RomMSave> = bench.sent.mapIndexed { index, sent ->
        val id = 101L + index
        RomMSave(
            id = id, romId = 100, userId = 1, fileName = "Harbor.srm", updatedAt = "2026-12-01T00:00:00Z", slot = sent.slot,
            contentHash = if (id in changed) changed[id] else md5(sent.content)
        )
    }.filter { it.id !in gone }

    private fun md5(text: String): String =
        MessageDigest.getInstance("MD5").digest(text.toByteArray()).joinToString("") { "%02x".format(it) }

    private fun app(): Assembly = Assembly(
        client, bench.db, bench.db.stateCacheDao(),
        mockk<GameRepository>(relaxed = true) { coEvery { getDownloadDirForPlatformId(any()) } returns File("/nowhere") },
        mockk<SteamRepository>(relaxed = true)
    ).also {
        bench.parts.copyTo(it)
        it.build<ServerInventoryReader>()
    }

    private suspend fun deleteDownload(): KeptVersions? = app().build<DeleteGameUseCase>()(GAME)

    private val everything = mapOf("autosave" to listOf("default 1"), "Second" to List(SESSIONS) { "second ${it + 1}" })

    @Test
    fun `versions RomM has cleaned up stay and the ones it still has go`() = runBlocking {
        gone = setOf(102, 103)

        assertEquals(KeptVersions(saves = 2), deleteDownload())
        assertEquals(mapOf("Second" to listOf("second 1", "second 2")), bench.versions())
    }

    @Test
    fun `everything stays when RomM cannot be reached`() = runBlocking {
        answer = { throw IOException("no route to host") }

        deleteDownload()

        assertEquals(everything, bench.versions())
    }

    @Test
    fun `everything stays when RomM answers with an error`() = runBlocking {
        answer = { Response.error(404, "".toResponseBody(null)) }

        deleteDownload()

        assertEquals(everything, bench.versions())
    }

    @Test
    fun `a version stays when RomM holds another save or no hash under its number`() = runBlocking {
        changed = mapOf(101L to md5("someone else's"), 102L to null)

        deleteDownload()

        assertEquals(mapOf("autosave" to listOf("default 1"), "Second" to listOf("second 1")), bench.versions())
    }

    @Test
    fun `everything stays when the server's hashes cannot be relied on`() = runBlocking {
        trustsHash = false

        deleteDownload()

        assertEquals(everything, bench.versions())
    }

    @Test
    fun `locked and archived versions stay also when RomM has them`() = runBlocking {
        val rows = bench.db.saveCacheDao().getByGame(GAME).sortedBy { it.id }
        bench.db.saveCacheDao().update(rows[1].copy(isLocked = true))
        bench.db.saveCacheDao().update(rows[2].copy(channelName = null))

        deleteDownload()

        assertEquals(mapOf("Second" to listOf("second 1"), "no slot" to listOf("second 2")), bench.versions())
    }

    @Test
    fun `resetting the save cache follows the same rule`() = runBlocking {
        gone = setOf(102, 103)

        val kept = app().build<SaveCacheRepository>().resetSaveCache()

        assertEquals(2, kept?.saves)
        assertEquals(mapOf("Second" to listOf("second 1", "second 2")), bench.versions())
    }

    private companion object {
        const val SESSIONS = 12
    }
}
