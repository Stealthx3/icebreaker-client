package com.nendo.argosy.ui.theme

import java.util.concurrent.ConcurrentHashMap
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.platform.Font
import com.nendo.argosy.platform.PlatformContext
import com.nendo.argosy.platform.filesDir
import org.jetbrains.skia.Data
import org.jetbrains.skia.FontMgr
import java.io.File

actual object CustomFontLoader {
    private val loaded = ConcurrentHashMap<String, FontFamily>()

    actual fun fontsDir(context: PlatformContext): File = File(context.filesDir, "fonts")

    /**
     * [loadFamily] remembered by path for the life of the process. A failed load is not remembered.
     */
    actual fun loadFamilyCached(path: String): FontFamily? =
        loaded[path] ?: loadFamily(path)?.also { loaded[path] = it }

    /**
     * The already-loaded families for [displayPath] and [bodyPath], or null when a non-null path
     * has not been loaded yet. Reads no file.
     */
    actual fun loadedFamilies(displayPath: String?, bodyPath: String?): CustomFontFamilies? {
        val display = displayPath?.let { loaded[it] ?: return null }
        val body = bodyPath?.let { loaded[it] ?: return null }
        return CustomFontFamilies(display = display, body = body)
    }

    actual fun forget(path: String) {
        loaded.remove(path)
    }

    actual fun loadFamily(path: String): FontFamily? {
        val file = File(path)
        if (!file.isFile) return null
        return runCatching { FontFamily(Font(file)) }.getOrNull()
    }

    actual fun validate(file: File) {
        val typeface = FontMgr.default.makeFromData(Data.makeFromBytes(file.readBytes()))
        check(typeface != null) { "Typeface could not be loaded" }
    }
}
