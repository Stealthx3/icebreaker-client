package com.nendo.argosy.ui.input

import com.nendo.argosy.platform.sdl.Sdl3

/**
 * Select and Start held together on one pad for [holdMs] while a game runs: [onQuit] fires once
 * per hold. [schedule] runs a check after a delay; the caller passes the current time in.
 */
class QuitCombo(
    private val holdMs: Long = HOLD_MS,
    private val schedule: (delayMs: Long, check: () -> Unit) -> Unit,
    private val clock: () -> Long = System::currentTimeMillis,
    private val onQuit: () -> Unit,
) {
    private val held = HashMap<Int, MutableSet<Int>>()
    private var heldSince: Pair<Int, Long>? = null
    private var fired = false

    @Synchronized
    fun onButton(device: Int, button: Int, down: Boolean) {
        if (button != Sdl3.BUTTON_BACK && button != Sdl3.BUTTON_START) return
        val buttons = held.getOrPut(device) { mutableSetOf() }
        if (down) buttons += button else buttons -= button
        val both = Sdl3.BUTTON_BACK in buttons && Sdl3.BUTTON_START in buttons
        when {
            both && heldSince == null -> {
                val since = device to clock()
                heldSince = since
                schedule(holdMs) { check(since) }
            }
            !both && heldSince?.first == device -> {
                heldSince = null
                fired = false
            }
        }
    }

    @Synchronized
    fun reset() {
        held.clear()
        heldSince = null
        fired = false
    }

    @Synchronized
    private fun check(since: Pair<Int, Long>) {
        if (fired || heldSince != since || clock() - since.second < holdMs) return
        fired = true
        onQuit()
    }

    companion object {
        const val HOLD_MS = 2_000L
    }
}
