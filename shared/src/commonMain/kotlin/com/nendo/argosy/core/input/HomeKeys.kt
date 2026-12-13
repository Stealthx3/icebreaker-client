package com.nendo.argosy.core.input

import com.nendo.argosy.platform.PlatformInputDevice as InputDevice
import com.nendo.argosy.platform.controllerNumber
import com.nendo.argosy.platform.descriptor
import com.nendo.argosy.platform.id
import com.nendo.argosy.platform.isEnabled
import com.nendo.argosy.platform.isExternal
import com.nendo.argosy.platform.isVirtual
import com.nendo.argosy.platform.name
import com.nendo.argosy.platform.productId
import com.nendo.argosy.platform.sources
import com.nendo.argosy.platform.vendorId
import com.nendo.argosy.platform.PlatformKeyEvent as KeyEvent
import com.nendo.argosy.platform.action
import com.nendo.argosy.platform.device
import com.nendo.argosy.platform.deviceId
import com.nendo.argosy.platform.downTime
import com.nendo.argosy.platform.eventTime
import com.nendo.argosy.platform.isFromSource
import com.nendo.argosy.platform.keyCode
import com.nendo.argosy.platform.metaState
import com.nendo.argosy.platform.repeatCount
import com.nendo.argosy.platform.scanCode
import com.nendo.argosy.platform.source
import com.nendo.argosy.core.input.AndroidKeyCodes
import com.nendo.argosy.util.AynThor

/**
 * Every key Argosy reads as Home. Devices disagree on what their Home button sends: most send
 * [AndroidKeyCodes.KEYCODE_HOME], Retroid handhelds send [AndroidKeyCodes.KEYCODE_MOVE_HOME], and a controller's
 * guide button sends [AndroidKeyCodes.KEYCODE_BUTTON_MODE]. MOVE_HOME counts only from a device without
 * a letter keyboard, so a keyboard's Home key keeps moving the text cursor.
 */
object HomeKeys {

    /**
     * The keycodes a device's own Home button may send. Never bindable: the system or Argosy's
     * accessibility service takes them before an emulator could.
     */
    val SYSTEM: Set<Int> = setOf(AndroidKeyCodes.KEYCODE_HOME, AndroidKeyCodes.KEYCODE_MOVE_HOME)

    /**
     * [SYSTEM] plus the guide button, for the global combos, where the guide already means Home.
     */
    val RESERVED: Set<Int> = SYSTEM + AndroidKeyCodes.KEYCODE_BUTTON_MODE

    /**
     * Scancode of the AYN button on the AYN Thor. Its key layout maps it to
     * [AndroidKeyCodes.KEYCODE_HOME], and the system opens the AYN menu only when it receives the
     * original event, so on a Thor Argosy never reads it as Home.
     */
    const val THOR_AYN_BUTTON_SCANCODE = 194

    fun isSystemHome(event: KeyEvent): Boolean = isSystemHome(event.keyCode, event.device, event.scanCode)

    fun isSystemHome(
        keyCode: Int,
        device: InputDevice?,
        scanCode: Int = 0,
        onAynThor: Boolean = AynThor.matches()
    ): Boolean = when (keyCode) {
        AndroidKeyCodes.KEYCODE_HOME -> !(onAynThor && scanCode == THOR_AYN_BUTTON_SCANCODE)
        AndroidKeyCodes.KEYCODE_MOVE_HOME -> device?.keyboardType != InputDevice.KEYBOARD_TYPE_ALPHABETIC
        else -> false
    }

    fun isGuide(keyCode: Int): Boolean = keyCode == AndroidKeyCodes.KEYCODE_BUTTON_MODE

    fun isHome(event: KeyEvent): Boolean = isGuide(event.keyCode) || isSystemHome(event)
}
