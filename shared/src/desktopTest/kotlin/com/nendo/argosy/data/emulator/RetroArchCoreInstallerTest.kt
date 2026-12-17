package com.nendo.argosy.data.emulator

import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.File
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream
import kotlin.io.path.createTempDirectory
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertNull

class RetroArchCoreInstallerTest {

    private val dir: File = createTempDirectory("ra-cores").toFile()
    private val elf = byteArrayOf(0x7f, 'E'.code.toByte(), 'L'.code.toByte(), 'F'.code.toByte(), 2, 1, 1)

    @AfterTest
    fun tearDown() {
        dir.deleteRecursively()
    }

    @Test
    fun theUrlIsTheOneRetroArchsCoreUpdaterUses() {
        assertEquals(
            "https://buildbot.libretro.com/nightly/linux/x86_64/latest/snes9x_libretro.so.zip",
            RetroArchCoreInstaller.buildbotUrl("snes9x", "amd64"),
        )
        assertEquals(
            "https://buildbot.libretro.com/nightly/linux/aarch64/latest/mednafen_psx_hw_libretro.so.zip",
            RetroArchCoreInstaller.buildbotUrl("mednafen_psx_hw", "aarch64"),
        )
    }

    @Test
    fun aCoreNameThatCouldEscapeThePathIsRefused() {
        assertNull(RetroArchCoreInstaller.buildbotUrl("../snes9x", "amd64"))
        assertNull(RetroArchCoreInstaller.buildbotUrl("snes9x", "riscv64"))
    }

    @Test
    fun extractsTheCoreFromTheArchive() {
        val core = RetroArchCoreInstaller.extract(zip("snes9x_libretro.so" to elf), "snes9x", dir)
        assertEquals(File(dir, "snes9x_libretro.so"), core)
        assertContentEquals(elf, core.readBytes())
        assertFalse(File(dir, "snes9x_libretro.so.part").exists())
    }

    @Test
    fun refusesAnArchiveWithoutTheCoreOrWithSomethingElseInItsPlace() {
        assertFailsWith<IllegalStateException> {
            RetroArchCoreInstaller.extract(zip("other_libretro.so" to elf), "snes9x", dir)
        }
        assertFailsWith<IllegalStateException> {
            RetroArchCoreInstaller.extract(zip("snes9x_libretro.so" to "<html>".toByteArray()), "snes9x", dir)
        }
        assertFalse(File(dir, "snes9x_libretro.so").exists())
    }

    private fun zip(vararg entries: Pair<String, ByteArray>): ByteArrayInputStream {
        val bytes = ByteArrayOutputStream()
        ZipOutputStream(bytes).use { out ->
            entries.forEach { (name, data) ->
                out.putNextEntry(ZipEntry(name))
                out.write(data)
                out.closeEntry()
            }
        }
        return ByteArrayInputStream(bytes.toByteArray())
    }
}
