package com.nendo.argosy.ui.components.keyboard

import com.nendo.argosy.platform.PlatformContext
import java.util.Locale

internal actual fun enabledKeyboardLanguageTags(context: PlatformContext): List<String> =
    listOf(Locale.getDefault().toLanguageTag())
