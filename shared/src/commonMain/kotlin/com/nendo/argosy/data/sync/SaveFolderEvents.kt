package com.nendo.argosy.data.sync

import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.asSharedFlow

/**
 * What the player has to know about a save: it could not be put in place, the files it replaces
 * could not be kept, the chosen one could not
 * be fetched, or the game saved where sync does not look.
 */
sealed interface SaveFolderEvent {
    val gameTitle: String

    data class NotPlaced(override val gameTitle: String) : SaveFolderEvent

    data class NotKept(override val gameTitle: String) : SaveFolderEvent

    data class NotFetched(override val gameTitle: String) : SaveFolderEvent

    data class SavedElsewhere(override val gameTitle: String) : SaveFolderEvent
}

object SaveFolderEvents {
    private val _events = MutableSharedFlow<SaveFolderEvent>(extraBufferCapacity = 16)
    val events: SharedFlow<SaveFolderEvent> = _events.asSharedFlow()

    fun report(event: SaveFolderEvent) {
        _events.tryEmit(event)
    }
}
