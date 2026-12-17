package com.nendo.argosy.platform

actual object PlatformFeatures {
    actual val steam: Boolean = false
    actual val jellyfin: Boolean = false
    actual val social: Boolean = false
    actual val deviceSettings: Boolean = false
    actual val builtInEmulation: Boolean = false
    actual val dualScreen: Boolean = false
    actual val selfUpdate: Boolean = false
    actual val systemApp: Boolean = false
    actual val desktopWindow: Boolean = true
    actual val steamShortcut: Boolean by lazy { SteamShortcuts().isSupported }
    actual val music: Boolean = false
    actual val streaming: Boolean = false
    actual val gridEditing: Boolean = true
    actual val emulatorConfigEditing: Boolean = false
    actual val darkThemeByDefault: Boolean = true
    actual val asksBeforeReplacingSaves: Boolean = true
}
