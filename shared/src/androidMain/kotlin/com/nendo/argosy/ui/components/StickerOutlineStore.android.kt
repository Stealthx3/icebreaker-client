package com.nendo.argosy.ui.components

import com.nendo.argosy.platform.PlatformContext as Context
import com.nendo.argosy.platform.startActivity
import com.nendo.argosy.platform.getApplicationInfo
import com.nendo.argosy.platform.getApplicationLabel
import com.nendo.argosy.platform.applicationContext
import com.nendo.argosy.platform.packageName
import com.nendo.argosy.platform.getSystemService
import com.nendo.argosy.platform.getExternalFilesDir
import com.nendo.argosy.platform.externalCacheDir
import com.nendo.argosy.platform.dataDir
import com.nendo.argosy.platform.packageManager
import com.nendo.argosy.platform.getPackageInfo
import com.nendo.argosy.platform.getLaunchIntentForPackage
import com.nendo.argosy.platform.addFlags
import com.nendo.argosy.platform.versionName
import com.nendo.argosy.platform.assets
import com.nendo.argosy.platform.contentResolver
import com.nendo.argosy.platform.getSharedPreferences
import com.nendo.argosy.platform.list
import com.nendo.argosy.platform.open
import com.nendo.argosy.platform.cacheDir
import com.nendo.argosy.platform.filesDir
import com.nendo.argosy.platform.getQuantityString
import com.nendo.argosy.platform.getString
import com.nendo.argosy.platform.resources
import com.nendo.argosy.platform.PlatformBitmap as Bitmap
import com.nendo.argosy.platform.config
import com.nendo.argosy.platform.copy
import com.nendo.argosy.platform.getPixel
import com.nendo.argosy.platform.height
import com.nendo.argosy.platform.recycle
import com.nendo.argosy.platform.setPixels
import com.nendo.argosy.platform.width
import com.nendo.argosy.platform.PlatformBitmaps
import com.nendo.argosy.platform.PlatformBitmapConfig
import com.nendo.argosy.platform.PlatformBitmapFactory as BitmapFactory
import android.graphics.Canvas
import android.graphics.Paint
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.ColorFilter
import androidx.compose.ui.graphics.ImageBitmap
import com.nendo.argosy.platform.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import com.nendo.argosy.platform.LocalPlatformContext as LocalContext
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import com.nendo.argosy.domain.model.StickerOutline
import com.nendo.argosy.domain.model.StickerOutlineColor
import com.nendo.argosy.domain.model.StickerOutlineWidth
import com.nendo.argosy.ui.common.rememberFileImageModel
import com.nendo.argosy.ui.theme.LocalArgosyTheme
import com.nendo.argosy.ui.theme.generated.ColorTokens
import com.nendo.argosy.ui.theme.generated.ComponentDefaults
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import java.io.File
import java.security.MessageDigest
import kotlin.math.cos
import kotlin.math.roundToInt
import kotlin.math.sin
import com.nendo.argosy.platform.image.bitmap
import com.nendo.argosy.platform.image.intrinsicHeight
import com.nendo.argosy.platform.image.intrinsicWidth

internal actual object StickerOutlineStore {
    private val lock = Mutex()

    actual suspend fun load(context: Context, path: String, widthRatio: Float): OutlinedSticker? =
        withContext(Dispatchers.IO) {
            val source = File(path)
            if (!source.isFile) return@withContext null
            val sticker = decodeBounded(path) ?: return@withContext null
            val padPx = (minOf(sticker.width, sticker.height) * widthRatio).roundToInt().coerceAtLeast(1)
            val key = stickerOutlineCacheKey(path, source.lastModified(), source.length(), widthRatio)
            val cached = File(File(context.cacheDir, OUTLINE_CACHE_DIR), "$key.png")
            val outline = lock.withLock {
                cached.takeIf { it.isFile }?.let { BitmapFactory.decodeFile(it.path) }
                    ?: traceOutline(sticker, padPx).also { write(cached, it) }
            }
            OutlinedSticker(sticker.asImageBitmap(), outline.asImageBitmap(), padPx)
        }

    private fun decodeBounded(path: String): Bitmap? {
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeFile(path, bounds)
        if (bounds.outWidth <= 0 || bounds.outHeight <= 0) return null
        var sample = 1
        while (maxOf(bounds.outWidth, bounds.outHeight) / (sample * 2) >= STICKER_DECODE_MAX_SIDE) sample *= 2
        return BitmapFactory.decodeFile(path, BitmapFactory.Options().apply { inSampleSize = sample })
    }

    private fun traceOutline(sticker: Bitmap, padPx: Int): Bitmap {
        val mask = sticker.extractAlpha()
        val out = PlatformBitmaps.createBitmap(sticker.width + padPx * 2, sticker.height + padPx * 2, PlatformBitmapConfig.ARGB_8888)
        val canvas = Canvas(out)
        val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = com.nendo.argosy.platform.PlatformColor.WHITE }
        for (ring in 1..OUTLINE_RINGS) {
            val radius = padPx * ring / OUTLINE_RINGS.toFloat()
            for (step in 0 until OUTLINE_DIRECTIONS) {
                val angle = 2.0 * Math.PI * step / OUTLINE_DIRECTIONS
                canvas.drawBitmap(
                    mask,
                    padPx + (radius * cos(angle)).toFloat(),
                    padPx + (radius * sin(angle)).toFloat(),
                    paint
                )
            }
        }
        mask.recycle()
        return out
    }

    private fun write(file: File, bitmap: Bitmap) {
        runCatching {
            file.parentFile?.mkdirs()
            file.outputStream().use { bitmap.compress(Bitmap.CompressFormat.PNG, 100, it) }
        }
    }
}
