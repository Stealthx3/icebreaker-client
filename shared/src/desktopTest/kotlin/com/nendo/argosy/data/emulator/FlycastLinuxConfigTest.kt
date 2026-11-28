package com.nendo.argosy.data.emulator

import com.nendo.argosy.data.emulator.savepath.FlycastStandaloneConfig
import kotlin.test.Test
import kotlin.test.assertTrue

class FlycastLinuxConfigTest {

    @Test
    fun nativeFlycastReadsTheConfigFromXdgConfig() {
        val paths = FlycastStandaloneConfig.configPaths("/srv/user/.local/share/flycast")
        assertTrue("/srv/user/.config/flycast/emu.cfg" in paths)
    }

    @Test
    fun flatpakFlycastReadsTheConfigFromItsConfigFolder() {
        val paths = FlycastStandaloneConfig.configPaths("/srv/user/.var/app/org.flycast.Flycast/data/flycast")
        assertTrue("/srv/user/.var/app/org.flycast.Flycast/config/flycast/emu.cfg" in paths)
    }

    @Test
    fun androidKeepsTheConfigBesideTheDataFolder() {
        val paths = FlycastStandaloneConfig.configPaths("/storage/emulated/0/Flycast/data")
        assertTrue(paths == listOf("/storage/emulated/0/Flycast/emu.cfg"))
    }
}
