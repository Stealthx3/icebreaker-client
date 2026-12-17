package com.nendo.argosy.data.download

import java.io.File
import kotlin.io.path.createTempDirectory
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals

class StagingLocationsTest {
    private val root = createTempDirectory("staging-locations").toFile()
    private val internal = File(root, "system/app/files").apply { mkdirs() }
    private val drive = File(root, "drive").apply { mkdirs() }

    private fun locations() = StagingLocations(internal) { dir ->
        when {
            dir.startsWith(drive) -> "drive"
            dir.startsWith(File(root, "system")) -> "system"
            else -> "other"
        }
    }

    @AfterTest
    fun tearDown() {
        root.deleteRecursively()
    }

    @Test
    fun aLibraryOnTheSameFileSystemStagesInTheDataFolder() {
        assertEquals(internal, locations().appDirFor(File(root, "system/Games/psx")))
        assertEquals(emptyList(), locations().volumeAppDirs())
    }

    @Test
    fun aLibraryOnAnotherDriveStagesAtTheTopOfThatDrive() {
        File(drive, "Games").mkdirs()
        val staging = File(drive, ".icebreaker-staging")
        assertEquals(staging, locations().appDirFor(File(drive, "Games/psx/not-there-yet")))
    }

    @Test
    fun stagingFoldersAreRememberedAcrossStartsOnce() {
        locations().appDirFor(File(drive, "psx"))
        locations().appDirFor(File(drive, "snes"))
        assertEquals(listOf(File(drive, ".icebreaker-staging")), locations().volumeAppDirs())
    }

    @Test
    fun anUnpluggedDriveIsNotListed() {
        locations().appDirFor(File(drive, "psx"))
        drive.deleteRecursively()
        assertEquals(emptyList(), locations().volumeAppDirs())
    }
}
