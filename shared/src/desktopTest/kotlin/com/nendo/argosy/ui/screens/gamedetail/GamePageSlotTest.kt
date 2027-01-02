package com.nendo.argosy.ui.screens.gamedetail

import com.nendo.argosy.core.event.GameUpdateBus
import com.nendo.argosy.data.emulator.EmulatorDetector
import com.nendo.argosy.data.repository.GameRepository
import com.nendo.argosy.data.social.SocialConnectionState
import com.nendo.argosy.data.social.SocialRepository
import com.nendo.argosy.data.sync.Assembly
import com.nendo.argosy.data.sync.SlotBench
import com.nendo.argosy.data.sync.SlotBench.Companion.GAME
import com.nendo.argosy.data.sync.SlotBench.Sent
import com.nendo.argosy.domain.usecase.save.GetUnifiedSavesUseCase
import com.nendo.argosy.ui.ModalResetSignal
import com.nendo.argosy.ui.common.savechannel.SaveChannelDelegate
import com.nendo.argosy.ui.common.savechannel.SaveChannelState
import com.nendo.argosy.ui.screens.common.CollectionModalDelegate
import com.nendo.argosy.ui.screens.common.GameLaunchDelegate
import com.nendo.argosy.ui.screens.common.GradientExtractionDelegate
import com.nendo.argosy.ui.screens.common.SiblingChoiceDelegate
import com.nendo.argosy.ui.screens.gamedetail.delegates.AchievementDelegate
import com.nendo.argosy.ui.screens.gamedetail.delegates.DownloadDelegate
import com.nendo.argosy.ui.screens.gamedetail.delegates.DownloadUiState
import com.nendo.argosy.ui.screens.gamedetail.delegates.MoreOptionsDelegate
import com.nendo.argosy.ui.screens.gamedetail.delegates.MoreOptionsState
import com.nendo.argosy.ui.screens.gamedetail.delegates.PerGameSettingsDelegate
import com.nendo.argosy.ui.screens.gamedetail.delegates.PerGameSettingsState
import com.nendo.argosy.ui.screens.gamedetail.delegates.PickerModalDelegate
import com.nendo.argosy.ui.screens.gamedetail.delegates.PickerModalState
import com.nendo.argosy.ui.screens.gamedetail.delegates.PlayOptionsDelegate
import com.nendo.argosy.ui.screens.gamedetail.delegates.PlayOptionsState
import com.nendo.argosy.ui.screens.gamedetail.delegates.RatingsStatusDelegate
import com.nendo.argosy.ui.screens.gamedetail.delegates.RatingsStatusState
import com.nendo.argosy.ui.screens.gamedetail.delegates.SaveManagementDelegate
import com.nendo.argosy.ui.screens.gamedetail.delegates.ScreenshotDelegate
import com.nendo.argosy.ui.screens.gamedetail.delegates.ScreenshotState
import io.mockk.coEvery
import io.mockk.every
import io.mockk.mockk
import io.mockk.verify
import kotlin.test.AfterTest
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout

class GamePageSlotTest {
    private val bench = SlotBench()
    private val saveMenu = mockk<SaveChannelDelegate>(relaxed = true) {
        every { state } returns MutableStateFlow(SaveChannelState())
        every { saveStatusEvents } returns MutableSharedFlow()
    }

    @BeforeTest
    fun setUp() = runBlocking {
        bench.open()
        bench.play("default 1")
        bench.sent.clear()
    }

    @AfterTest
    fun tearDown() = bench.close()

