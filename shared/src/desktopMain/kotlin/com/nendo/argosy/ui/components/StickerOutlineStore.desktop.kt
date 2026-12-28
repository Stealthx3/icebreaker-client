package com.nendo.argosy.ui.components

import androidx.compose.ui.graphics.toComposeImageBitmap
import com.nendo.argosy.platform.PlatformContext
import com.nendo.argosy.platform.cacheDir
import com.nendo.argosy.util.Logger
import java.io.File
import kotlin.math.cos
import kotlin.math.roundToInt
import kotlin.math.sin
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import org.jetbrains.skia.BlendMode
import org.jetbrains.skia.ColorFilter
import org.jetbrains.skia.EncodedImageFormat
import org.jetbrains.skia.Image
import org.jetbrains.skia.Paint
import org.jetbrains.skia.Rect
import org.jetbrains.skia.Surface

internal actual object StickerOutlineStore {
    private val lock = Mutex()

    actual suspend fun load(context: PlatformContext, path: String, widthRatio: Float): OutlinedSticker? =
        withContext(Dispatchers.IO) {
            val source = File(path)
            if (!source.isFile) return@withContext null
            val sticker = decodeBounded(source) ?: return@withContext null
            val padPx = (minOf(sticker.width, sticker.height) * widthRatio).roundToInt().coerceAtLeast(1)
            val key = stickerOutlineCacheKey(path, source.lastModified(), source.length(), widthRatio)
            val cached = File(File(context.cacheDir, OUTLINE_CACHE_DIR), "$key.png")
            val outline = lock.withLock { decode(cached) ?: traceOutline(sticker, padPx).also { write(cached, it) } }
            OutlinedSticker(sticker.toComposeImageBitmap(), outline.toComposeImageBitmap(), padPx)
        }

    private fun decode(file: File): Image? =
        if (file.isFile) runCatching { Image.makeFromEncoded(file.readBytes()) }.getOrNull() else null

    private fun decodeBounded(file: File): Image? {
        val full = decode(file) ?: return null
        val scale = STICKER_DECODE_MAX_SIDE.toFloat() / maxOf(full.width, full.height)
        if (scale >= 1f) return full
        val width = (full.width * scale).roundToInt().coerceAtLeast(1)
        val height = (full.height * scale).roundToInt().coerceAtLeast(1)
        val surface = Surface.makeRasterN32Premul(width, height)
        surface.canvas.drawImageRect(full, Rect.makeWH(width.toFloat(), height.toFloat()))
        return surface.makeImageSnapshot()
    }

    private fun traceOutline(sticker: Image, padPx: Int): Image {
        val surface = Surface.makeRasterN32Premul(sticker.width + padPx * 2, sticker.height + padPx * 2)
        val paint = Paint().apply { colorFilter = ColorFilter.makeBlend(org.jetbrains.skia.Color.WHITE, BlendMode.SRC_IN) }
        for (ring in 1..OUTLINE_RINGS) {
            val radius = padPx * ring / OUTLINE_RINGS.toFloat()
            for (step in 0 until OUTLINE_DIRECTIONS) {
                val angle = 2.0 * Math.PI * step / OUTLINE_DIRECTIONS
                surface.canvas.drawImage(
                    sticker,
                    padPx + (radius * cos(angle)).toFloat(),
                    padPx + (radius * sin(angle)).toFloat(),
                    paint
                )
            }
        }
        return surface.makeImageSnapshot()
    }

    private fun write(file: File, image: Image) {
        runCatching {
            file.parentFile?.mkdirs()
            image.encodeToData(EncodedImageFormat.PNG)?.let { file.writeBytes(it.bytes) }
        }.onFailure { Logger.warn("StickerOutline", "Sticker outline cache write failed", it) }
    }
}
