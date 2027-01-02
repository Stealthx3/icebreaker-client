package com.nendo.argosy.ui.screens.settings.delegates

import android.content.Context
import com.nendo.argosy.R
import com.nendo.argosy.data.sync.AccountSwitchCoordinator
import com.nendo.argosy.data.sync.AccountSwitchProgress
import io.mockk.every
import io.mockk.mockk
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class AccountsSettingsDelegateSwitchTest {

    @Test
    fun `a resumed switch held by a transfer says so in the app's language and can be tried again`() = runTest(UnconfinedTestDispatcher()) {
        val progress = MutableStateFlow<AccountSwitchProgress>(AccountSwitchProgress.Idle)
        val coordinator = mockk<AccountSwitchCoordinator>(relaxed = true) { every { this@mockk.progress } returns progress }
        val context = mockk<Context>(relaxed = true) {
            every { getString(R.string.settings_accounts_delegate_blocker_save_transfer) } returns "translated"
        }
        val delegate = AccountsSettingsDelegate(
            mockk(relaxed = true), coordinator, mockk(relaxed = true), mockk(relaxed = true), mockk(relaxed = true), context
        )
        delegate.start(backgroundScope)

        progress.value = AccountSwitchProgress.ResumeHeldByTransfer

        assertEquals("translated", delegate.state.value.switchFailure)
        assertEquals(false, delegate.state.value.switchInProgress)
    }
}
