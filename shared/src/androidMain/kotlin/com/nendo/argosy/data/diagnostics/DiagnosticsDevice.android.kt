package com.nendo.argosy.data.diagnostics

import android.os.Build
import android.os.Process
import com.nendo.argosy.config.AppBuildConfig
import com.nendo.argosy.data.update.BuildChannel

internal actual fun diagnosticsBuildFields(): List<Pair<String, Any?>> = listOf(
    "build_type" to if (AppBuildConfig.DEBUG) "debug" else "release",
    "prerelease" to BuildChannel.isPrereleaseBuild
)

internal actual fun diagnosticsDeviceFields(): List<Pair<String, Any?>> = listOf(
    "manufacturer" to Build.MANUFACTURER,
    "brand" to Build.BRAND,
    "model" to Build.MODEL,
    "device" to Build.DEVICE,
    "product" to Build.PRODUCT,
    "hardware" to Build.HARDWARE,
    "board" to Build.BOARD,
    "soc" to socText(),
    "android_release" to Build.VERSION.RELEASE,
    "sdk" to Build.VERSION.SDK_INT,
    "security_patch" to Build.VERSION.SECURITY_PATCH,
    "build_id" to Build.DISPLAY,
    "abis" to Build.SUPPORTED_ABIS.joinToString(",")
)

private fun socText(): String =
    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) "${Build.SOC_MANUFACTURER} ${Build.SOC_MODEL}" else ""

internal actual fun startSystemLogDump(): java.lang.Process? =
    ProcessBuilder("logcat", "-d", "-v", "threadtime", "--pid=${Process.myPid()}")
        .redirectErrorStream(true)
        .start()
