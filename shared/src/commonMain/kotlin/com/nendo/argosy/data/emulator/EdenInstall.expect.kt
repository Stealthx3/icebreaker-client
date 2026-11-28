package com.nendo.argosy.data.emulator

import com.nendo.argosy.platform.PlatformContext

/**
 * The data root of the Eden install on this host, the folder holding `keys` and `nand`, or null
 * when no Eden is installed. Blocking; call it off the main thread.
 */
expect object EdenInstall {
    fun dataRoot(context: PlatformContext): String?
}
