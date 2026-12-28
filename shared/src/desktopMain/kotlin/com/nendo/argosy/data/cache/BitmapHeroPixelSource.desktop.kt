package com.nendo.argosy.data.cache

import java.awt.RenderingHints
import java.awt.image.BufferedImage
import java.io.File
import javax.imageio.ImageIO
import kotlin.math.max
import kotlin.math.roundToInt

actual object BitmapHeroPixelSource : HeroPixelSource {
    actual override fun aspect(file: File): Float? = runCatching {
        ImageIO.createImageInputStream(file).use { input ->
            val reader = ImageIO.getImageReaders(input).asSequence().firstOrNull() ?: return null
            try {
                reader.input = input
                reader.getWidth(0).toFloat() / reader.getHeight(0)
            } finally {
                reader.dispose()
            }
        }
    }.getOrNull()

    actual override fun pixels(file: File, longSide: Int): HeroPixels? {
        val image = runCatching { ImageIO.read(file) }.getOrNull() ?: return null
        val scale = (longSide.toFloat() / max(image.width, image.height)).coerceAtMost(1f)
        val width = (image.width * scale).roundToInt().coerceAtLeast(1)
        val height = (image.height * scale).roundToInt().coerceAtLeast(1)
        val scaled = BufferedImage(width, height, BufferedImage.TYPE_INT_ARGB)
        val graphics = scaled.createGraphics()
        graphics.setRenderingHint(RenderingHints.KEY_INTERPOLATION, RenderingHints.VALUE_INTERPOLATION_BILINEAR)
        graphics.drawImage(image, 0, 0, width, height, null)
        graphics.dispose()
        return HeroPixels(scaled.getRGB(0, 0, width, height, null, 0, width), width, height)
    }
}
