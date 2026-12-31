package com.nendo.argosy.data.emulator

/**
 * Where the host's RetroArch keeps `retroarch.cfg` and its default folders, and how a path
 * written in that config reads on this host. [RetroArchConfigParser] owns the parsing and the
 * search order's use; this answers only the platform-specific locations.
 */
expect object RetroArchHostLayout {
    fun configPaths(primaryRoot: String, packages: List<String>): List<String>

    fun packageConfigPath(primaryRoot: String, packageName: String): String?

    fun portableConfigPath(primaryRoot: String): String?

    fun defaultDirectory(primaryRoot: String, name: String): String

    fun expandPath(value: String): String

    /**
     * Whether saves go into per-core folders when `retroarch.cfg` does not say, as before
     * RetroArch's first run.
     */
    val sortsSavesByCoreByDefault: Boolean

    /**
     * Whether a game always starts on the core Argosy passes, so only that core's folder counts.
     */
    val savesFollowLaunchedCore: Boolean

    /**
     * The exact per-core folder name for [coreId] on a host whose file names are case sensitive, or
     * null where [EmulatorRegistry]'s names are close enough.
     */
    fun coreFolderName(coreId: String): String?

    /**
     * Whether [name] is an exact core folder name; a folder spelled differently is a different folder.
     */
    fun isExactCoreFolder(name: String): Boolean
}
