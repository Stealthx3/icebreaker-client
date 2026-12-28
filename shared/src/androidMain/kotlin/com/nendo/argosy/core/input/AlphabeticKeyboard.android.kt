package com.nendo.argosy.core.input

import android.view.InputDevice
import com.nendo.argosy.platform.PlatformInputDevice

actual fun PlatformInputDevice.isAlphabeticKeyboard(): Boolean = keyboardType == InputDevice.KEYBOARD_TYPE_ALPHABETIC
