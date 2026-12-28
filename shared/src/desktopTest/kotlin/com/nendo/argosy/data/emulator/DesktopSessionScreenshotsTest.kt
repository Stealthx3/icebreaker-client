package com.nendo.argosy.data.emulator

import kotlin.test.Test
import kotlin.test.assertEquals

class DesktopSessionScreenshotsTest {

    @Test
    fun expandsHomeAbsoluteAndGameFolderTemplates() {
        val folders = DesktopSessionScreenshots.expandFolders(
            listOf("~/.local/share/duckstation/screenshots", "/srv/shots", "{game_dir}", "relative/ignored"),
            home = "/srv/user",
            gamePath = "/srv/games/psx/Game.chd",
        )
        assertEquals(listOf("/srv/user/.local/share/duckstation/screenshots", "/srv/shots", "/srv/games/psx"), folders)
    }

    @Test
    fun theGameFolderIsSkippedWithoutAGamePath() {
        assertEquals(emptyList(), DesktopSessionScreenshots.expandFolders(listOf("{game_dir}"), "/srv/user", null))
    }
}
