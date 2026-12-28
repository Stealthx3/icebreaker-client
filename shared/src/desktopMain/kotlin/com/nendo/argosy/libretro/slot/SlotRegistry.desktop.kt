package com.nendo.argosy.libretro.slot

import javax.inject.Inject
import javax.inject.Singleton
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.asSharedFlow

@Singleton
actual class SlotRegistry @Inject constructor() {
    private val _died = MutableSharedFlow<LiveSlot>()
    actual val died: SharedFlow<LiveSlot> = _died.asSharedFlow()

    actual fun freeSlotFor(platformSlug: String?): Int? = null
}
