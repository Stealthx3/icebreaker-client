package com.nendo.argosy.data.emulator

import com.nendo.argosy.platform.HostShell
import com.nendo.argosy.platform.PlatformContext

actual object EdenInstall {
    const val FLATPAK_ID = "dev.eden_emu.eden"

    actual fun dataRoot(context: PlatformContext): String? {
        val eden = LinuxEmulators.byId("eden") ?: return null
        val output = HostShell.runScript(LinuxEmulators.INVENTORY_SCRIPT, eden.binaries) ?: return null
        val (home, inventory) = LinuxEmulators.parseInventory(output)
        return rootFor(LinuxEmulators.findInstall(eden, inventory, "$home/Applications"), home)
    }

    fun rootFor(install: LinuxInstall?, home: String): String? = when (install?.kind) {
        LinuxInstallKind.FLATPAK -> "$home/.var/app/$FLATPAK_ID/data/eden"
        LinuxInstallKind.APPIMAGE, LinuxInstallKind.NATIVE -> "$home/.local/share/eden"
        null -> null
    }
}
