package com.nendo.argosy.platform

import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

class GameStopSignalTest {

    private val started = mutableListOf<Process>()

    private fun launch(vararg command: String): Process =
        ProcessBuilder(*command).redirectErrorStream(true).redirectOutput(ProcessBuilder.Redirect.DISCARD).start()
            .also { started += it }

    @AfterTest
    fun cleanUp() {
        started.forEach { process ->
            process.descendants().forEach { it.destroyForcibly() }
            process.destroyForcibly()
        }
    }

    @Test
    fun readsTheAppIdOfAFlatpakRunCommand() {
        assertEquals("org.ppsspp.PPSSPP", GameStopSignal.flatpakAppId(listOf("flatpak", "run", "org.ppsspp.PPSSPP", "/roms/a.iso")))
        assertEquals("org.ppsspp.PPSSPP", GameStopSignal.flatpakAppId(listOf("flatpak", "run", "--branch=stable", "org.ppsspp.PPSSPP")))
        assertNull(GameStopSignal.flatpakAppId(listOf("/usr/bin/mgba", "/roms/a.gba")))
        assertNull(GameStopSignal.flatpakAppId(listOf("flatpak", "info", "org.ppsspp.PPSSPP")))
    }

    @Test
    fun picksOnlyTheMatchingAppsPids() {
        val ps = "org.ppsspp.PPSSPP   4242\nio.github.other  77\norg.ppsspp.PPSSPP 4243\n\n"
        assertEquals(listOf(4242L, 4243L), GameStopSignal.appPids("org.ppsspp.PPSSPP", ps))
        assertEquals(emptyList(), GameStopSignal.appPids("org.libretro.RetroArch", ps))
    }

    @Test
    fun aFlatpakGameIsSignalledByItsOwnPidAndTheLauncherIsLeftAlone() {
        val launcher = launch("sleep", "30")
        val commands = mutableListOf<List<String>>()
        val stop = GameStopSignal(sandboxed = true) { command ->
            commands += command
            if (command.getOrNull(1) == "ps") "org.ppsspp.PPSSPP 4242\n" else ""
        }

        val result = stop.quit(launcher, listOf("flatpak", "run", "org.ppsspp.PPSSPP", "/roms/a.iso"), waitMs = 300)

        assertEquals(GameStopSignal.Result.STILL_RUNNING, result)
        assertTrue(launcher.isAlive)
        assertEquals(listOf("kill", "-TERM", "4242"), commands.last())
    }

    @Test
    fun aFlatpakGameThatIsNotFoundIsNotSignalledAtAll() {
        val launcher = launch("sleep", "30")
        val commands = mutableListOf<List<String>>()
        val stop = GameStopSignal(sandboxed = true) { command -> commands += command; "" }

        val result = stop.quit(launcher, listOf("flatpak", "run", "org.ppsspp.PPSSPP"), waitMs = 300)

        assertEquals(GameStopSignal.Result.STILL_RUNNING, result)
        assertTrue(launcher.isAlive)
        assertFalse(commands.any { it.firstOrNull() == "kill" })
    }

    @Test
    fun aGameThatIgnoresTermStaysTrackedAndIsNeverKilled() {
        val game = launch("sh", "-c", "trap '' TERM; while :; do sleep 1; done")
        val stop = GameStopSignal(sandboxed = false) { null }

        val result = stop.quit(game, listOf("sh"), waitMs = 500)

        assertEquals(GameStopSignal.Result.STILL_RUNNING, result)
        assertTrue(game.isAlive)
    }

    @Test
    fun aGameThatClosesOnTermIsReportedExited() {
        val game = launch("sleep", "30")
        val stop = GameStopSignal(sandboxed = false) { null }

        assertEquals(GameStopSignal.Result.EXITED, stop.quit(game, listOf("sleep"), waitMs = 5_000))
        assertFalse(game.isAlive)
    }

    @Test
    fun aGameThatAlreadyExitedIsNotRunning() {
        val game = launch("true").also { it.waitFor() }
        val stop = GameStopSignal(sandboxed = false) { null }

        assertEquals(GameStopSignal.Result.NOT_RUNNING, stop.quit(game, listOf("true"), waitMs = 100))
    }
}
