package com.nendo.argosy.domain.usecase.game

import com.nendo.argosy.data.repository.KeptVersions
import com.nendo.argosy.data.repository.SaveCacheRepository
import com.nendo.argosy.data.sync.SlotBench
import com.nendo.argosy.data.sync.SlotBench.Companion.GAME
import com.nendo.argosy.data.sync.SlotServer
import java.io.IOException
import kotlin.test.AfterTest
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlinx.coroutines.runBlocking
import okhttp3.ResponseBody.Companion.toResponseBody
import retrofit2.Response

class DeleteDownloadSavesTest {
    private val bench = SlotBench()
    private val server = SlotServer(bench)

    @BeforeTest
    fun setUp() = runBlocking {
        bench.open()
        bench.play("default 1")
        bench.newSlot("Second")
        repeat(SESSIONS) { bench.play("second ${it + 1}") }
    }

    @AfterTest
    fun tearDown() = bench.close()

    private val deletion = DeletionApp(bench, server)

    private suspend fun deleteDownload(): KeptVersions? = deletion.delete()

    private val everything = mapOf("autosave" to listOf("default 1"), "Second" to List(SESSIONS) { "second ${it + 1}" })

    @Test
    fun `versions RomM has cleaned up stay and the ones it still has go, but for the one in play`() = runBlocking {
        server.gone = setOf(102, 103)

        assertEquals(KeptVersions(saves = 2), deleteDownload())
        assertEquals(mapOf("Second" to listOf("second 1", "second 2", "second 12")), bench.versions())
    }

    @Test
    fun `everything stays when RomM cannot be reached`() = runBlocking {
        server.answer = { throw IOException("no route to host") }

        assertEquals(KeptVersions(saves = 1 + SESSIONS, serverAnswered = false), deleteDownload())

        assertEquals(everything, bench.versions())
    }

    @Test
    fun `everything stays when RomM answers with an error`() = runBlocking {
        server.answer = { Response.error(404, "".toResponseBody(null)) }

        deleteDownload()

        assertEquals(everything, bench.versions())
    }

    @Test
    fun `a version stays when RomM holds another save or no hash under its number`() = runBlocking {
        server.changed = mapOf(101L to server.md5("someone else's"), 102L to null)

        deleteDownload()

        assertEquals(mapOf("autosave" to listOf("default 1"), "Second" to listOf("second 1", "second 12")), bench.versions())
    }

    @Test
    fun `everything stays when the server's hashes cannot be relied on`() = runBlocking {
        server.trustsHash = false

        deleteDownload()

        assertEquals(everything, bench.versions())
    }

    @Test
    fun `locked and archived versions stay also when RomM has them`() = runBlocking {
        val rows = bench.db.saveCacheDao().getByGame(GAME).sortedBy { it.id }
        bench.db.saveCacheDao().update(rows[1].copy(isLocked = true))
        bench.db.saveCacheDao().update(rows[2].copy(channelName = null))

        deleteDownload()

        assertEquals(mapOf("Second" to listOf("second 1", "second 12"), "no slot" to listOf("second 2")), bench.versions())
    }

    @Test
    fun `resetting the save cache follows the same rule`() = runBlocking {
        server.gone = setOf(102, 103)

        val kept = deletion.parts().build<SaveCacheRepository>().resetSaveCache()

        assertEquals(2, kept?.saves)
        assertEquals(mapOf("Second" to listOf("second 1", "second 2", "second 12")), bench.versions())
    }

    private companion object {
        const val SESSIONS = 12
    }
}
