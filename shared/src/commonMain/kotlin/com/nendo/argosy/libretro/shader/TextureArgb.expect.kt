package com.nendo.argosy.libretro.shader

import java.io.File

class TextureArgb(val pixels: IntArray, val width: Int, val height: Int) {
    operator fun component1(): IntArray = pixels
    operator fun component2(): Int = width
    operator fun component3(): Int = height
}

/**
 * The unscaled, unpremultiplied ARGB pixels of an image [file], or null when it does not decode.
 */
internal expect fun decodeTextureArgb(file: File): TextureArgb?
