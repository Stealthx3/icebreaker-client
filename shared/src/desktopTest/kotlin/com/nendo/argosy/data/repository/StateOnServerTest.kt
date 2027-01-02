package com.nendo.argosy.data.repository

import com.nendo.argosy.data.local.entity.StateCacheEntity
import com.nendo.argosy.data.sync.Assembly
import com.nendo.argosy.platform.DesktopPlatformContext
import com.nendo.argosy.platform.PlatformApplication
import java.io.File
import java.security.MessageDigest
import java.time.Instant
import kotlin.io.path.createTempDirectory
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class StateOnServerTest {
    private val dir = createTempDirectory("argosy-state-on-server").toFile()
    private val states = Assembly(
        PlatformApplication(DesktopPlatformContext(platformFilesDir = dir, platformCacheDir = File(dir, "cache")))
    ).build<StateCacheManager>()

    @AfterTest
    fun tearDown() {
        dir.deleteRecursively()
    }

    private fun isOnlyHere(content: String, sent: String?, changedAt: String = SEEN, seenAt: String? = SEEN): Boolean {
        File(dir, "state_cache/s.state1").apply { parentFile.mkdirs() }.writeText(content)
        val state = StateCacheEntity(
            id = 5, gameId = 7, platformSlug = "snes", emulatorId = "retroarch", slotNumber = 1, cachedAt = Instant.EPOCH,
            stateSize = content.length.toLong(), cachePath = "s.state1", rommSaveId = 80, syncStatus = StateCacheEntity.STATUS_SYNCED,
            serverUpdatedAt = seenAt?.let(Instant::parse), lastUploadedHash = sent?.let(::hash)
        )
        return states.isOnlyHere(state, mapOf(80L to ServerState(size = 8, updatedAt = Instant.parse(changedAt))))
    }

    private fun hash(text: String) = MessageDigest.getInstance("MD5").digest(text.toByteArray()).joinToString("") { "%02x".format(it) }

    @Test
    fun `a state is on RomM when neither copy changed since it was sent`() = assertFalse(isOnlyHere("progress", sent = "progress"))

    @Test
    fun `a new state of the same size under the old number is only here`() = assertTrue(isOnlyHere("farther!", sent = "progress"))

    @Test
    fun `a state RomM got from another device since is only here`() =
        assertTrue(isOnlyHere("progress", sent = "progress", changedAt = "2026-12-16T11:00:00Z"))

    @Test
    fun `a state never seen on RomM is only here`() {
        assertTrue(isOnlyHere("progress", sent = null))
        assertTrue(isOnlyHere("progress", sent = "progress", seenAt = null))
    }

    private companion object {
        const val SEEN = "2026-12-16T10:00:00Z"
    }
}
