package com.nendo.argosy.platform

import java.io.OutputStream

actual fun PlatformBitmap.writeJpeg(output: OutputStream, quality: Int): Boolean = false
