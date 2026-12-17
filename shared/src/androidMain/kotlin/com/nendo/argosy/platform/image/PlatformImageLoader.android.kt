package com.nendo.argosy.platform.image

import android.graphics.drawable.BitmapDrawable
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import coil.request.SuccessResult
import coil.ImageLoader
import coil.imageLoader as coilImageLoader
import com.nendo.argosy.platform.PlatformContext

actual class PlatformImageLoader(private val loader: ImageLoader) {
    actual fun enqueue(request: ImageRequest) {
        loader.enqueue(request.toCoil())
    }

    actual suspend fun loadBitmap(request: ImageRequest): ImageBitmap? =
        ((loader.execute(request.toCoil()) as? SuccessResult)?.drawable as? BitmapDrawable)?.bitmap?.asImageBitmap()
}

actual val PlatformContext.imageLoader: PlatformImageLoader get() = PlatformImageLoader(coilImageLoader)
