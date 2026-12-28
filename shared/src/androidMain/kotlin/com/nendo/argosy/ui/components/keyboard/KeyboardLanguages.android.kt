package com.nendo.argosy.ui.components.keyboard

import android.content.Context

internal actual fun enabledKeyboardLanguageTags(context: Context): List<String> {
    val imm = com.nendo.argosy.platform.PlatformInputMethod.manager(context) ?: return emptyList()
    return runCatching {
        imm.enabledInputMethodList.flatMap { info ->
            imm.getEnabledInputMethodSubtypeList(info, true).mapNotNull { subtype ->
                subtype.languageTag.ifEmpty { subtype.locale.replace('_', '-') }.takeIf { it.isNotEmpty() }
            }
        }
    }.getOrDefault(emptyList())
}
