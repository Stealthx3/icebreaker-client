package com.nendo.argosy.data.sync

import kotlinx.coroutines.CompletableDeferred

/**
 * Holds background sync until the saves earlier versions misplaced have been looked at, so none of
 * them is uploaded first. Open unless [close] was called.
 */
object SaveFolderGate {
    @Volatile
    private var ready = CompletableDeferred(Unit)

    fun close() {
        ready = CompletableDeferred()
    }

    fun open() {
        ready.complete(Unit)
    }

    suspend fun await() = ready.await()
}
