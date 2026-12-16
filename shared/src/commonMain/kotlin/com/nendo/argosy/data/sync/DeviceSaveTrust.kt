package com.nendo.argosy.data.sync

import com.nendo.argosy.data.remote.romm.RomMDevice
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
     * [fixedSince] is when this device first saw [device] on a fixed version, or null. What it
     * uploaded before that may come from an older one.
     */
    fun distrusts(device: RomMDevice, uploadedAt: Instant, fixedSince: Instant?): Boolean {
        val isIceBreaker = isFixed(device) || device.name.orEmpty().startsWith(DESKTOP_NAME_PREFIX)
        return isIceBreaker && (!isFixed(device) || fixedSince == null || uploadedAt.isBefore(fixedSince))
    }
}
