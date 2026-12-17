package com.nendo.argosy.libretro.shader

import java.io.File
import javax.imageio.ImageIO

internal actual fun decodeTextureArgb(file: File): TextureArgb? {
    val image = runCatching { ImageIO.read(file) }.getOrNull() ?: return null
    return TextureArgb(image.getRGB(0, 0, image.width, image.height, null, 0, image.width), image.width, image.height)
}
