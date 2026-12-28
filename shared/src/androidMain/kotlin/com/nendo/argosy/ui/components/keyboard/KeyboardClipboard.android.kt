package com.nendo.argosy.ui.components.keyboard

import android.content.ClipDescription
import android.content.ClipboardManager
import android.content.Context

actual class KeyboardClipboard actual constructor(private val context: Context) {
    private val manager = context.getSystemService(ClipboardManager::class.java)

    actual fun firstText(): String? =
        manager?.primaryClip?.takeIf { it.itemCount > 0 }?.getItemAt(0)?.coerceToText(context)?.toString()

    actual fun holdsText(): Boolean =
        manager?.primaryClipDescription?.let {
            it.hasMimeType(ClipDescription.MIMETYPE_TEXT_PLAIN) || it.hasMimeType(ClipDescription.MIMETYPE_TEXT_HTML) ||
                it.hasMimeType(ClipDescription.MIMETYPE_TEXT_URILIST)
        } == true

    actual fun watch(onChange: () -> Unit): AutoCloseable {
        val listener = ClipboardManager.OnPrimaryClipChangedListener { onChange() }
        manager?.addPrimaryClipChangedListener(listener)
        return AutoCloseable { manager?.removePrimaryClipChangedListener(listener) }
    }
}
