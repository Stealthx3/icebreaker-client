package com.nendo.argosy.data.sync

import java.util.concurrent.ConcurrentHashMap
import kotlinx.coroutines.delay
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

sealed interface Gated<out T> {
    data class Done<T>(val value: T) : Gated<T>
    data object Busy : Gated<Nothing>
}

/**
 * One lock per game for sending and fetching its saves; not reentrant, never held during a question.
 * [ifFree] is busy at once, also while an answer waits. [answer] waits up to [ANSWER_WAIT_MS], then
 * is busy with nothing run. [aheadOfRuns] keeps [ifFree] out, does not hold the lock. [onQuestion]
 * is a short lock of its own around a game's open question.
 */
object SaveSendGate {
    const val ANSWER_WAIT_MS = 10_000L
    private const val POLL_MS = 100L
    private val transfers = ConcurrentHashMap<Long, Mutex>()
    private val questions = ConcurrentHashMap<Long, Mutex>()
    private val waiting = ConcurrentHashMap<Long, Int>()

    suspend fun <T> ifFree(gameId: Long, block: suspend () -> T): Gated<T> =
        if (waiting.containsKey(gameId)) Gated.Busy else tryHolding(gameId, block)

    suspend fun <T> answer(gameId: Long, onWait: suspend () -> Unit = {}, block: suspend () -> T): Gated<T> =
        whileWaiting(gameId) {
            var waited = 0L
            var outcome = tryHolding(gameId, block)
            while (outcome is Gated.Busy && waited < ANSWER_WAIT_MS) {
                if (waited == 0L) onWait()
                delay(POLL_MS)
                waited += POLL_MS
                outcome = tryHolding(gameId, block)
            }
            outcome
        }

    suspend fun <T> aheadOfRuns(gameId: Long, block: suspend () -> T): Gated<T> = whileWaiting(gameId) {
        if (answer(gameId) {} is Gated.Done) Gated.Done(block()) else Gated.Busy
    }

    /**
     * Waits up to [ANSWER_WAIT_MS] until no save of any game is being sent or fetched; false when
     * one still is.
     */
    suspend fun awaitIdle(): Boolean {
        var waited = 0L
        while (transfers.values.any { it.isLocked } && waited < ANSWER_WAIT_MS) {
            delay(POLL_MS)
            waited += POLL_MS
        }
        return transfers.values.none { it.isLocked }
    }

    suspend fun <T> onQuestion(gameId: Long, block: suspend () -> T): T =
        questions.computeIfAbsent(gameId) { Mutex() }.withLock { block() }

    private suspend fun <T> tryHolding(gameId: Long, block: suspend () -> T): Gated<T> {
        val lock = transfers.computeIfAbsent(gameId) { Mutex() }
        if (!lock.tryLock()) return Gated.Busy
        return try {
            Gated.Done(block())
        } finally {
            lock.unlock()
        }
    }

    private suspend fun <T> whileWaiting(gameId: Long, block: suspend () -> T): T {
        waiting.merge(gameId, 1, Int::plus)
        return try {
            block()
        } finally {
            waiting.computeIfPresent(gameId) { _, count -> (count - 1).takeIf { it > 0 } }
        }
    }
}
