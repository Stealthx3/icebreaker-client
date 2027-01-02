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
        val listing = "5807 1221 90 /usr/bin/bwrap\n5808 5807 91 /usr/bin/xdg-dbus-proxy\n5812 5811 92 /app/bin/retroarch\n"
        assertEquals(listOf(HostProcess(5812, 5811, 92, "/app/bin/retroarch")), GameStopSignal.emulatorsOf(GameStopSignal.parse(listing)))
    }

    @Test
    fun aWrapperScriptIsNeverSignalledOnlyTheProgramItRuns() {
        val listing = "10 1 1 bwrap\n20 15 2 /usr/bin/bash\n21 20 3 /app/bin/dolphin-emu\n22 21 4 /app/bin/helper\n"
        assertEquals(listOf(21L), GameStopSignal.emulatorsOf(GameStopSignal.parse(listing)).map { it.pid })
    }

    @Test
    fun aGameBehindAScriptSavesBeforeItsLauncherExits() {
        val id = UUID.randomUUID().toString()
        val launcher = launch(id, script("run.sh", "python3 '${savingGame()}'"))
        waitFor("the game start") { File(dir, "ready").exists() }

        assertEquals(GameStopSignal.Result.EXITED, stop.quit(id, waitMs = 10_000, launcher::isAlive))

        assertEquals("saved", File(dir, "save").readText())
    }

    @Test
    fun theSameProgramStartedElsewhereIsLeftAlone() {
        val id = UUID.randomUUID().toString()
        val other = launch(UUID.randomUUID().toString(), "sleep", "30")
        val launcher = launch(id, "sleep", "30")

        assertEquals(GameStopSignal.Result.EXITED, stop.quit(id, waitMs = 5_000, launcher::isAlive))

        assertTrue(other.isAlive)
    }

    @Test
    fun aFirstProcessThatIgnoresTermDoesNotKeepTheEmulatorOpen() {
        val id = UUID.randomUUID().toString()
        val first = File(dir, "init.py").apply {
            writeText("import signal,subprocess\nsignal.signal(signal.SIGTERM,signal.SIG_IGN)\nsubprocess.run(['python3','${savingGame()}'])\n")
        }
        val launcher = launch(id, "python3", first.absolutePath)
        waitFor("the game start") { File(dir, "ready").exists() }

        assertEquals(GameStopSignal.Result.EXITED, stop.quit(id, waitMs = 10_000, launcher::isAlive))

        assertEquals("saved", File(dir, "save").readText())
    }

    @Test
    fun aLauncherThatExitsEarlyDoesNotCountAsAClosedGame() {
        val id = UUID.randomUUID().toString()
        val launcher = launch(id, script("fork.sh", "python3 '${savingGame()}' &\ndisown"))
        waitFor("the game start") { File(dir, "ready").exists() }
        waitFor("the launcher exit") { !launcher.isAlive }
        stop.observe(id)
        val gone = java.util.concurrent.CountDownLatch(1)
        Thread { stop.awaitGone(id, pollMs = 50); gone.countDown() }.start()

        assertFalse(gone.await(500, java.util.concurrent.TimeUnit.MILLISECONDS))
        assertEquals(GameStopSignal.Result.EXITED, stop.quit(id, waitMs = 10_000, launcher::isAlive))

        assertTrue(gone.await(5, java.util.concurrent.TimeUnit.SECONDS))
        assertEquals("saved", File(dir, "save").readText())
    }

    @Test
    fun aBrowserTheEmulatorOpenedDoesNotHoldTheSession() {
        val id = UUID.randomUUID().toString()
        val browser = File("/usr/bin/python3").canonicalFile.copyTo(File(dir, "firefox")).apply { setExecutable(true) }
        val open = launch(id, browser.absolutePath, "-I", "-S", "-c", "open('$dir/ready','w').close()\nimport time\ntime.sleep(30)")
        waitFor("the browser start") { File(dir, "ready").exists() }

        stop.awaitGone(id, pollMs = 50)

        assertTrue(open.isAlive)
    }

    @Test
    fun anEmulatorThatRestartsItselfKeepsTheSessionOpen() {
        val id = UUID.randomUUID().toString()
        val script = File(dir, "restart.py").apply {
            writeText("import subprocess,sys\nif len(sys.argv)<2:\n    subprocess.Popen(['python3','${savingGame()}'],start_new_session=True)\n")
        }
        val launcher = launch(id, "python3", script.absolutePath)
        waitFor("the restart") { File(dir, "ready").exists() && !launcher.isAlive }
        stop.observe(id)
        val gone = java.util.concurrent.CountDownLatch(1)
        Thread { stop.awaitGone(id, pollMs = 50); gone.countDown() }.start()

        assertFalse(gone.await(500, java.util.concurrent.TimeUnit.MILLISECONDS))
        assertEquals(GameStopSignal.Result.EXITED, stop.quit(id, waitMs = 10_000, launcher::isAlive))
        assertTrue(gone.await(5, java.util.concurrent.TimeUnit.SECONDS))
    }

    @Test
    fun aReusedProcessNumberIsNotSignalled() {
        val id = UUID.randomUUID().toString()
        val launcher = launch(id, "sleep", "30")
        val wrongStart = GameStopSignal { script, args ->
            HostShell.runScript(script, args)?.lineSequence()?.joinToString("\n") { line ->
                val fields = line.split(' ', limit = 4)
                if (fields.size < 4) line else "${fields[0]} ${fields[1]} 1 ${fields[3]}"
            }
        }

        assertEquals(GameStopSignal.Result.STILL_RUNNING, wrongStart.quit(id, waitMs = 400, launcher::isAlive))

        assertTrue(launcher.isAlive)
    }

    @Test
    fun gamescopeAndAppImageRuntimesAreNotTheEmulator() {
        val listing = "10 1 1 gamescope-wl\n11 10 2 gamescopereaper\n12 11 3 appimage-runtime\n13 11 4 bash\n14 13 5 /tmp/.mount_pcsx2/usr/bin/pcsx2-qt\n"
        assertEquals(listOf(14L), GameStopSignal.emulatorsOf(GameStopSignal.parse(listing)).map { it.pid })
    }

    @Test
    fun aGameThatIgnoresTermStaysTrackedAndIsNeverKilled() {
        val id = UUID.randomUUID().toString()
        val game = File(dir, "stubborn.py").apply {
            writeText("import signal,time\nsignal.signal(signal.SIGTERM,signal.SIG_IGN)\nopen('$dir/ready','w').close()\nwhile True: time.sleep(1)\n")
        }
        val launcher = launch(id, "python3", game.absolutePath)
        waitFor("the game start") { File(dir, "ready").exists() }

        assertEquals(GameStopSignal.Result.STILL_RUNNING, stop.quit(id, waitMs = 700, launcher::isAlive))

        assertTrue(launcher.isAlive)
    }

    @Test
    fun nothingIsSignalledWhenTheGameIsNotFound() {
        val launcher = launch(UUID.randomUUID().toString(), "sleep", "30")

        assertEquals(GameStopSignal.Result.STILL_RUNNING, stop.quit(UUID.randomUUID().toString(), waitMs = 200, launcher::isAlive))

        assertTrue(launcher.isAlive)
    }

    @Test
    fun aGameThatAlreadyExitedCountsAsClosed() {
        val launcher = launch("gone", "true").also { it.waitFor() }

        assertEquals(GameStopSignal.Result.EXITED, stop.quit("gone", waitMs = 2_000, launcher::isAlive))
    }

    @Test
    fun aProgramThatAppearedLaterIsNeverSignalled() {
        val id = UUID.randomUUID().toString()
        val launcher = launch(id, "sleep", "30")
        stop.observe(id)
        launcher.destroy()
        launcher.waitFor()
        val editor = launch(id, "python3", "-c", "open('$dir/ready','w').close()\nimport time\ntime.sleep(30)")
        waitFor("the editor start") { File(dir, "ready").exists() }

        assertEquals(GameStopSignal.Result.STILL_RUNNING, stop.quit(id, waitMs = 500, launcher::isAlive))

        assertTrue(editor.isAlive)
    }

    @Test
    fun aSecondAttemptDoesNotSignalAgain() {
        val id = UUID.randomUUID().toString()
        val game = File(dir, "counts.py").apply {
            writeText("import signal,time\ndef hit(*a): open('$dir/hits','a').write('x')\nsignal.signal(signal.SIGTERM,hit)\nopen('$dir/ready','w').close()\nwhile True: time.sleep(1)\n")
        }
        val launcher = launch(id, "python3", game.absolutePath)
        waitFor("the game start") { File(dir, "ready").exists() }

        repeat(3) { assertEquals(GameStopSignal.Result.STILL_RUNNING, stop.quit(id, waitMs = 400, launcher::isAlive)) }

        assertEquals("x", File(dir, "hits").readText())
    }

    @Test
    fun thePlayerCanSayTheGameIsClosed() {
        val id = UUID.randomUUID().toString()
        val left = launch(id, "sleep", "30")
        val declared = java.util.concurrent.atomic.AtomicBoolean()
        val named = java.util.concurrent.atomic.AtomicReference<List<String>>()
        val gone = java.util.concurrent.CountDownLatch(1)
        Thread { stop.awaitGone(id, pollMs = 50, declaredClosed = declared::get) { named.set(it) }; gone.countDown() }.start()
        waitFor("the program's name") { named.get()?.size == 1 }

        assertFalse(gone.await(300, java.util.concurrent.TimeUnit.MILLISECONDS))
        declared.set(true)

        assertTrue(gone.await(5, java.util.concurrent.TimeUnit.SECONDS))
        assertTrue(left.isAlive)
    }

    @Test
    fun helpersOfABrowserDoNotHoldTheSession() {
        val listing = "30 1 5 /opt/google/chrome/chrome\n31 30 6 /usr/bin/cat\n32 1 7 /usr/bin/kate\n"
        assertEquals(listOf(32L), GameStopSignal.holdingOf(GameStopSignal.parse(listing)).map { it.pid })
    }


    @Test
    fun aFailedOrCutOffListingIsNotAClosedGame() {
        val id = UUID.randomUUID().toString()
        val launcher = launch(id, "sleep", "30")
        for (broken in listOf<String?>(null, "")) {
            val fails = java.util.concurrent.atomic.AtomicInteger(1)
            val flaky = GameStopSignal { script, args -> if (fails.getAndDecrement() > 0) broken else HostShell.runScript(script, args) }
            val gone = java.util.concurrent.CountDownLatch(1)
            Thread { flaky.awaitGone(id, pollMs = 50); gone.countDown() }.apply { isDaemon = true }.start()

            assertFalse(gone.await(600, java.util.concurrent.TimeUnit.MILLISECONDS), "a listing of '$broken' counted as closed")
        }
        assertTrue(launcher.isAlive)
    }
}
