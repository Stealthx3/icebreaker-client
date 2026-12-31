package com.nendo.argosy.ui.components

import com.nendo.argosy.data.sync.platform.TwinnedCard
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class TwinnedCardNoticeTest {
    private fun card(gameId: Long) = TwinnedCard(gameId, "Game $gameId", "/card", emptyList())

    @Test
    fun `a launch waits for the notice once per run, and Sync shows it every time`() = runTest(UnconfinedTestDispatcher()) {
        val first = launch { TwinnedCardNotice.tellOnce(9101L) { card(9101L) } }
        assertEquals(9101L, TwinnedCardNotice.shown.value?.gameId)
        assertFalse(first.isCompleted)
        TwinnedCardNotice.dismiss()
        assertTrue(first.isCompleted)

        TwinnedCardNotice.tellOnce(9101L) { card(9101L) }
        assertNull(TwinnedCardNotice.shown.value)

        TwinnedCardNotice.show(card(9101L))
        assertEquals(9101L, TwinnedCardNotice.shown.value?.gameId)
        TwinnedCardNotice.dismiss()

        val other = launch { TwinnedCardNotice.tellOnce(9102L) { card(9102L) } }
        assertEquals(9102L, TwinnedCardNotice.shown.value?.gameId)
        TwinnedCardNotice.dismiss()
        assertTrue(other.isCompleted)
    }
}
