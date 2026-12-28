package com.nendo.argosy.ui.screens.setup

import com.nendo.argosy.data.preferences.DisplayProfile
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

class SetupNextActionTest {
    private val next = SetupTarget.Action(SetupActionId.PRIMARY)

    private fun at(page: SetupPage) = SetupUiState(page = page, offers = SetupOffers(desktop = true))

    private fun display(state: SetupDisplayState) =
        at(SetupPage.DISPLAY_PROFILE).copy(desktop = SetupDesktopState(display = state))

    @Test
    fun everyPageWithAForwardButtonHasANextAction() {
        val pages = setupPlan(SetupOffers(desktop = true, sandboxGrants = true, platforms = true)) -
            setOf(SetupPage.LIBRARY, SetupPage.FOLDERS)
        pages.forEach { assertEquals(next, setupNextTarget(at(it)), "$it") }
    }

    @Test
    fun startContinuesWhereverFocusIs() {
        val focused = at(SetupPage.SAVE_SYNC).copy(focused = SetupTarget.SaveSyncChoice(false))
        assertEquals(next, setupNextTarget(focused))
    }

    @Test
    fun rommLoginContinuesOnlyWithSomethingToSubmit() {
        val address = at(SetupPage.LIBRARY).copy(signIn = RommSignInState(view = LibraryView.ADDRESS))
        fun with(change: RommSignInState.() -> RommSignInState) =
            setupNextTarget(address.copy(signIn = address.signIn.copy(url = "http://romm").change()))
        assertNull(setupNextTarget(address))
        assertEquals(next, with { this })
        assertNull(with { copy(isConnecting = true) })
        assertNull(with { copy(view = LibraryView.PAIRING) })
        assertNull(with { copy(view = LibraryView.PAIRING, pairingCode = "ABCD") })
        assertEquals(next, with { copy(view = LibraryView.PAIRING, pairingCode = "ABCD-EFGH") })
        assertNull(with { copy(view = LibraryView.APPROVE, browserAvailable = true) })
        assertEquals(next, with { copy(view = LibraryView.SIGNED_IN) })
    }

    @Test
    fun foldersAndListMenusGateTheNextAction() {
        val folders = at(SetupPage.FOLDERS)
        assertNull(setupNextTarget(folders))
        assertEquals(next, setupNextTarget(folders.copy(folders = FolderChoices(internalPath = "/games"))))
        val platforms = at(SetupPage.PLATFORMS)
        assertNull(setupNextTarget(platforms.copy(platforms = SetupPlatformsState(searchActive = true))))
        assertNull(setupNextTarget(platforms.copy(platforms = SetupPlatformsState(sortMenuOpen = true))))
    }

    @Test
    fun safeAreaRowOnlyWithTvSelected() {
        val tv = SetupDisplayState(selected = DisplayProfile.TV)
        assertEquals(listOf(DisplayOption.FULL_SCREEN, DisplayOption.SAFE_AREA, DisplayOption.UI_SCALE), tv.options)
        assertEquals(DisplayProfile.TV.defaultSafeAreaPercent, tv.safeAreaPercent)
        assertEquals(0, tv.copy(safeAreaEdit = 0).safeAreaPercent)
        assertEquals(
            listOf(DisplayOption.FULL_SCREEN, DisplayOption.UI_SCALE),
            tv.copy(selected = DisplayProfile.DESKTOP).options
        )
    }

    @Test
    fun displayValuesFollowTheProfileUntilTheyAreSet() {
        val saved = SetupDisplayState(
            stored = DisplayProfile.DESKTOP,
            selected = DisplayProfile.DESKTOP,
            storedSafeArea = 0,
            storedUiScale = 90
        )
        assertEquals(90, saved.uiScale)
        val tv = saved.copy(selected = DisplayProfile.TV)
        assertEquals(DisplayProfile.TV.defaultUiScale, tv.uiScale)
        assertEquals(DisplayProfile.TV.defaultSafeAreaPercent, tv.safeAreaPercent)
        assertEquals(110, tv.copy(uiScaleEdit = 110).uiScale)
    }

    @Test
    fun displayFocusWalksTheCardsThenTheRows() {
        val state = display(SetupDisplayState(selected = DisplayProfile.DESKTOP))
        assertEquals(SetupTarget.DisplayCard(DisplayProfile.DESKTOP), focusedTarget(state))
        assertEquals(SetupTarget.DisplayCard(DisplayProfile.TV), moveDisplayFocus(state, SetupMove.RIGHT))
        assertNull(moveDisplayFocus(state, SetupMove.UP))
        val onCard = state.copy(focused = SetupTarget.DisplayCard(DisplayProfile.TV))
        assertNull(moveDisplayFocus(onCard, SetupMove.RIGHT))
        val firstRow = SetupTarget.DisplayRow(DisplayOption.FULL_SCREEN)
        assertEquals(firstRow, moveDisplayFocus(onCard, SetupMove.DOWN))
        val onRow = state.copy(focused = firstRow)
        assertEquals(SetupTarget.DisplayCard(DisplayProfile.DESKTOP), moveDisplayFocus(onRow, SetupMove.UP))
        assertEquals(SetupTarget.DisplayRow(DisplayOption.UI_SCALE), moveDisplayFocus(onRow, SetupMove.DOWN))
        val onLastRow = state.copy(focused = SetupTarget.DisplayRow(DisplayOption.UI_SCALE))
        assertEquals(next, moveDisplayFocus(onLastRow, SetupMove.DOWN))
    }
}
