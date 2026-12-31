package com.nendo.argosy.platform

import com.nendo.argosy.util.Logger
import java.util.concurrent.TimeUnit

internal class GameStopSignal(
    private val runScript: (String, List<String>) -> String? = HostShell::runScript,
) {
    enum class Result { NOT_RUNNING, EXITED, STILL_RUNNING }

    data class HostProcess(val pid: Long, val parent: Long, val program: String)

    fun quit(launcher: Process, gameId: String, waitMs: Long): Result {
        if (!launcher.isAlive) return Result.NOT_RUNNING
        val emulators = emulatorsOf(parse(runScript(LIST_MARKED, listOf(assignment(gameId))).orEmpty()))
        if (emulators.isEmpty()) {
            Logger.warn(TAG, "The running game was not found on the host; nothing signalled")
            return Result.STILL_RUNNING
        }
        Logger.info(TAG, "Asking ${emulators.joinToString { "${it.program} (${it.pid})" }} to close")
        runScript(SEND_TERM, emulators.map { it.pid.toString() })
        val exited = runCatching { launcher.onExit().get(waitMs, TimeUnit.MILLISECONDS) }.isSuccess
        if (exited) return Result.EXITED
        Logger.warn(TAG, "The running game did not close within $waitMs ms; its session stays open")
        return Result.STILL_RUNNING
    }

    companion object {
        private const val TAG = "GameStopSignal"
        private const val VARIABLE = "ICEBREAKER_GAME"
        private val LAUNCHERS = setOf("bwrap", "flatpak", "xdg-dbus-proxy", "flatpak-spawn")
        private val SHELLS = setOf("sh", "bash", "dash", "zsh", "ksh", "fish", "busybox")
        private val SEND_TERM = "kill -TERM \"$@\""
        private val LIST_MARKED = """
            for f in ${'$'}(grep -lsxzF -- "${'$'}1" /proc/[0-9]*/environ); do
                d=${'$'}{f%/environ}
                parent=${'$'}(sed -n 's/^PPid:[[:space:]]*//p' "${'$'}d/status" 2>/dev/null) || continue
                program=${'$'}(readlink "${'$'}d/exe" 2>/dev/null || cat "${'$'}d/comm" 2>/dev/null)
                [ -n "${'$'}parent" ] && echo "${'$'}{d#/proc/} ${'$'}parent ${'$'}{program##*/}"
            done
            true
        """.trimIndent()

        fun assignment(gameId: String): String = "$VARIABLE=$gameId"

        fun parse(listing: String): List<HostProcess> = listing.lineSequence().mapNotNull { line ->
            val fields = line.trim().split(' ', limit = 3)
            val pid = fields.getOrNull(0)?.toLongOrNull()
            val parent = fields.getOrNull(1)?.toLongOrNull()
            if (pid == null || parent == null || fields.size < 3) null else HostProcess(pid, parent, fields[2].removeSuffix(" (deleted)"))
        }.toList()

        fun emulatorsOf(marked: List<HostProcess>): List<HostProcess> {
            val byPid = marked.associateBy { it.pid }
            val withChildren = marked.map { it.parent }.toSet()
            fun wraps(process: HostProcess) = process.program in LAUNCHERS || process.program in SHELLS ||
                process.program.startsWith("python") && process.pid in withChildren
            return marked.filter { process ->
                !wraps(process) && generateSequence(byPid[process.parent]) { byPid[it.parent] }.all(::wraps)
            }
        }
    }
}