    private suspend fun openGamePage(): GameDetailViewModel {
        val page = Assembly(
            saveMenu, GameUpdateBus(), ModalResetSignal(), bench.startApp(),
            mockk<GameRepository>(relaxed = true) {
                coEvery { getById(GAME) } coAnswers { bench.db.gameDao().getById(GAME) }
                coEvery { validateAndDiscoverGame(GAME) } returns true
            },
            bench.db.emulatorConfigDao(), bench.db.gameDiscDao(), bench.db.gameFileDao(),
            mockk<EmulatorDetector>(relaxed = true) { every { installedEmulators } returns MutableStateFlow(emptyList()) },
            mockk<GetUnifiedSavesUseCase>(relaxed = true) { coEvery { resolveActive(any(), any(), any(), any()) } returns null },
            mockk<GameLaunchDelegate>(relaxed = true) {
                every { syncOverlayState } returns MutableStateFlow(null)
                every { sessionEndRunning } returns MutableStateFlow(false)
                every { memcardPickerState } returns MutableStateFlow(null)
                every { variantPickerState } returns MutableStateFlow(null)
            },
            mockk<CollectionModalDelegate>(relaxed = true) { every { state } returns MutableStateFlow(CollectionModalDelegate.State()) },
            mockk<PickerModalDelegate>(relaxed = true) {
                every { state } returns MutableStateFlow(PickerModalState())
                every { selection } returns MutableStateFlow(null)
            },
            mockk<DownloadDelegate>(relaxed = true) {
                every { state } returns MutableStateFlow(DownloadUiState())
                every { launchEvents } returns MutableSharedFlow()
            },
            mockk<ScreenshotDelegate>(relaxed = true) { every { state } returns MutableStateFlow(ScreenshotState()) },
            mockk<RatingsStatusDelegate>(relaxed = true) { every { state } returns MutableStateFlow(RatingsStatusState()) },
            mockk<PlayOptionsDelegate>(relaxed = true) { every { state } returns MutableStateFlow(PlayOptionsState()) },
            mockk<MoreOptionsDelegate>(relaxed = true) { every { state } returns MutableStateFlow(MoreOptionsState()) },
            mockk<PerGameSettingsDelegate>(relaxed = true) { every { state } returns MutableStateFlow(PerGameSettingsState()) },
            mockk<AchievementDelegate>(relaxed = true) { every { achievements } returns MutableStateFlow(emptyList()) },
            mockk<GradientExtractionDelegate>(relaxed = true) { every { gradients } returns MutableStateFlow(emptyMap()) },
            mockk<SiblingChoiceDelegate>(relaxed = true) { every { state } returns MutableStateFlow(null) },
            mockk<SocialRepository>(relaxed = true) {
                every { hiddenGameIds } returns MutableStateFlow(emptySet())
                every { connectionState } returns MutableStateFlow(mockk<SocialConnectionState>())
                every { friendsActivity } returns MutableStateFlow(emptyMap())
                every { reviewSummaries } returns MutableStateFlow(emptyMap())
                every { gameReviews } returns MutableStateFlow(emptyMap())
                every { reviewWriteEvents } returns MutableSharedFlow()
            }
        )
        bench.parts.copyTo(page)
        page.build<SaveManagementDelegate>()
        val viewModel = page.build<GameDetailViewModel>()
        viewModel.loadGame(GAME)
        withTimeout(20_000) { while (viewModel.uiState.value.isLoading || viewModel.uiState.value.saveStatusInfo == null) delay(20) }
        delay(300)
        return viewModel
    }

    private fun GameDetailViewModel.shownSlots() = uiState.value.let { it.saveChannel.activeChannel to it.saveStatusInfo?.channelName }

    @Test
    fun `opening the page keeps the game on a new empty slot and shows it`() = runBlocking {
        bench.newSlot("Second")

        val page = openGamePage()

        assertEquals("Second", bench.slots.getActiveChannel(GAME))
        assertEquals<Pair<String?, String?>>("Second" to "Second", page.shownSlots())
    }

    @Test
    fun `the save menu opened from the page starts on the empty slot in play`() = runBlocking {
        bench.newSlot("Second")
        val page = openGamePage()

        page.showSaveCacheDialog()
        delay(300)

        verify { saveMenu.show(any(), GAME, "Second", any(), any(), any(), any(), any()) }
    }

    @Test
    fun `a game started from the page on a new empty slot is kept and sent there`() = runBlocking {
        bench.newSlot("Second")
        openGamePage()

        bench.play("second 1")

        assertEquals(mapOf("autosave" to listOf("default 1"), "Second" to listOf("second 1")), bench.versions())
        assertEquals(listOf(Sent("Second", "second 1")), bench.sent)
    }

    @Test
    fun `a slot emptied while the page is open stays the one shown`() = runBlocking {
        bench.slotWithVersion("Second", "second 1")
        val page = openGamePage()
        assertEquals<Pair<String?, String?>>("Second" to "Second", page.shownSlots())

        bench.newSlot("Third")
        delay(500)

        assertEquals<Pair<String?, String?>>("Third" to "Third", page.shownSlots())
    }

    @Test
    fun `opening the page on the default slot stays there`() = runBlocking {
        val page = openGamePage()

        assertEquals("autosave", bench.slots.getActiveChannel(GAME))
        assertEquals<Pair<String?, String?>>("autosave" to "autosave", page.shownSlots())
    }
}
