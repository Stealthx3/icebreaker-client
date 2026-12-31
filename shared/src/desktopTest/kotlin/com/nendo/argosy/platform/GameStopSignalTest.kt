package com.nendo.argosy.platform

import com.nendo.argosy.platform.GameStopSignal.HostProcess
import java.io.File
import java.util.UUID
import kotlin.io.path.createTempDirectory
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class GameStopSignalTest {

    private val dir = createTempDirectory("game-stop").toFile()
    private val started = mutableListOf<Process>()
    private val stop = GameStopSignal()

    private fun launch(id: String, vararg command: String): Process =
        ProcessBuilder(*command).redirectErrorStream(true).redirectOutput(ProcessBuilder.Redirect.DISCARD)
            .apply { GameStopSignal.assignment(id).split('=').let { (name, value) -> environment()[name] = value } }
            .start().also { started += it }

    private fun script(name: String, body: String): String =
        File(dir, name).apply { writeText("#!/bin/bash\n$body\n"); setExecutable(true) }.absolutePath

    private fun waitFor(what: String, check: () -> Boolean) {
        val end = System.currentTimeMillis() + 10_000
        while (!check()) {
            check(System.currentTimeMillis() < end) { "$what did not happen" }
            Thread.sleep(20)
        }
    }

    private fun savingGame(): String {
        val ready = File(dir, "ready")
        val save = File(dir, "save")
        return File(dir, "game.py").apply {
            writeText(
                "import signal,sys,time\n" +
                    "def bye(*a):\n    time.sleep(0.3); open('$save','w').write('saved'); sys.exit(0)\n" +
                    "signal.signal(signal.SIGTERM,bye)\nopen('$ready','w').close()\nwhile True: time.sleep(1)\n"
            )
        }.absolutePath
    }

    @AfterTest
    fun cleanUp() {
        started.forEach { process ->
            process.descendants().forEach { it.destroyForcibly() }
            process.destroyForcibly()
        }
        dir.deleteRecursively()
    }

    @Test
    fun theEmulatorInASandboxIsFoundBelowItsWrappers() {
        val listing = "5807 1221 bwrap\n5808 5807 xdg-dbus-proxy\n5812 5811 retroarch\n"
        assertEquals(listOf(HostProcess(5812, 5811, "retroarch")), GameStopSignal.emulatorsOf(GameStopSignal.parse(listing)))
    }

    @Test
    fun aWrapperScriptIsNeverSignalledOnlyTheProgramItRuns() {
        val listing = "10 1 bwrap\n20 15 bash\n21 20 dolphin-emu\n22 21 helper\n"
        assertEquals(listOf(21L), GameStopSignal.emulatorsOf(GameStopSignal.parse(listing)).map { it.pid })
    }

    @Test
    fun aGameBehindAScriptSavesBeforeItsLauncherExits() {
        val id = UUID.randomUUID().toString()
        val launcher = launch(id, script("run.sh", "python3 '${savingGame()}'"))
        waitFor("the game start") { File(dir, "ready").exists() }

        assertEquals(GameStopSignal.Result.EXITED, stop.quit(launcher, id, waitMs = 10_000))

        assertEquals("saved", File(dir, "save").readText())
    }

    @Test
    fun theSameProgramStartedElsewhereIsLeftAlone() {
        val id = UUID.randomUUID().toString()
        val other = launch(UUID.randomUUID().toString(), "sleep", "30")
        val launcher = launch(id, "sleep", "30")

        assertEquals(GameStopSignal.Result.EXITED, stop.quit(launcher, id, waitMs = 5_000))

        assertTrue(other.isAlive)
    }

    @Test
    fun aGameThatIgnoresTermStaysTrackedAndIsNeverKilled() {
        val id = UUID.randomUUID().toString()
        val game = File(dir, "stubborn.py").apply {
            writeText("import signal,time\nsignal.signal(signal.SIGTERM,signal.SIG_IGN)\nopen('$dir/ready','w').close()\nwhile True: time.sleep(1)\n")
        }
        val launcher = launch(id, "python3", game.absolutePath)
        waitFor("the game start") { File(dir, "ready").exists() }

        assertEquals(GameStopSignal.Result.STILL_RUNNING, stop.quit(launcher, id, waitMs = 700))

        assertTrue(launcher.isAlive)
    }

    @Test
    fun nothingIsSignalledWhenTheGameIsNotFound() {
        val launcher = launch(UUID.randomUUID().toString(), "sleep", "30")

        assertEquals(GameStopSignal.Result.STILL_RUNNING, stop.quit(launcher, UUID.randomUUID().toString(), waitMs = 200))

        assertTrue(launcher.isAlive)
    }

    @Test
    fun aGameThatAlreadyExitedIsNotRunning() {
        val launcher = launch("gone", "true").also { it.waitFor() }

        assertEquals(GameStopSignal.Result.NOT_RUNNING, stop.quit(launcher, "gone", waitMs = 100))
        assertFalse(launcher.isAlive)
    }
}
