package com.nendo.argosy.data.sync.platform

import com.nendo.argosy.util.Logger
import java.io.File
import java.io.FileOutputStream
import java.io.IOException
import java.nio.file.Files
import java.nio.file.StandardCopyOption

/**
 * Replaces files of a card folder as a whole. The new files are written beside the old ones first;
 * a journal then marks the change as decided, and [finishInterrupted] completes one that was cut off
 * after that point. Before it the card is untouched.
 */
class CardSwap(private val journalDir: File, private val step: () -> Unit = {}) {
    private val journal get() = File(journalDir, "card-swap")

    @Synchronized
    fun replace(cardDir: File, incoming: Map<String, File>, removed: Set<String>): Boolean {
        if (!finishInterrupted()) return false
        cardDir.mkdirs()
        cardDir.listFiles().orEmpty().filter { it.name.endsWith(STAGED) }.forEach { it.delete() }
        try {
            incoming.forEach { (name, source) ->
                step()
                write(File(cardDir, name + STAGED)) { out -> source.inputStream().use { it.copyTo(out) } }
            }
            step()
            journalDir.mkdirs()
            val draft = File(journalDir, "card-swap.draft")
            val lines = listOf(cardDir.absolutePath) + incoming.keys.map { "+$it" } + removed.map { "-$it" }
            write(draft) { it.write(lines.joinToString("\n").toByteArray()) }
            step()
            Files.move(draft.toPath(), journal.toPath(), StandardCopyOption.ATOMIC_MOVE)
        } catch (e: IOException) {
            Logger.error(TAG, "The new card files could not be written; the card is unchanged", e)
            incoming.keys.forEach { File(cardDir, it + STAGED).delete() }
            return false
        }
        return finishInterrupted()
    }

    @Synchronized
    fun finishInterrupted(): Boolean {
        val lines = journal.takeIf { it.isFile }?.readLines() ?: return true
        val cardDir = File(lines.first())
        return try {
            lines.drop(1).filter { it.startsWith("+") }.map { it.drop(1) }.forEach { name ->
                step()
                val staged = File(cardDir, name + STAGED).toPath()
                if (Files.exists(staged)) {
                    Files.move(staged, File(cardDir, name).toPath(), StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING)
                }
            }
            lines.drop(1).filter { it.startsWith("-") }.forEach { line ->
                step()
                Files.deleteIfExists(File(cardDir, line.drop(1)).toPath())
            }
            step()
            Files.delete(journal.toPath())
            true
        } catch (e: IOException) {
            Logger.error(TAG, "The card change in $cardDir is not finished yet", e)
            false
        }
    }

    private fun write(target: File, fill: (FileOutputStream) -> Unit) = FileOutputStream(target).use { out ->
        fill(out)
        out.flush()
        out.fd.sync()
    }

    private companion object {
        const val TAG = "CardSwap"
        const val STAGED = ".icebreaker-new"
    }
}
