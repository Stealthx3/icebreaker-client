package com.nendo.argosy.core.media

import java.io.File

actual object MediaFileProbe {
    actual fun check(path: String): MediaFileCheck =
        if (isReadable(path)) MediaFileCheck.USABLE else MediaFileCheck.UNREADABLE

    actual fun isReadable(path: String): Boolean = runCatching {
        val file = File(path)
        file.isFile && file.canRead() && file.length() > 0L
    }.getOrDefault(false)
}
