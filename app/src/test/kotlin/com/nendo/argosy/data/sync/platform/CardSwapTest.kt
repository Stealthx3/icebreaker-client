package com.nendo.argosy.data.sync.platform

import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import kotlin.io.path.createTempDirectory

class CardSwapTest {
    private class Killed : Error()

    private val root = createTempDirectory("card_swap").toFile()
    private val old = mapOf("a.gci" to "old a", "b.gci" to "old b", "c.gci" to "old c")
    private val new = mapOf("a.gci" to "new a", "c.gci" to "new c", "d.gci" to "new d")

    @After
    fun tearDown() {
        root.deleteRecursively()
    }

    private fun fresh(name: String): File = File(root, name).apply { mkdirs() }.also { dir -> old.forEach { (file, text) -> File(dir, file).writeText(text) } }

    private fun incoming() = new.mapValues { (file, text) -> File(root, "in-$file").apply { writeText(text) } }

    private fun saves(dir: File) = dir.listFiles().orEmpty().filter { it.extension == "gci" }.associate { it.name to it.readText() }

    @Test
    fun `an interruption at any step leaves the old card or the new one`() {
        val outcomes = mutableSetOf<Map<String, String>>()
        var killAt = 0
        while (true) {
            val card = fresh("card-$killAt")
            val journal = File(root, "journal-$killAt")
            var steps = 0
            val finished = try {
                CardSwap(journal) { if (steps++ == killAt) throw Killed() }.replace(card, incoming(), setOf("b.gci"))
            } catch (_: Killed) {
                false
            }

            assertTrue(CardSwap(journal).finishInterrupted())

            val found = saves(card)
            assertTrue("killed at $killAt left $found", found == old || found == new)
            outcomes += found
            if (finished) break
            killAt++
        }
        assertEquals(setOf(old, new), outcomes)
        assertTrue(killAt > 8)
    }

    @Test
    fun `a card that cannot be written stays as it was`() {
        val card = fresh("card")
        val missing = mapOf("a.gci" to File(root, "in-a.gci").apply { writeText("new a") }, "d.gci" to File(root, "gone"))

        assertFalse(CardSwap(File(root, "journal")).replace(card, missing, setOf("b.gci")))

        assertEquals(old, saves(card))
        assertEquals(3, card.listFiles()?.size)
    }
}
