package com.nendo.argosy.data.sync

import java.util.concurrent.ConcurrentHashMap

/**
 * The path each game's active save was last confirmed at on disk, for this process.
 */
object PlacedSaves {
    private val pathByGame = ConcurrentHashMap<Long, String>()

    fun note(gameId: Long, path: String) {
        pathByGame[gameId] = path
    }

    fun pathOf(gameId: Long): String? = pathByGame[gameId]

    internal fun forget(gameId: Long) {
        pathByGame.remove(gameId)
    }
}
