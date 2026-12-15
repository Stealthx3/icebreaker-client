package com.nendo.argosy.platform

import android.graphics.Bitmap
import java.io.OutputStream

actual fun PlatformBitmap.writeJpeg(output: OutputStream, quality: Int): Boolean = compress(Bitmap.CompressFormat.JPEG, quality, output)
