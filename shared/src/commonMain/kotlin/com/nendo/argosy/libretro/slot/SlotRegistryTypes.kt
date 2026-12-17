package com.nendo.argosy.libretro.slot

data class LiveSlot(
    val slotIndex: Int,
    val pid: Int,
    val taskId: Int,
    val gameId: Long,
    val variantFileId: Long?,
    val platformSlug: String?,
    val startedAtMillis: Long,
    val hardcore: Boolean
)
