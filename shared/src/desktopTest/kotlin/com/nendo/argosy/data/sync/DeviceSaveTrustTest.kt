package com.nendo.argosy.data.sync

import com.nendo.argosy.data.remote.romm.RomMDevice
import com.nendo.argosy.data.remote.romm.RomMSave
import com.nendo.argosy.platform.syncClientVersion
import java.time.Instant
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class DeviceSaveTrustTest {
    private val uploaded = Instant.parse("2026-12-16T13:43:19Z")

    private fun device(name: String, version: String) =
        RomMDevice(id = "a", name = name, platform = "android", client = "argosy", clientVersion = version)

    @Test
    fun anOlderIceBreakerIsNeverTakenUnasked() {
        assertTrue(DeviceSaveTrust.distrusts(device("desktop Linux", "2.31.0"), uploaded, fixedSince = null))
    }

    @Test
    fun whatAFixedIceBreakerUploadedBeforeItWasSeenFixedIsAskedAbout() {
        val fixed = device("desktop Linux", syncClientVersion("2.31.0"))
        assertTrue(DeviceSaveTrust.distrusts(fixed, uploaded, fixedSince = null))
        assertTrue(DeviceSaveTrust.distrusts(fixed, uploaded, fixedSince = uploaded.plusSeconds(60)))
        assertFalse(DeviceSaveTrust.distrusts(fixed, uploaded, fixedSince = uploaded.minusSeconds(60)))
    }

    @Test
    fun otherDevicesSyncAsBefore() {
        assertFalse(DeviceSaveTrust.distrusts(device("Google Pixel 9", "3.5.0"), uploaded, fixedSince = null))
    }

    private fun save(id: Long, minute: Int, slot: String = "autosave") = RomMSave(
        id = id, romId = 1L, userId = 1L, fileName = "s.srm", updatedAt = "2026-12-16T10:${minute.toString().padStart(2, '0')}:00Z", slot = slot
    )

    @Test
    fun everyVersionSinceOursCounts() {
        val all = listOf(save(1, 1), save(2, 2), save(3, 3), save(4, 4), save(5, 3, "other"), save(6, 6))
        assertEquals(listOf(3L, 4L), DeviceSaveTrust.leadingTo(all[3], all, ownServerSaveId = 2L).map { it.id })
        assertEquals(listOf(1L, 2L, 3L, 4L), DeviceSaveTrust.leadingTo(all[3], all, ownServerSaveId = 99L).map { it.id })
        assertEquals(listOf(4L), DeviceSaveTrust.leadingTo(all[3], all, ownServerSaveId = null).map { it.id })
    }
}
