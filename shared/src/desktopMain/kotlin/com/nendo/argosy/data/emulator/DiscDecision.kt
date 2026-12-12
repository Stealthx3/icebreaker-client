package com.nendo.argosy.data.emulator

import java.io.File

sealed interface DiscChoice {
    data class Launch(val file: File) : DiscChoice
    data class Stop(val result: LaunchResult) : DiscChoice
}

object DiscDecision {
    fun acceptsPlaylist(isRetroArch: Boolean, platformSupportsM3u: Boolean, emulatorTakesM3u: Boolean): Boolean =
        if (isRetroArch) platformSupportsM3u else emulatorTakesM3u

    fun choose(gameId: Long, playlist: File, acceptsPlaylist: Boolean, selectedDiscPath: String?, existingDiscs: List<File>): DiscChoice {
        if (acceptsPlaylist) return DiscChoice.Launch(playlist)
        selectedDiscPath?.let { return DiscChoice.Launch(File(it)) }
        return when (existingDiscs.size) {
            0 -> DiscChoice.Stop(LaunchResult.NoRomFile(playlist.absolutePath))
            1 -> DiscChoice.Launch(existingDiscs.single())
            else -> DiscChoice.Stop(
                LaunchResult.SelectDisc(gameId, existingDiscs.mapIndexed { index, file -> DiscOption(file.name, file.absolutePath, index + 1) })
            )
        }
    }
}
