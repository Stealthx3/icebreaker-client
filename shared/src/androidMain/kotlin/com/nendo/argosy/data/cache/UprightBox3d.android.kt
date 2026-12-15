package com.nendo.argosy.data.cache

import android.graphics.BitmapShader
import android.graphics.Canvas
import android.graphics.Matrix
import android.graphics.Paint
import android.graphics.Path
import android.graphics.Shader
import com.nendo.argosy.platform.PlatformBitmap as Bitmap
import com.nendo.argosy.platform.PlatformBitmapConfig
import com.nendo.argosy.platform.PlatformBitmapFactory as BitmapFactory
import com.nendo.argosy.platform.PlatformBitmaps
import com.nendo.argosy.platform.asImageBitmap
import com.nendo.argosy.platform.config
import com.nendo.argosy.platform.copy
import com.nendo.argosy.platform.getPixel
import com.nendo.argosy.platform.height
import com.nendo.argosy.platform.recycle
import com.nendo.argosy.platform.setPixels
import com.nendo.argosy.platform.width
import java.io.File
import java.io.FileOutputStream
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.roundToInt
import kotlin.math.sin

internal actual fun redrawUprightBox3d(source: File, target: File): UprightBox3dRedraw {
    val bitmap = BitmapFactory.decodeFile(source.absolutePath) ?: return UprightBox3dRedraw.FAILED
    try {
        if (!bitmap.hasAlpha()) return UprightBox3dRedraw.FLAT
        val (left, right) = edgeProfile(bitmap)
        val faces = UprightBox3d.detect(left, right) ?: return UprightBox3dRedraw.FLAT
        val upright = renderUpright(bitmap, faces)
        try {
            val written = FileOutputStream(target).use { upright.compress(Bitmap.CompressFormat.PNG, 100, it) }
            return if (written) UprightBox3dRedraw.UPRIGHT else UprightBox3dRedraw.FAILED
        } finally {
            upright.recycle()
        }
    } finally {
        bitmap.recycle()
    }
}

private fun edgeProfile(bitmap: Bitmap): Pair<IntArray, IntArray> {
    val width = bitmap.width
    val row = IntArray(width)
    val left = IntArray(bitmap.height) { -1 }
    val right = IntArray(bitmap.height) { -1 }
    for (y in 0 until bitmap.height) {
        bitmap.getPixels(row, 0, width, 0, y, width, 1)
        val first = row.indexOfFirst { it ushr 24 >= UprightBox3d.ALPHA_THRESHOLD }
        if (first < 0) continue
        left[y] = first
        right[y] = row.indexOfLast { it ushr 24 >= UprightBox3d.ALPHA_THRESHOLD }
    }
    return left to right
}

private fun renderUpright(source: Bitmap, faces: UprightBox3d.Faces): Bitmap {
    val layout = UprightBox3d.layout
    val width = faces.foldWidth.roundToInt().coerceAtLeast(1)
    val height = (width / layout.aspect).roundToInt().coerceAtLeast(1)
    val out = PlatformBitmaps.createBitmap(width, height, PlatformBitmapConfig.ARGB_8888)
    val canvas = Canvas(out)
    drawFace(canvas, source, faces.spine, layout.side.scaledBy(width.toFloat()))
    drawFace(canvas, source, faces.front, layout.front.scaledBy(width.toFloat()))
    return out
}

private fun drawFace(canvas: Canvas, source: Bitmap, src: FloatArray, dst: FloatArray) {
    val matrix = Matrix()
    if (!matrix.setPolyToPoly(src, 0, dst, 0, 4)) return
    val shader = BitmapShader(source, Shader.TileMode.CLAMP, Shader.TileMode.CLAMP).apply { setLocalMatrix(matrix) }
    val paint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG).apply { this.shader = shader }
    val path = Path().apply {
        moveTo(dst[0], dst[1])
        lineTo(dst[2], dst[3])
        lineTo(dst[4], dst[5])
        lineTo(dst[6], dst[7])
        close()
    }
    canvas.drawPath(path, paint)
}

private fun FloatArray.scaledBy(factor: Float): FloatArray = FloatArray(size) { this[it] * factor }
