package com.nendo.argosy.ui.components.keyboard

import com.nendo.argosy.platform.PlatformContext
import java.awt.Toolkit
import java.awt.datatransfer.DataFlavor
import java.awt.datatransfer.FlavorListener

actual class KeyboardClipboard actual constructor(context: PlatformContext) {
    private val clipboard = runCatching { Toolkit.getDefaultToolkit().systemClipboard }.getOrNull()

    actual fun firstText(): String? = runCatching {
        clipboard?.getData(DataFlavor.stringFlavor) as? String
    }.getOrNull()

    actual fun holdsText(): Boolean = runCatching {
        clipboard?.isDataFlavorAvailable(DataFlavor.stringFlavor)
    }.getOrNull() == true

    actual fun watch(onChange: () -> Unit): AutoCloseable {
        val listener = FlavorListener { onChange() }
        clipboard?.addFlavorListener(listener)
        return AutoCloseable { clipboard?.removeFlavorListener(listener) }
    }
}
