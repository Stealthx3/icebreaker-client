package com.nendo.argosy.data.launcher

/**
 * The Frontend Sync export folders Argosy reads, one `<Title><ext>` file per install holding the
 * store's numeric id. Slugs and marker extensions are upstream-exact: renaming them breaks marker
 * discovery. [launcherPackage] is the launcher that exported the folder. [markerExtension] on
 * [DROIDDECK] covers its Steam markers only; `FrontendSyncMarkers.readStore` reads the others.
 */
enum class GameNativeSyncFolder(
    val slug: String,
    val displayName: String,
    val markerExtension: String,
    val launcherPackage: String
) {
    STEAM("steam", "Steam", ".steam", "app.gamenative"),
    GOG("gog", "GOG", ".gog", "app.gamenative"),
    EPIC("epic", "Epic Games", ".epic", "app.gamenative"),
    AMAZON("amazon", "Amazon Games", ".amazon", "app.gamenative"),
    DROIDDECK("droiddeck", "DroidDeck", ".steam", "com.droiddeck.launcher");

    companion object {
        val STEAM_INSTALL_MARKERS: List<GameNativeSyncFolder> = listOf(STEAM, DROIDDECK)
    }
}
