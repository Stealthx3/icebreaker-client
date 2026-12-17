package com.nendo.argosy.data.emulator

import com.nendo.argosy.data.storage.DesktopFileAccessLayer
import java.io.File
import kotlin.io.path.createTempDirectory
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class RetroArchHostLayoutTest {
    private val home = System.getProperty("user.home")
    private val parser = RetroArchConfigParser(DesktopFileAccessLayer())

    @Test
    fun flatpakConfigIsSearchedFirst() {
        val paths = RetroArchHostLayout.configPaths("", emptyList())
        assertEquals("$home/.var/app/org.libretro.RetroArch/config/retroarch/retroarch.cfg", paths.first())
        assertTrue("$home/.config/retroarch/retroarch.cfg" in paths)
    }

    @Test
    fun homeRelativePathsExpand() {
        assertEquals("$home/.config/retroarch/saves", RetroArchHostLayout.expandPath("~/.config/retroarch/saves"))
        assertEquals("/srv/saves", RetroArchHostLayout.expandPath("/srv/saves"))
    }

    @Test
    fun linuxConfigResolvesToItsSaveFolder() {
        val cfg = File.createTempFile("retroarch", ".cfg")
        try {
            cfg.writeText(
                """
                savefile_directory = "~/.var/app/org.libretro.RetroArch/config/retroarch/saves"
                savefiles_in_content_dir = "false"
                sort_savefiles_enable = "false"
                sort_savefiles_by_content_enable = "false"
                libretro_path = "~/.var/app/org.libretro.RetroArch/config/retroarch/cores/snes9x_libretro.so"
                """.trimIndent()
            )
            val config = parser.parseFile(cfg)
            assertEquals("snes9x", config.lastLoadedCore)
            val paths = parser.resolveSavePathsWithConfig(config, "snes", "snes9x")
            assertEquals("$home/.var/app/org.libretro.RetroArch/config/retroarch/saves", paths.first())
        } finally {
            cfg.delete()
        }
    }

    @Test
    fun beforeRetroArchsFirstRunSavesAndStatesGoIntoTheCoreFolder() {
        val root = createTempDirectory("retroarch-fresh").toFile()
        try {
            assertEquals(
                listOf("$root/saves/Gambatte"),
                parser.resolveSavePathsWithConfig(null, "gb", "gambatte", basePathOverride = "$root/saves")
            )
            assertEquals(
                listOf("$root/states/Gambatte"),
                parser.resolveStatePathsWithConfig(null, "gb", "gambatte", basePathOverride = "$root/states")
            )
        } finally {
            root.deleteRecursively()
        }
    }

    @Test
    fun aConfigThatDoesNotSayFollowsRetroArchsDefault() {
        val cfg = File.createTempFile("retroarch", ".cfg")
        try {
            cfg.writeText("savefile_directory = \"/srv/saves\"")
            assertEquals(
                "/srv/saves/Gambatte",
                parser.resolveSavePathsWithConfig(parser.parseFile(cfg), "gb", "gambatte").first()
            )
        } finally {
            cfg.delete()
        }
    }

    @Test
    fun everyCoreSortsIntoTheFolderItReports() {
        mapOf(
            "gambatte" to "Gambatte", "mgba" to "mGBA", "snes9x" to "Snes9x", "fceumm" to "FCEUmm", "melonds" to "melonDS",
            "cap32" to "cap32", "gw" to "Game & Watch", "mednafen_psx_hw" to "Beetle PSX HW"
        ).forEach { (core, folder) -> assertEquals(folder, EmulatorRegistry.getRetroArchSaveDirName(core)) }
        val known = RetroArchCoreFolders.byCoreId.keys
        val offered = listOf("gb", "gbc", "gba", "nes", "snes", "n64", "psx", "genesis", "saturn", "nds", "arcade")
            .flatMap { EmulatorRegistry.getSelectableCores(it, isBuiltIn = false) }.map { it.id }.toSet()
        assertEquals(emptySet(), offered - known - setOf("armgba", "mamemess", "armsx2"))
    }

    @Test
    fun aFolderSpelledDifferentlyIsNotTheCoresFolder() {
        val root = createTempDirectory("retroarch-case").toFile()
        try {
            File(root, "saves/gambatte").mkdirs()
            assertEquals(
                listOf("$root/saves/Gambatte"),
                parser.resolveSavePathsWithConfig(null, "gb", "gambatte", basePathOverride = "$root/saves")
            )
        } finally {
            root.deleteRecursively()
        }
    }
}
