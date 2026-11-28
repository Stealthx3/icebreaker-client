package com.nendo.argosy.data.emulator

import com.nendo.argosy.platform.PlatformContext
import com.nendo.argosy.platform.getPackageInfo
import com.nendo.argosy.platform.packageManager

actual object EdenInstall {
    actual fun dataRoot(context: PlatformContext): String? {
        val pm = context.packageManager
        val edenPackage = BiosPathRegistry.EDEN_PACKAGES.firstOrNull { pkg ->
            runCatching { pm.getPackageInfo(pkg, 0) }.isSuccess
        } ?: return null
        return BiosPathRegistry.getEdenDataPath(edenPackage)
    }
}
