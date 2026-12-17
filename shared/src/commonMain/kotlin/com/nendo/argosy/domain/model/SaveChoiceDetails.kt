package com.nendo.argosy.domain.model

import java.time.Instant

/**
 * One of the two saves a launch asks about. [deviceName] is the device that uploaded it, null when
 * unknown; [isFromThisDevice] marks an earlier save of this one.
 */
data class SaveChoiceDetails(
    val savedAt: Instant,
    val sizeBytes: Long,
    val deviceName: String? = null,
    val isFromThisDevice: Boolean = false
)
