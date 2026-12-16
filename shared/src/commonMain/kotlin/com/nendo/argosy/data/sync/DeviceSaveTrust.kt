package com.nendo.argosy.data.sync

import com.nendo.argosy.data.remote.romm.RomMDevice
import com.nendo.argosy.data.remote.romm.RomMSave
import com.nendo.argosy.data.repository.SaveSyncApiClient
import java.time.Instant

/**
 * Which devices' uploads may replace a save here without asking. IceBreaker before 1.0.2 could
 * upload a save that had started without the player's progress, and RomM lists that save like any
 * other. From 1.0.2 on the client version carries [MARKER].
 */
object DeviceSaveTrust {
    const val MARKER = "+icebreaker."
    private const val DESKTOP_NAME_PREFIX = "desktop "

    fun isFixed(device: RomMDevice): Boolean = MARKER in device.clientVersion.orEmpty()

    /**
     * [save] and the versions of its slot uploaded after [ownServerSaveId] and before it. Every listed
     * version up to [save] counts when that one is gone from the server; only [save] without one.
     */
    fun leadingTo(save: RomMSave, siblings: List<RomMSave>, ownServerSaveId: Long?): List<RomMSave> {
        fun at(version: RomMSave) = SaveSyncApiClient.parseTimestamp(version.updatedAt)
        if (ownServerSaveId == null) return listOf(save)
        val own = siblings.firstOrNull { it.id == ownServerSaveId }
        return siblings.filter { it.id != save.id && it.slot == save.slot && (own == null || at(it) > at(own)) && at(it) <= at(save) } + save
    }

    /**
     * [fixedSince] is when this device first saw [device] on a fixed version, or null. What it
     * uploaded before that may come from an older one.
     */
    fun distrusts(device: RomMDevice, uploadedAt: Instant, fixedSince: Instant?): Boolean {
        val isIceBreaker = isFixed(device) || device.name.orEmpty().startsWith(DESKTOP_NAME_PREFIX)
        return isIceBreaker && (!isFixed(device) || fixedSince == null || uploadedAt.isBefore(fixedSince))
    }
}
