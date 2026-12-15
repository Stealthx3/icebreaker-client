package com.nendo.argosy.libretro.shader

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import java.io.File

internal actual fun decodeTextureArgb(file: File): TextureArgb? {
    val options = BitmapFactory.Options().apply {
        inPreferredConfig = Bitmap.Config.ARGB_8888
        inPremultiplied = false
        inScaled = false
    }
    val bitmap = BitmapFactory.decodeFile(file.absolutePath, options) ?: return null
    return try {
        val argb = IntArray(bitmap.width * bitmap.height)
        bitmap.getPixels(argb, 0, bitmap.width, 0, 0, bitmap.width, bitmap.height)
        TextureArgb(argb, bitmap.width, bitmap.height)
    } finally {
        bitmap.recycle()
    }
}
