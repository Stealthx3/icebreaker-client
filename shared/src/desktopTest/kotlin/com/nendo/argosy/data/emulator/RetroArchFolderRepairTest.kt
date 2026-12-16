package com.nendo.argosy.data.emulator

import java.io.File
import kotlin.io.path.createTempDirectory
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlinx.coroutines.runBlocking

class RetroArchFolderRepairTest {
    private val root = createTempDirectory("retroarch-repair").toFile()
    private val saves = File(root, "saves")
    private val states = File(root, "states")

    @AfterTest
    fun tearDown() {
        root.deleteRecursively()
    }

    private fun file(path: String, content: String) = File(root, path).apply {
        parentFile.mkdirs()
        writeText(content)
        setLastModified(1_000_000_000_000L)
    }

    private fun repair() = runBlocking {
        RetroArchFolderRepair(
            coreFolderName = RetroArchHostLayout::coreFolderName,
            coreIds = RetroArchCoreFolders.byCoreId.keys,
            coreOfContent = { if (it == "Known") "mgba" else null }
        ).repair(saves, states)
    }

    @Test
    fun aSaveOnlyInTheWrongFolderIsCopiedAndTheOldOneStays() {
        val old = file("saves/gambatte/Game.srm", "good")
        file("saves/Known.srm", "plain")

        assertEquals(RetroArchFolderRepair.Report(copied = 2, differing = emptyList()), repair())

        val copy = File(saves, "Gambatte/Game.srm")
        assertEquals("good", copy.readText())
        assertEquals(old.lastModified(), copy.lastModified())
        assertEquals("plain", File(saves, "mGBA/Known.srm").readText())
        assertEquals("good", old.readText())
    }

    @Test
    fun twoDifferentSavesAreBothLeftAlone() {
        file("saves/gambatte/Game.srm", "server")
        file("saves/Gambatte/Game.srm", "played on")

        val pair = RetroArchFolderRepair.Pair(File(saves, "gambatte/Game.srm"), File(saves, "Gambatte/Game.srm"))
        assertEquals(RetroArchFolderRepair.Report(copied = 0, differing = listOf(pair)), repair())
        assertEquals("server", File(saves, "gambatte/Game.srm").readText())
        assertEquals("played on", File(saves, "Gambatte/Game.srm").readText())
    }

    @Test
    fun aPlainSaveMeetsTheFolderRetroArchAlreadyUsesForThatGame() {
        file("saves/Stranger.srm", "server")
        file("saves/Gambatte/Stranger.srm", "blank")

        assertEquals(listOf(File(saves, "Gambatte/Stranger.srm")), repair().differing.map { it.current })
    }

    @Test
    fun equalCopiesAndUnknownFilesAreNothingToDo() {
        file("saves/gambatte/Game.srm", "same")
        file("saves/Gambatte/Game.srm", "same")
        file("saves/Stranger.srm", "whose?")

        assertEquals(RetroArchFolderRepair.Report(0, emptyList()), repair())
    }

    @Test
    fun anOldAutoStateDoesNotJoinASaveThatWasPlayedOn() {
        file("states/gambatte/Game.state.auto", "old")
        file("states/gambatte/Game.state1", "slot")
        file("states/gambatte/Other.state.auto", "auto")
        file("saves/Gambatte/Game.srm", "played on")

        assertEquals(2, repair().copied)
        assertFalse(File(states, "Gambatte/Game.state.auto").exists())
        assertEquals("slot", File(states, "Gambatte/Game.state1").readText())
        assertEquals("auto", File(states, "Gambatte/Other.state.auto").readText())
    }

    @Test
    fun coreAnswersThatAreNotFolderNamesAreDropped() {
        val answers = RetroArchCoreNames.parse("/c/a_libretro.so\tGambatte\n/c/b_libretro.so\t../x\nnoise\n/c/c_libretro.so\t\n")
        assertEquals(mapOf("/c/a_libretro.so" to "Gambatte"), answers)
    }
}
