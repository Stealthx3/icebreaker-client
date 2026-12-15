package com.nendo.argosy.platform.image

import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asComposeImageBitmap
import coil3.request.SuccessResult
import coil3.toBitmap
import coil3.ImageLoader
import coil3.PlatformContext as CoilContext
import coil3.SingletonImageLoader
import com.nendo.argosy.platform.PlatformContext

actual class PlatformImageLoader(private val loader: ImageLoader) {
    actual fun enqueue(request: ImageRequest) {
        loader.enqueue(request.toCoil())
    }

    actual suspend fun loadBitmap(request: ImageRequest): ImageBitmap? =
        (loader.execute(request.toCoil()) as? SuccessResult)?.image?.toBitmap()?.asComposeImageBitmap()
}

actual val PlatformContext.imageLoader: PlatformImageLoader
    get() = PlatformImageLoader(SingletonImageLoader.get(CoilContext.INSTANCE))
