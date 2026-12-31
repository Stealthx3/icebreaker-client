package com.nendo.argosy.platform

import com.nendo.argosy.util.Logger
import java.util.concurrent.TimeUnit

internal class GameStopSignal(
    private val sandboxed: Boolean = HostShell.isSandboxed,
    private val runHost: (List<String>) -> String? = HostShell::run,
) {
    enum class Result { NOT_RUNNING, EXITED, STILL_RUNNING }

    fun signal(launcher: Process, command: List<String>): Boolean {
        val appId = flatpakAppId(command)
        if (appId != null) {
            val pids = appPids(appId, runHost(FLATPAK_PS).orEmpty())
            if (pids.isEmpty()) {
                Logger.warn(TAG, "No running instance of $appId found; nothing signalled")
                return false
            }
            runHost(listOf("kill", "-TERM") + pids.map(Long::toString))
            Logger.info(TAG, "Sent TERM to $appId (pids ${pids.joinToString()})")
            return true
        }
        if (!sandboxed) launcher.descendants().forEach { it.destroy() }
        launcher.destroy()
        return true
    }

    fun quit(launcher: Process, command: List<String>, waitMs: Long): Result {
        if (!launcher.isAlive) return Result.NOT_RUNNING
        if (!signal(launcher, command)) return Result.STILL_RUNNING
        val exited = runCatching { launcher.onExit().get(waitMs, TimeUnit.MILLISECONDS) }.isSuccess
        if (exited) return Result.EXITED
        Logger.warn(TAG, "${command.firstOrNull()} did not exit within $waitMs ms; the session stays open")
        return Result.STILL_RUNNING
    }

    companion object {
        private const val TAG = "GameStopSignal"
        private val FLATPAK_PS = listOf("flatpak", "ps", "--columns=application,child-pid")

        fun flatpakAppId(command: List<String>): String? {
            if (command.size < 3 || command[0] != "flatpak" || command[1] != "run") return null
            return command.drop(2).firstOrNull { !it.startsWith("-") }
        }

        fun appPids(appId: String, psOutput: String): List<Long> =
            psOutput.lineSequence()
                .map { it.trim().split(Regex("\\s+")) }
                .filter { it.size >= 2 && it[0] == appId }
                .mapNotNull { it[1].toLongOrNull() }
                .filter { it > 0 }
                .toList()
    }
}
