package com.nendo.argosy.platform

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/**
 * A game whose launcher has exited while programs of it are still found on the host. [programs] is
 * empty when the host does not answer. The player can say the game is closed.
 */
object GameStillOpen {
    data class Wait(val programs: List<String>, val asks: Boolean)

    private val _wait = MutableStateFlow<Wait?>(null)
    val wait: StateFlow<Wait?> = _wait.asStateFlow()

    @Volatile
    private var closed: (() -> Unit)? = null

    fun waitFor(programs: List<String>, onClosed: () -> Unit) {
        closed = onClosed
        val asks = _wait.value?.asks ?: true
        _wait.value = Wait(programs, asks)
    }

    fun askAgain() {
        _wait.value = _wait.value?.copy(asks = true)
    }

    fun keepWaiting() {
        _wait.value = _wait.value?.copy(asks = false)
    }

    fun gameIsClosed() {
        val action = closed
        clear()
        action?.invoke()
    }

    fun clear() {
        closed = null
        _wait.value = null
    }
}
