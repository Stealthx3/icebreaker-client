package com.nendo.argosy.util

import com.nendo.argosy.platform.PlatformProcess as Process
import com.nendo.argosy.platform.PlatformSystemClock as SystemClock
import javax.inject.Inject
import javax.inject.Singleton

@Singleton
class ProcessUptime @Inject constructor() {

    fun sinceStartMs(): Long = millisSinceProcessStart()

    fun startedAtWallClockMs(): Long = System.currentTimeMillis() - sinceStartMs()

    companion object {
        const val VERDICT_GRACE_MS = RECENT_USE_WINDOW_MS * 2

        fun insideVerdictGrace(msSinceStart: Long): Boolean = msSinceStart < VERDICT_GRACE_MS
    }
}
