package com.nendo.argosy.data.sync

import com.nendo.argosy.data.preferences.AccountSwitchMarkerStore
import com.nendo.argosy.data.repository.RomMAccountRepository
import com.nendo.argosy.data.social.SocialRepository
import io.mockk.coEvery
import io.mockk.coVerify
import io.mockk.every
import io.mockk.mockk
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import org.junit.Test

class AccountSwitchCoordinatorTest {
    private val markers = mockk<AccountSwitchMarkerStore>(relaxed = true) { every { begin(any(), any()) } returns true }
    private val blockers = mockk<AccountSwitchBlockerService> { coEvery { check(any()) } returns null }
    private val states = mockk<AccountSwitchStateService>(relaxed = true)
    private val accounts = mockk<RomMAccountRepository>(relaxed = true) {
        coEvery { accounts() } returns listOf(mockk(relaxed = true) { every { id } returns 2L; every { rommUserId } returns 8L })
        coEvery { activeAccount() } returns mockk(relaxed = true) { every { rommUserId } returns 7L }
    }
    private val social = mockk<SocialRepository>(relaxed = true)
    private val coordinator = AccountSwitchCoordinator(
        markers, blockers, mockk(relaxed = true), states, accounts, mockk(relaxed = true), mockk(relaxed = true),
        mockk(relaxed = true), mockk(relaxed = true), mockk(relaxed = true), mockk(relaxed = true), mockk(relaxed = true),
        { mockk(relaxed = true) }, mockk(relaxed = true), { mockk(relaxed = true) }, { mockk(relaxed = true) }, { social }
    )

    @Test
    fun `a switch touches no save before the transfer under way has ended`() = runBlocking {
        val landed = CompletableDeferred<Unit>()
        val started = CompletableDeferred<Unit>()
        coEvery { social.suspendForAccountSwitch() } coAnswers { started.complete(Unit); Unit }
        val transfer = launch(start = CoroutineStart.UNDISPATCHED) { SaveSendGate.ifFree(4711L) { landed.await() } }

        val switching = launch { coordinator.switchTo(2L, confirmedExternalGamesClosed = true) }
        started.await()
        delay(400L)
        coVerify(exactly = 0) { states.outgoingRows(any()) }

        landed.complete(Unit)
        transfer.join()
        switching.join()
        coVerify(exactly = 1) { states.outgoingRows(7L) }
    }
}
