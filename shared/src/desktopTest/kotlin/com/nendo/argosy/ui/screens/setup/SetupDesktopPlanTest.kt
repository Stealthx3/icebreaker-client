package com.nendo.argosy.ui.screens.setup

import com.nendo.argosy.data.model.SandboxPermission
import com.nendo.argosy.data.model.SandboxPermissionReport
import com.nendo.argosy.domain.model.SetupFacts
import com.nendo.argosy.domain.setup.SetupRouter
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse

class SetupDesktopPlanTest {
    private val desktop = SetupOffers(desktop = true)

    private val requiredMet = SetupFacts(
        librarySignedIn = true,
        librarySourceConfirmed = true,
        allFilesAccess = true,
        usageAccess = true,
        notifications = true,
        romFolderPresent = true,
        romFolderConfirmed = true,
        saveSyncAnswered = true,
        defaultHome = true
    )

    @Test
    fun desktopPlanHasItsOwnPagesAndNoAndroidOnes() {
        val everything = desktop.copy(platforms = true, buttonCheck = true, sandboxGrants = true, dualScreen = true)
        assertEquals(
            listOf(
                SetupPage.WELCOME, SetupPage.DISPLAY_PROFILE, SetupPage.LIBRARY, SetupPage.PERMISSIONS,
                SetupPage.FOLDERS, SetupPage.SAVE_SYNC, SetupPage.PLATFORMS, SetupPage.EMULATORS,
                SetupPage.CONTROLLER, SetupPage.BUTTON_CHECK, SetupPage.THEME, SetupPage.HOME_LAYOUT,
                SetupPage.LIBRARY_LOOK, SetupPage.DONE
            ),
            setupPlan(everything)
        )
    }

    @Test
    fun permissionsAndPlatformsAreLeftOutWhenNothingNeedsThem() {
        val plan = setupPlan(desktop)
        assertFalse(SetupPage.PERMISSIONS in plan)
        assertFalse(SetupPage.PLATFORMS in plan)
        assertEquals(SetupPage.FOLDERS, nextPage(SetupPage.LIBRARY, plan, SetupRouter.derive(requiredMet)))
    }

    @Test
    fun theAndroidPlanHasNoDesktopPage() {
        val plan = setupPlan(SetupOffers(platforms = true, dualScreen = true, buttonCheck = true))
        assertFalse(SetupPage.DISPLAY_PROFILE in plan)
        assertFalse(SetupPage.EMULATORS in plan)
    }

    @Test
    fun anInstallThatFinishedTheOldWizardStaysOutOfSetup() {
        assertFalse(SetupRouter.needsSetup(requiredMet.copy(flowFinished = true)))
    }

    @Test
    fun anUnfinishedRunResumesAtTheFirstDesktopPageNotSeen() {
        val plan = setupPlan(desktop)
        val state = SetupRouter.derive(requiredMet)
        assertEquals(SetupPage.DISPLAY_PROFILE, entryPage(state, requiredMet, plan))
        val displaySeen = requiredMet.copy(pagesSeen = setOf("display_profile"))
        assertEquals(SetupPage.EMULATORS, entryPage(state, displaySeen, plan))
    }

    @Test
    fun permissionsPageListsOnlyWhatTheSandboxLacks() {
        val granted = SandboxPermission.entries.associateWith { it != SandboxPermission.STEAM_FOLDERS }
        val sandbox = SetupSandboxState(SandboxPermissionReport(sandboxed = true, granted = granted))
        val state = SetupUiState(
            page = SetupPage.PERMISSIONS,
            offers = desktop.copy(sandboxGrants = true),
            facts = requiredMet,
            desktop = SetupDesktopState(sandbox = sandbox)
        )
        val steam = SetupTarget.Sandbox(SandboxPermission.STEAM_FOLDERS)
        assertEquals(listOf<SetupTarget>(steam), contentTargetsFor(state))
        assertEquals(steam, sandboxFocus(state))
        val done = sandbox.copy(granted = setOf(SandboxPermission.STEAM_FOLDERS))
        assertEquals(null, sandboxFocus(state.copy(desktop = SetupDesktopState(sandbox = done))))
    }

    @Test
    fun theSteamOfferIsASecondActionUntilItSucceeds() {
        fun actions(steam: SetupSteamState) = actionsFor(
            SetupUiState(
                page = SetupPage.DONE,
                offers = desktop,
                facts = requiredMet,
                desktop = SetupDesktopState(steam = steam)
            )
        ).map { it.id }
        assertEquals(listOf(SetupActionId.PRIMARY), actions(SetupSteamState()))
        assertEquals(
            listOf(SetupActionId.ADD_TO_STEAM, SetupActionId.PRIMARY),
            actions(SetupSteamState(offered = true))
        )
        assertEquals(listOf(SetupActionId.PRIMARY), actions(SetupSteamState(offered = true, result = true)))
    }
}
