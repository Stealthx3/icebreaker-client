package com.nendo.argosy.data.diagnostics

internal actual fun diagnosticsBuildFields(): List<Pair<String, Any?>> = listOf(
    "packaging" to if (System.getenv("FLATPAK_ID") != null) "flatpak" else "local"
)

internal actual fun diagnosticsDeviceFields(): List<Pair<String, Any?>> = listOf(
    "os" to System.getProperty("os.name"),
    "kernel" to System.getProperty("os.version"),
    "arch" to System.getProperty("os.arch"),
    "java" to System.getProperty("java.version"),
    "desktop" to System.getenv("XDG_CURRENT_DESKTOP"),
    "session" to System.getenv("XDG_SESSION_TYPE")
)

internal actual fun startSystemLogDump(): java.lang.Process? = null
