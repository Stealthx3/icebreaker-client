package com.nendo.argosy.platform

import com.nendo.argosy.util.Logger
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/**
 * The one game process running on the host. On Android the emulator's activity covers Argosy and
 * stops it; here [running] is what the window's lifecycle follows until the process exits.
 */
object HostGameProcess {
    private const val TAG = "HostGameProcess"
    private const val UNKNOWN_EMULATOR = "unknown"
    const val QUIT_WAIT_MS = 15_000L
    private const val SHUTDOWN_WAIT_MS = 1_500L
    private const val ASK_AFTER_NS = 4_000_000_000L
    private val OBSERVE_DELAYS_MS = listOf(1_000L, 2_000L, 3_000L, 4_000L, 5_000L)

    data class Session(val packageName: String?, val command: List<String>)

    private val _running = MutableStateFlow<Session?>(null)
    val running: StateFlow<Session?> = _running.asStateFlow()

    @Volatile
    private var process: Process? = null
    @Volatile
    private var gameId = ""
    private val stop = GameStopSignal()

    @Synchronized
    fun start(packageName: String?, command: List<String>, workingDirectory: String? = null): Result<Unit> {
        if (_running.value != null) {
            return Result.failure(IllegalStateException("A game is already running"))
        }
        val logName = packageName?.let { com.nendo.argosy.data.emulator.EmulatorRegistry.getByPackage(it)?.id ?: it } ?: UNKNOWN_EMULATOR
        val log = DesktopDirectories.data.resolve(com.nendo.argosy.data.emulator.EmulatorCatalogRules.LOG_FOLDER)
            .apply { mkdirs() }
            .resolve("$logName.log")
        return try {
            val id = java.util.UUID.randomUUID().toString()
            val options = GameSessionEnvironment.spawnOptions(System.getenv()) + "--env=${GameStopSignal.assignment(id)}"
            val started = ProcessBuilder(HostShell.hostCommand(command, workingDirectory, options))
                .apply { if (!HostShell.isSandboxed) GameStopSignal.assignment(id).split('=').let { (name, value) -> environment()[name] = value } }
                .apply { if (workingDirectory != null && !HostShell.isSandboxed) directory(java.io.File(workingDirectory)) }
                .redirectErrorStream(true)
                .redirectOutput(ProcessBuilder.Redirect.to(log))
                .start()
            process = started
            gameId = id
            _running.value = Session(packageName, command)
            GameModeWindowTagger.start(System.getenv())
            Logger.info(TAG, "Started ${command.first()} for $packageName (pid ${started.pid()})")
            Thread({ observeStart(id) }, "game-start").apply { isDaemon = true }.start()
            started.onExit().thenAccept { exited ->
                Logger.info(TAG, "Game process exited with ${exited.exitValue()}")
                Thread({ awaitGone(id); finish(exited) }, "game-exit").apply { isDaemon = true }.start()
            }
            Result.success(Unit)
        } catch (e: Exception) {
            Logger.error(TAG, "Could not start ${command.first()}", e)
            Result.failure(e)
        }
    }

    fun stopAll() {
        quit(null, SHUTDOWN_WAIT_MS)
        GameModeWindowTagger.stop()
    }

    internal fun quit(packageName: String?, waitMs: Long = QUIT_WAIT_MS): GameStopSignal.Result {
        val (launcher, session, id) = synchronized(this) { Triple(process, _running.value, gameId) }
        if (launcher == null || session == null) return GameStopSignal.Result.NOT_RUNNING
        if (packageName != null && session.packageName != packageName) return GameStopSignal.Result.NOT_RUNNING
        val result = stop.quit(id, waitMs, launcher::isAlive)
        if (result == GameStopSignal.Result.STILL_RUNNING) GameStillOpen.askAgain()
        return result
    }

    private fun observeStart(id: String) {
        for (delay in OBSERVE_DELAYS_MS) {
            Thread.sleep(delay)
            if (gameId != id) return
            stop.observe(id)
        }
    }

    private fun awaitGone(id: String) {
        val declared = java.util.concurrent.atomic.AtomicBoolean()
        val since = System.nanoTime()
        stop.awaitGone(id, declaredClosed = declared::get) { programs ->
            if (System.nanoTime() - since >= ASK_AFTER_NS) GameStillOpen.waitFor(programs) { declared.set(true) }
        }
        GameStillOpen.clear()
        stop.forget(id)
    }

    @Synchronized
    private fun finish(exited: Process) {
        if (process !== exited) return
        GameModeWindowTagger.stop()
        process = null
        gameId = ""
        _running.value = null
    }
}
