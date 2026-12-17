package com.nendo.argosy.platform

import java.io.OutputStream

expect fun PlatformBitmap.writeJpeg(output: OutputStream, quality: Int): Boolean
