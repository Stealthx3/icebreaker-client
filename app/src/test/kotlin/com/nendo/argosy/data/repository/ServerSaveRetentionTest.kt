package com.nendo.argosy.data.repository

import com.nendo.argosy.data.remote.romm.RomMSave
import org.junit.Assert.assertEquals
import org.junit.Test

class ServerSaveRetentionTest {
    private fun save(id: Long, device: String?, minute: Int) = RomMSave(
        id = id,
        romId = 1L,
        userId = 1L,
        fileName = "save.srm",
        updatedAt = "2026-12-16T10:%02d:00Z".format(minute),
        slot = "autosave",
        originDeviceId = device
    )

    @Test
    fun `the last save of every other device outlives the limit`() {
        val saves = listOf(save(1, "deck", 1), save(2, "deck", 2), save(3, "phone", 3), save(4, null, 4)) +
            (5L..14L).map { save(it, "me", it.toInt()) }

        assertEquals(listOf(1L), ServerSaveRetention.removable(saves, "me", limit = 10, keepIds = emptySet()))
    }

    @Test
    fun `a locked version outlives the limit`() {
        val saves = (1L..13L).map { save(it, "me", it.toInt()) }

        assertEquals(setOf(1L, 3L), ServerSaveRetention.removable(saves, "me", limit = 10, keepIds = setOf(2L)).toSet())
    }

    @Test
    fun `nothing goes while the slot is within the limit`() {
        val saves = (1L..10L).map { save(it, "me", it.toInt()) }

        assertEquals(emptyList<Long>(), ServerSaveRetention.removable(saves, "me", limit = 10, keepIds = emptySet()))
    }
}
