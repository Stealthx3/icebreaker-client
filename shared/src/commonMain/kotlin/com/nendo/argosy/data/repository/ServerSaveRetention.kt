package com.nendo.argosy.data.repository

import com.nendo.argosy.data.remote.romm.RomMSave

/**
 * Which versions of one slot may be deleted from the server to keep it at a limit.
 */
internal object ServerSaveRetention {
    /**
     * The versions past the newest [limit], except each other device's latest one and [keepIds].
     * A version that names no device counts as another device's.
     */
    fun removable(slotSaves: List<RomMSave>, ownDeviceId: String?, limit: Int, keepIds: Set<Long>): List<Long> {
        val newestFirst = slotSaves.sortedByDescending { SaveSyncApiClient.parseTimestamp(it.updatedAt) }
        val latestElsewhere = newestFirst
            .filter { ownDeviceId == null || it.originDeviceId != ownDeviceId }
            .distinctBy { it.originDeviceId }
            .mapTo(mutableSetOf()) { it.id }
        return newestFirst.drop(limit).map { it.id }.filterNot { it in latestElsewhere || it in keepIds }
    }
}
