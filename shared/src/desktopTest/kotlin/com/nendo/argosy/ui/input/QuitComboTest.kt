package com.nendo.argosy.ui.input

import com.nendo.argosy.platform.sdl.Sdl3
import kotlin.test.Test
import kotlin.test.assertEquals

class QuitComboTest {

    private var now = 0L
    private val pending = mutableListOf<Pair<Long, () -> Unit>>()
    private var quits = 0
    private val combo = QuitCombo(schedule = { delay, check -> pending += (now + delay) to check }, clock = { now }, onQuit = { quits++ })

    private fun advance(ms: Long) {
        now += ms
        pending.filter { it.first <= now }.also { pending.removeAll(it) }.forEach { it.second() }
    }

    @Test
    fun holdingSelectAndStartForTwoSecondsQuitsOnce() {
        combo.onButton(1, Sdl3.BUTTON_BACK, true)
        combo.onButton(1, Sdl3.BUTTON_START, true)
        advance(1_999)
        assertEquals(0, quits)
        advance(1)
        assertEquals(1, quits)
        advance(5_000)
        assertEquals(1, quits)
    }

    @Test
    fun releasingEarlyCancels() {
        combo.onButton(1, Sdl3.BUTTON_BACK, true)
        combo.onButton(1, Sdl3.BUTTON_START, true)
        advance(1_000)
        combo.onButton(1, Sdl3.BUTTON_START, false)
        advance(2_000)
        assertEquals(0, quits)
    }

    @Test
    fun theButtonsMustBeOnTheSamePad() {
        combo.onButton(1, Sdl3.BUTTON_BACK, true)
        combo.onButton(2, Sdl3.BUTTON_START, true)
        advance(3_000)
        assertEquals(0, quits)
    }

    @Test
    fun aSecondHoldAfterReleaseQuitsAgain() {
        combo.onButton(1, Sdl3.BUTTON_BACK, true)
        combo.onButton(1, Sdl3.BUTTON_START, true)
        advance(2_000)
        combo.onButton(1, Sdl3.BUTTON_START, false)
        combo.onButton(1, Sdl3.BUTTON_START, true)
        advance(2_000)
        assertEquals(2, quits)
    }
}
