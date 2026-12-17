package com.nendo.argosy.ui.components.keyboard

/**
 * A physical keyboard typing into the open Argosy keyboard, as a text field would take it.
 */
class HardwareTyping internal constructor(
    private val engine: KeyboardEngine,
    private val onFeedback: (KeyboardFeedback) -> Unit
) {
    fun type(text: String) = onFeedback(engine.typeText(text))

    fun backspace() = onFeedback(engine.backspace())

    fun deleteForward() {
        if (engine.moveCaret(1) == KeyboardFeedback.NAVIGATE) onFeedback(engine.backspace())
    }

    fun moveCaret(delta: Int) = onFeedback(engine.moveCaret(delta))

    fun caretToStart() = onFeedback(engine.setCaret(0))

    fun caretToEnd() = onFeedback(engine.setCaret(Int.MAX_VALUE))

    fun paste() = onFeedback(engine.pasteClipboard())

    fun submit() = onFeedback(engine.submit())

    fun close() = onFeedback(KeyboardFeedback.CLOSED)
}
