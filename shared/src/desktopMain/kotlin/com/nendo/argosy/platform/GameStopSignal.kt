package com.nendo.argosy.platform

import com.nendo.argosy.util.Logger

internal class GameStopSignal(
    private val runScript: (String, List<String>) -> String? = HostShell::runScript,
) {
    enum class Result { NOT_RUNNING, EXITED, STILL_RUNNING }

    data class HostProcess(val pid: Long, val parent: Long, val started: Long, val path: String) {
        val program: String get() = path.substringAfterLast('/')
        override fun toString(): String = "$program ($pid)"
    }

    fun quit(gameId: String, waitMs: Long, launcherRuns: () -> Boolean): Result {
        val marked = marked(gameId).orEmpty()
        val emulators = emulatorsOf(marked)
        if (emulators.isEmpty()) {
            if (!launcherRuns()) return Result.NOT_RUNNING
            Logger.warn(TAG, "The running game was not found on the host; nothing signalled")
            return Result.STILL_RUNNING
        }
        Logger.info(TAG, "Asking ${emulators.joinToString()} to close: first below the launchers, of ${marked.joinToString()}")
        runScript(SEND_TERM, listOf(assignment(gameId)) + emulators.map { "${it.pid}:${it.started}" })
        val end = System.nanoTime() + waitMs * NANOS_PER_MS
        while (launcherRuns() || holding(gameId).isNotEmpty()) {
            if (System.nanoTime() >= end) {
                Logger.warn(TAG, "The running game did not close within $waitMs ms; its session stays open")
                return Result.STILL_RUNNING
            }
            Thread.sleep(QUIT_POLL_MS)
        }
        return Result.EXITED
    }

    fun awaitGone(gameId: String, pollMs: Long = GONE_POLL_MS) {
        var reported = emptyList<HostProcess>()
        while (true) {
            val left = holding(gameId)
            if (left.isEmpty()) return
            if (left != reported) Logger.info(TAG, "The launcher exited; the session stays open for ${left.joinToString()}")
            reported = left
            Thread.sleep(pollMs)
        }
    }

    private fun holding(gameId: String): List<HostProcess> = marked(gameId).orEmpty().filter { it.program !in LAUNCHERS && !isDesktopProgram(it) }

    private fun marked(gameId: String): List<HostProcess>? = runScript(LIST_MARKED, listOf(assignment(gameId)))?.let(::parse)

    companion object {
        private const val TAG = "GameStopSignal"
        private const val VARIABLE = "ICEBREAKER_GAME"
        private const val NANOS_PER_MS = 1_000_000L
        private const val QUIT_POLL_MS = 150L
        private const val GONE_POLL_MS = 1_000L
        private const val APP_IMAGE = "appimage-runtime"
        private val SHELLS = setOf("sh", "bash", "dash", "zsh", "ksh", "fish", "busybox")
        private val LAUNCHERS = SHELLS + setOf(
            "bwrap", "flatpak", "xdg-dbus-proxy", "flatpak-spawn", "env", "gamemoderun", "mangohud",
            "gamescope", "gamescope-wl", "gamescopereaper", APP_IMAGE
        )
        private val DESKTOP_PROGRAMS = setOf(
            "chrome", "chromium", "chromium-browser", "brave", "vivaldi-bin", "opera", "msedge", "librewolf", "waterfox",
            "epiphany", "falkon", "konqueror", "nautilus", "nemo", "thunar", "kioworker", "kded6", "kiod6", "dbus-daemon",
            "dbus-broker", "gpg-agent", "crashpad_handler", "chrome_crashpad_handler"
        )
        private val DESKTOP_PREFIXES = listOf("firefox", "xdg-desktop-portal", "gvfsd")
        private val SEND_TERM = """
            mark=${'$'}1; shift
            for t in "${'$'}@"; do
                p=${'$'}{t%%:*}
                now=${'$'}(sed 's|.*) ||' "/proc/${'$'}p/stat" 2>/dev/null | cut -d' ' -f20)
                [ "${'$'}now" = "${'$'}{t#*:}" ] && grep -qsxzF -- "${'$'}mark" "/proc/${'$'}p/environ" && kill -TERM "${'$'}p" 2>/dev/null
            done
            true
        """.trimIndent()
        private val LIST_MARKED = """
            for f in ${'$'}(grep -lsxzF -- "${'$'}1" /proc/[0-9]*/environ); do
                d=${'$'}{f%/environ}
                set -- ${'$'}(sed 's|.*) ||' "${'$'}d/stat" 2>/dev/null)
                [ ${'$'}# -ge 20 ] || continue
                parent=${'$'}2; shift 19
                program=${'$'}(readlink "${'$'}d/exe" 2>/dev/null || cat "${'$'}d/comm" 2>/dev/null)
                [ "${'$'}(head -c 10 "${'$'}d/exe" 2>/dev/null | tail -c 2)" = AI ] && program=$APP_IMAGE
                echo "${'$'}{d#/proc/} ${'$'}parent ${'$'}1 ${'$'}program"
            done
            true
        """.trimIndent()

        fun assignment(gameId: String): String = "$VARIABLE=$gameId"

        fun parse(listing: String): List<HostProcess> = listing.lineSequence().mapNotNull { line ->
            val fields = line.trim().split(' ', limit = 4)
            val numbers = fields.take(3).mapNotNull { it.toLongOrNull() }
            if (fields.size < 4 || numbers.size < 3) null
            else HostProcess(numbers[0], numbers[1], numbers[2], fields[3].removeSuffix(" (deleted)"))
        }.toList()

        fun isDesktopProgram(process: HostProcess): Boolean =
            process.program in DESKTOP_PROGRAMS || DESKTOP_PREFIXES.any { process.program.startsWith(it) }

        fun emulatorsOf(marked: List<HostProcess>): List<HostProcess> {
            val byPid = marked.associateBy { it.pid }
            val withChildren = marked.filterNot(::isDesktopProgram).map { it.parent }.toSet()
            fun launches(process: HostProcess) = process.program in LAUNCHERS ||
                process.program.startsWith("python") && process.pid in withChildren
            return marked.filter { process ->
                !launches(process) && !isDesktopProgram(process) &&
                    generateSequence(byPid[process.parent]) { byPid[it.parent] }.all(::launches)
            }
        }
    }
}
