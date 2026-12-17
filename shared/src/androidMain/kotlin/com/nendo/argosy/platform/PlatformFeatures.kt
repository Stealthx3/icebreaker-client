package com.nendo.argosy.platform

actual object PlatformFeatures {
    actual val steam: Boolean = true
    actual val jellyfin: Boolean = true
    actual val social: Boolean = true
    actual val deviceSettings: Boolean = true
    actual val builtInEmulation: Boolean = true
    actual val dualScreen: Boolean = true
    actual val selfUpdate: Boolean = true
    actual val systemApp: Boolean = true
    actual val desktopWindow: Boolean = false
    actual val steamShortcut: Boolean = false
    actual val music: Boolean = true
    actual val streaming: Boolean = true
    actual val gridEditing: Boolean = true
    actual val emulatorConfigEditing: Boolean = true
    actual val darkThemeByDefault: Boolean = false
    actual val asksBeforeReplacingSaves: Boolean = false
}
