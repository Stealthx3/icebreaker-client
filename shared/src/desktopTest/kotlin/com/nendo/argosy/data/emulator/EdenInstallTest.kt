package com.nendo.argosy.data.emulator

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull

class EdenInstallTest {
    private val home = "/home/pat"
    private val eden = assertNotNull(LinuxEmulators.byId("eden"))

    private fun rootWith(inventory: HostInventory): String? =
        EdenInstall.rootFor(LinuxEmulators.findInstall(eden, inventory, "$home/Applications"), home)

    @Test
    fun flatpakEdenUsesItsSandboxDataFolder() {
        val inventory = HostInventory(mapOf(EdenInstall.FLATPAK_ID to "0.1"), emptyMap(), emptyList())
        assertEquals("$home/.var/app/dev.eden_emu.eden/data/eden", rootWith(inventory))
    }

    @Test
    fun anEdenAppImageUsesTheXdgDataFolder() {
        val inventory = HostInventory(emptyMap(), emptyMap(), listOf("$home/Applications/Eden-Linux-x86_64.AppImage"))
        assertEquals("$home/.local/share/eden", rootWith(inventory))
    }

    @Test
    fun anEdenOnThePathUsesTheXdgDataFolder() {
        val inventory = HostInventory(emptyMap(), mapOf("eden" to "/usr/bin/eden"), emptyList())
        assertEquals("$home/.local/share/eden", rootWith(inventory))
    }

    @Test
    fun noEdenMeansNoDataRoot() {
        assertNull(rootWith(HostInventory(emptyMap(), emptyMap(), emptyList())))
    }
}
