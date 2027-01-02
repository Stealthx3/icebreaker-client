package com.nendo.argosy.data.sync

import com.nendo.argosy.data.remote.romm.RomMApi
import com.nendo.argosy.data.remote.romm.RomMCapabilities
import com.nendo.argosy.data.remote.romm.RomMSave
import com.nendo.argosy.data.repository.SaveSyncApiClient
import io.mockk.coEvery
import io.mockk.every
import io.mockk.mockk
import java.security.MessageDigest
import retrofit2.Response

/**
 * RomM's list of the saves [bench] has sent: all but those in [gone], with the hashes in
 * [changed] in place of the real ones.
 */
class SlotServer(private val bench: SlotBench) {
    var answer: () -> Response<List<RomMSave>> = { Response.success(saves()) }
    var gone = emptySet<Long>()
    var changed = emptyMap<Long, String?>()
    var trustsHash = true

    val api = mockk<RomMApi>(relaxed = true) {
        coEvery { getSavesByRom(any()) } answers { answer() }
        coEvery { getStatesByRom(any()) } returns Response.success(emptyList())
    }
    val client = mockk<SaveSyncApiClient>(relaxed = true) {
        every { getApi() } returns api
        every { getCapabilities() } answers { RomMCapabilities.NONE.copy(trustsServerHash = trustsHash) }
    }

    private fun saves(): List<RomMSave> = bench.sent.mapIndexed { index, sent ->
        val id = 101L + index
        RomMSave(
            id = id, romId = 100, userId = 1, fileName = "Harbor.srm", updatedAt = "2026-12-01T00:00:00Z", slot = sent.slot,
            contentHash = if (id in changed) changed[id] else md5(sent.content)
        )
    }.filter { it.id !in gone }

    fun md5(text: String): String =
        MessageDigest.getInstance("MD5").digest(text.toByteArray()).joinToString("") { "%02x".format(it) }
}
