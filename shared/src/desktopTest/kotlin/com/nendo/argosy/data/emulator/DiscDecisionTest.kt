package com.nendo.argosy.data.emulator

import java.io.File
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertTrue

class DiscDecisionTest {
    private val playlist = File("/games/psx/Game/Game.m3u")
    private val disc1 = File("/games/psx/Game/Game (Disc 1).chd")
    private val disc2 = File("/games/psx/Game/Game (Disc 2).chd")

    @Test
    fun retroArchTakesThePlaylistOnlyOnM3uPlatforms() {
        assertTrue(DiscDecision.acceptsPlaylist(isRetroArch = true, platformSupportsM3u = true, emulatorTakesM3u = false))
        assertFalse(DiscDecision.acceptsPlaylist(isRetroArch = true, platformSupportsM3u = false, emulatorTakesM3u = true))
    }

    @Test
    fun standaloneEmulatorsFollowTheirCatalogFlag() {
        assertTrue(DiscDecision.acceptsPlaylist(isRetroArch = false, platformSupportsM3u = false, emulatorTakesM3u = true))
        assertFalse(DiscDecision.acceptsPlaylist(isRetroArch = false, platformSupportsM3u = true, emulatorTakesM3u = false))
    }

    @Test
    fun anEmulatorThatTakesPlaylistsGetsThePlaylist() {
        val choice = DiscDecision.choose(7, playlist, acceptsPlaylist = true, selectedDiscPath = disc2.path, existingDiscs = listOf(disc1, disc2))
        assertEquals(DiscChoice.Launch(playlist), choice)
    }

    @Test
    fun aChosenDiscLaunchesWhenThePlaylistIsNotTaken() {
        val choice = DiscDecision.choose(7, playlist, acceptsPlaylist = false, selectedDiscPath = disc2.path, existingDiscs = emptyList())
        assertEquals(DiscChoice.Launch(disc2), choice)
    }

    @Test
    fun oneRemainingDiscLaunchesWithoutAsking() {
        val choice = DiscDecision.choose(7, playlist, acceptsPlaylist = false, selectedDiscPath = null, existingDiscs = listOf(disc1))
        assertEquals(DiscChoice.Launch(disc1), choice)
    }

    @Test
    fun severalDiscsAskWhichOne() {
        val choice = DiscDecision.choose(7, playlist, acceptsPlaylist = false, selectedDiscPath = null, existingDiscs = listOf(disc1, disc2))
        val select = assertIs<LaunchResult.SelectDisc>(assertIs<DiscChoice.Stop>(choice).result)
        assertEquals(7, select.gameId)
        assertEquals(listOf(disc1.absolutePath, disc2.absolutePath), select.discs.map { it.filePath })
        assertEquals(listOf(1, 2), select.discs.map { it.discNumber })
    }

    @Test
    fun noDiscOnDiskReportsTheMissingPlaylist() {
        val choice = DiscDecision.choose(7, playlist, acceptsPlaylist = false, selectedDiscPath = null, existingDiscs = emptyList())
        val missing = assertIs<LaunchResult.NoRomFile>(assertIs<DiscChoice.Stop>(choice).result)
        assertEquals(playlist.absolutePath, missing.gamePath)
    }
}
