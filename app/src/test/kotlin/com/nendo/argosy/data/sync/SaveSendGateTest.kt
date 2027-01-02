package com.nendo.argosy.data.sync

import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.async
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.currentTime
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class SaveSendGateTest {
    private val game = 9_001L
    private val otherGame = 9_002L

    private fun TestScope.transferOf(gameId: Long, until: CompletableDeferred<Unit>) =
        launch { SaveSendGate.ifFree(gameId) { until.await() } }.also { runCurrent() }

    @Test
    fun `an answer gives up after ten seconds and has done nothing`() = runTest {
        val landed = CompletableDeferred<Unit>()
        val transfer = transferOf(game, landed)
        var done = false
        var waits = 0

        assertEquals(Gated.Busy, SaveSendGate.answer(game, onWait = { waits++ }) { done = true })

        assertEquals(false, done)
        assertEquals(1, waits)
        assertEquals(SaveSendGate.ANSWER_WAIT_MS, currentTime)
        landed.complete(Unit)
        transfer.join()
    }

    @Test
    fun `an answer is carried out once the transfer has ended`() = runTest {
        val landed = CompletableDeferred<Unit>()
        val transfer = transferOf(game, landed)
        val answer = async { SaveSendGate.answer(game) { transfer.isCompleted } }
        runCurrent()

        landed.complete(Unit)

        assertEquals(Gated.Done(true), answer.await())
    }

    @Test
    fun `an error or a cancelled transfer leaves the game free`() = runTest {
        runCatching { SaveSendGate.ifFree(game) { error("no network") } }
        assertEquals(Gated.Done(1), SaveSendGate.ifFree(game) { 1 })

        transferOf(game, CompletableDeferred()).cancelAndJoin()
        assertEquals(Gated.Done(2), SaveSendGate.ifFree(game) { 2 })
    }

    @Test
    fun `an answer cancelled while it waits or works leaves the game free`() = runTest {
        val landed = CompletableDeferred<Unit>()
        val transfer = transferOf(game, landed)
        val waiting = launch { SaveSendGate.answer(game) { } }
        runCurrent()
        waiting.cancelAndJoin()
        landed.complete(Unit)
        transfer.join()

        val working = launch { SaveSendGate.answer(game) { CompletableDeferred<Unit>().await() } }
        runCurrent()
        assertEquals(Gated.Busy, SaveSendGate.ifFree(game) { })
        working.cancelAndJoin()

        assertTrue(SaveSendGate.ifFree(game) { } is Gated.Done)
    }

    @Test
    fun `a transfer and an answer of one game hold up neither sending nor answering for another`() = runTest {
        val landed = CompletableDeferred<Unit>()
        val transfer = transferOf(game, landed)
        val answer = launch { SaveSendGate.answer(game) { } }
        runCurrent()

        assertEquals(Gated.Done("sent"), SaveSendGate.ifFree(otherGame) { "sent" })
        assertEquals(Gated.Done("answered"), SaveSendGate.answer(otherGame) { "answered" })
        assertEquals(0L, currentTime)

        landed.complete(Unit)
        transfer.join()
        answer.join()
    }

    @Test
    fun `an answer gets its turn between versions that are sent back to back`() = runTest {
        val outcomes = mutableListOf<Gated<Unit>>()
        val run = launch { repeat(5) { outcomes += SaveSendGate.ifFree(game) { kotlinx.coroutines.delay(4_000L) } } }
        runCurrent()

        assertEquals(Gated.Done("answered"), SaveSendGate.answer(game) { "answered" })

        run.join()
        assertEquals(1, outcomes.count { it is Gated.Done })
        assertTrue(SaveSendGate.ifFree(game) { } is Gated.Done)
    }

    @Test
    fun `work ahead of the runs lets no transfer begin and can still answer`() = runTest {
        var between: Gated<Unit>? = null
        val outcome = SaveSendGate.aheadOfRuns(game) {
            between = SaveSendGate.ifFree(game) { }
            SaveSendGate.answer(game) { "restored" }
        }

        assertEquals(Gated.Done(Gated.Done("restored")), outcome)
        assertEquals(Gated.Busy, between)
        assertTrue(SaveSendGate.ifFree(game) { } is Gated.Done)
    }

    @Test
    fun `work ahead of the runs does not start while a transfer does not end`() = runTest {
        val landed = CompletableDeferred<Unit>()
        val transfer = transferOf(game, landed)
        var started = false

        assertEquals(Gated.Busy, SaveSendGate.aheadOfRuns(game) { started = true })

        assertEquals(false, started)
        landed.complete(Unit)
        transfer.join()
    }

    @Test
    fun `an account switch waits for the transfer under way, up to the limit`() = runTest {
        val landed = CompletableDeferred<Unit>()
        val transfer = transferOf(game, landed)
        launch { kotlinx.coroutines.delay(3_000L); landed.complete(Unit) }
        assertTrue(SaveSendGate.awaitIdle())
        val switchedAt = currentTime
        assertTrue(switchedAt in 3_000L..3_100L)
        transfer.join()

        val hanging = transferOf(otherGame, CompletableDeferred())
        assertEquals(false, SaveSendGate.awaitIdle())
        assertEquals(switchedAt + SaveSendGate.ANSWER_WAIT_MS, currentTime)
        hanging.cancelAndJoin()
    }
}
