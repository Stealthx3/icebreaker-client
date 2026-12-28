package com.nendo.argosy.data.emulator

import android.content.pm.PackageManager
import com.nendo.argosy.platform.PlatformContext

actual fun installedAppUid(context: PlatformContext, packageName: String): Int? = try {
    context.packageManager.getApplicationInfo(packageName, 0).uid
} catch (_: PackageManager.NameNotFoundException) {
    null
}
