package com.nendo.argosy.data.emulator

import com.nendo.argosy.platform.DesktopDirectories
import com.nendo.argosy.platform.HostShell
import com.nendo.argosy.util.Logger
import java.io.File
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.TimeUnit

/**
 * The names the installed RetroArch cores report for themselves, which RetroArch names their save
 * and state folders after. A core is asked once, in a process of its own on the host, and the
 * answer is kept until its file changes.
 */
object RetroArchCoreNames {
    private const val TAG = "RetroArchCoreNames"
    private const val PROBE_TIMEOUT_SECONDS = 120L
    private const val CORE_SUFFIX = "_libretro.so"
    private const val FLATPAK_ID = "org.libretro.RetroArch"
    private val PROBE = """
        import ctypes, os, signal, sys
        class Info(ctypes.Structure):
            _fields_ = [("name", ctypes.c_char_p), ("version", ctypes.c_char_p), ("extensions", ctypes.c_char_p), ("fullpath", ctypes.c_bool), ("block", ctypes.c_bool)]
        for path in sys.argv[1:]:
            pid = os.fork()
            if pid == 0:
                signal.alarm(5)
                try:
                    info = Info()
                    ctypes.CDLL(path).retro_get_system_info(ctypes.byref(info))
                    os.write(1, (path + "\t" + info.name.decode() + "\n").encode())
                finally:
                    os._exit(0)
            os.waitpid(pid, 0)
    """.trimIndent()

    private data class Known(val stamp: String, val name: String)

    private val store get() = File(DesktopDirectories.data, "retroarch_core_names.tsv")
    private val known = ConcurrentHashMap<String, Known>()

    fun nameOf(coreId: String): String? = known[coreId]?.name

    fun isReported(name: String): Boolean = known.values.any { it.name == name }

    /**
     * Asks every installed core that is new or changed since the last time. Blocking.
     */
    fun refresh(coreFolders: List<File>) {
        load()
        val cores = coreFolders.flatMap { it.listFiles().orEmpty().toList() }
            .filter { it.isFile && it.name.endsWith(CORE_SUFFIX) }
            .distinctBy { it.name }
        val asked = cores.filter { known[idOf(it)]?.stamp != stampOf(it) }
        if (asked.isEmpty()) return
        asked.groupBy { it.path.contains("/.var/app/$FLATPAK_ID/") }.forEach { (inFlatpak, files) ->
            val python = if (inFlatpak) listOf("flatpak", "run", "--command=python3", FLATPAK_ID) else listOf("python3")
            val answers = parse(ask(python + listOf("-c", PROBE) + files.map { it.path }))
            files.forEach { file -> answers[file.path]?.let { known[idOf(file)] = Known(stampOf(file), it) } }
        }
        Logger.info(TAG, "Asked ${asked.size} cores for their names, ${asked.count { known[idOf(it)]?.stamp == stampOf(it) }} answered")
        save()
    }

    /**
     * What the cores answered within [PROBE_TIMEOUT_SECONDS], even when one of them never returns.
     */
    private fun ask(command: List<String>): String? = runCatching {
        val answers = File.createTempFile("core-names", ".tsv")
        try {
            val process = ProcessBuilder(HostShell.hostCommand(command))
                .redirectOutput(answers)
                .redirectError(ProcessBuilder.Redirect.DISCARD)
                .start()
            if (!process.waitFor(PROBE_TIMEOUT_SECONDS, TimeUnit.SECONDS)) process.destroyForcibly()
            answers.readText()
        } finally {
            answers.delete()
        }
    }.onFailure { Logger.warn(TAG, "Could not ask the cores for their names", it) }.getOrNull()

    internal fun parse(output: String?): Map<String, String> = output.orEmpty().lines()
        .mapNotNull { line -> line.split('\t', limit = 2).takeIf { it.size == 2 && it[1].isUsableFolder() }?.let { it[0] to it[1] } }
        .toMap()

    private fun String.isUsableFolder() = isNotBlank() && '/' !in this && this != "." && this != ".."

    private fun idOf(file: File) = file.name.removeSuffix(CORE_SUFFIX)

    private fun stampOf(file: File) = "${file.length()}:${file.lastModified()}"

    private fun load() {
        if (known.isNotEmpty() || !store.isFile) return
        store.readLines().map { it.split('\t') }.filter { it.size == 3 && it[2].isUsableFolder() }
            .forEach { (id, stamp, name) -> known[id] = Known(stamp, name) }
    }

    private fun save() = runCatching {
        store.parentFile.mkdirs()
        store.writeText(known.toSortedMap().entries.joinToString("") { (id, it) -> "$id\t${it.stamp}\t${it.name}\n" })
    }.onFailure { Logger.warn(TAG, "Could not keep the core names", it) }
}
