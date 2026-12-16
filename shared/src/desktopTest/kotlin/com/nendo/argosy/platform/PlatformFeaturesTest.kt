package com.nendo.argosy.platform

import com.nendo.argosy.ui.screens.settings.SettingsUiState
import com.nendo.argosy.ui.navigation.NavRing
import com.nendo.argosy.ui.navigation.Screen
import com.nendo.argosy.ui.screens.settings.ControlsState
import com.nendo.argosy.ui.screens.settings.sections.MainSettingsItem
import com.nendo.argosy.ui.screens.settings.sections.mainSettingsItemAtFocusIndex
import com.nendo.argosy.ui.screens.settings.sections.mainSettingsMaxFocusIndex
import com.nendo.argosy.ui.screens.setup.SetupOffers
import com.nendo.argosy.ui.screens.setup.SetupPage
import com.nendo.argosy.ui.screens.setup.offersPlatforms
import com.nendo.argosy.ui.screens.setup.setupPlan
import kotlin.test.Test
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class PlatformFeaturesTest {
    private val removedTokens = listOf(Screen.Social.route, Screen.QuayPass.route, Screen.MediaLibrary.route).map(NavRing::token)

    @Test
    fun desktopOffersNoneOfTheRemovedFeatures() {
        assertFalse(PlatformFeatures.steam)
        assertFalse(PlatformFeatures.jellyfin)
        assertFalse(PlatformFeatures.social)
        assertFalse(PlatformFeatures.deviceSettings)
        assertFalse(PlatformFeatures.builtInEmulation)
        assertFalse(PlatformFeatures.dualScreen)
        assertFalse(PlatformFeatures.selfUpdate)
        assertFalse(PlatformFeatures.systemApp)
    }

    @Test
    fun mainSettingsHasNoRowForARemovedFeature() {
        val controls = SettingsUiState(controls = ControlsState())
        val items = (0..mainSettingsMaxFocusIndex(controls)).mapNotNull { mainSettingsItemAtFocusIndex(it, controls) }
        val removed = listOf(
            MainSettingsItem.BuiltinEmulator, MainSettingsItem.Steam, MainSettingsItem.Jellyfin,
            MainSettingsItem.Social, MainSettingsItem.DeviceSettings
        )
        assertTrue(items.isNotEmpty())
        assertTrue(items.none { it in removed }, "visible: $items")
    }

    @Test
    fun drawerAndRingHaveNoSocialCheckInOrMediaPage() {
        assertTrue(NavRing.PAGES.none { NavRing.token(it.route) in removedTokens })
        assertTrue(NavRing.resolve(null).none { it in removedTokens })
        assertTrue(NavRing.resolve(removedTokens).none { it in removedTokens })
        assertTrue(NavRing.rows(NavRing.resolve(null)).none { it in removedTokens })
    }

    @Test
    fun setupOffersPlatformsOnTheirCountAloneWithoutBuiltInEmulation() {
        assertFalse(offersPlatforms(platformCount = 4, missingCoreCount = 0))
        assertTrue(offersPlatforms(platformCount = 12, missingCoreCount = 0))
        val plan = setupPlan(SetupOffers(desktop = PlatformFeatures.desktopWindow))
        assertFalse(SetupPage.PLATFORMS in plan)
        assertFalse(SetupPage.SCREENS in plan)
        assertFalse(SetupPage.ACCESSIBILITY in plan)
    }
}
