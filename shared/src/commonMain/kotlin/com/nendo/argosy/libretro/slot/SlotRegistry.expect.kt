package com.nendo.argosy.libretro.slot

import kotlinx.coroutines.flow.SharedFlow

expect class SlotRegistry {
    val died: SharedFlow<LiveSlot>

    fun freeSlotFor(platformSlug: String?): Int?
}
