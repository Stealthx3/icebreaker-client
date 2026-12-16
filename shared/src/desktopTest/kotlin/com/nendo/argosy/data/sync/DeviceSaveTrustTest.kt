package com.nendo.argosy.data.sync

import com.nendo.argosy.data.remote.romm.RomMDevice
import com.nendo.argosy.platform.syncClientVersion
import java.time.Instant
import kotlin.test.Test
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
}
