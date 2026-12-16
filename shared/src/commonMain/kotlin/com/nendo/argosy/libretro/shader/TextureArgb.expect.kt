package com.nendo.argosy.libretro.shader

import java.io.File

class TextureArgb(val pixels: IntArray, val width: Int, val height: Int) {
    operator fun component1(): IntArray = pixels
    operator fun component2(): Int = width
    operator fun component3(): Int = height
}

internal expect fun decodeTextureArgb(file: File): TextureArgb?
