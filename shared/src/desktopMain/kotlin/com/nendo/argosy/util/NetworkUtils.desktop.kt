package com.nendo.argosy.util

import com.nendo.argosy.platform.PlatformContext as Context
import com.nendo.argosy.platform.cacheDir
import com.nendo.argosy.platform.filesDir
import com.nendo.argosy.platform.getQuantityString
import com.nendo.argosy.platform.getString
import com.nendo.argosy.platform.resources

actual object NetworkUtils {
    actual fun isOnline(context: Context): Boolean = false

    actual fun isMetered(context: Context): Boolean = false
}
