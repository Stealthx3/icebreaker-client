package com.nendo.argosy.data.emulator

import com.nendo.argosy.platform.HostShell
import com.nendo.argosy.platform.PlatformContext

actual object EdenInstall {
    const val FLATPAK_ID = "dev.eden_emu.eden"

    actual fun dataRoot(context: PlatformContext): String? {
        val home = System.getProperty("user.home")
        val found = HostShell.runScript(DETECT, emptyList()).orEmpty().lines()
        return when {
            "flatpak" in found -> "$home/.var/app/$FLATPAK_ID/data/eden"
            "native" in found -> "$home/.local/share/eden"
            else -> null
        }
    }

    private val DETECT = """
        flatpak info $FLATPAK_ID >/dev/null 2>&1 && echo flatpak
        command -v eden >/dev/null 2>&1 && echo native
        true
    """.trimIndent()
}
