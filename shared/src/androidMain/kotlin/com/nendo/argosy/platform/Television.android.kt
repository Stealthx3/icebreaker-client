package com.nendo.argosy.platform

import android.content.pm.PackageManager
import com.nendo.argosy.platform.PlatformContext

actual fun isTelevision(context: PlatformContext): Boolean = context.packageManager.hasSystemFeature(PackageManager.FEATURE_LEANBACK)
