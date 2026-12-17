package com.nendo.argosy.platform

import kotlin.test.Test
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class BuiltInPadsTest {

    @Test
    fun theSteamDeckAndRogAllyXPadsAreBuiltIn() {
        assertFalse(pad(0x28de, 0x1205).isExternal)
        assertFalse(pad(0x0b05, 0x1b4c).isExternal)
    }

    @Test
    fun otherPadsStayExternal() {
        assertTrue(pad(0x045e, 0x028e).isExternal)
        assertTrue(pad(0x28de, 0x11ff).isExternal)
        assertTrue(pad(0x054c, 0x0ce6).isExternal)
    }

    private fun pad(vendor: Int, product: Int) = PlatformInputDevice(1, "pad", vendor, product, "descriptor")
}
