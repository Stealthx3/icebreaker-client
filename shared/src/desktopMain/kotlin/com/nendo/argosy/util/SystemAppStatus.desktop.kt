package com.nendo.argosy.util

import com.nendo.argosy.data.model.RootScript
import com.nendo.argosy.platform.PlatformContext

actual object SystemAppStatus {
    actual fun state(context: PlatformContext): SystemAppState = SystemAppState.ORDINARY

    actual fun systemAppScript(context: PlatformContext): RootScript? = null
}
