package com.nendo.argosy.util

import android.os.Process
import android.os.SystemClock

actual fun millisSinceProcessStart(): Long = SystemClock.elapsedRealtime() - Process.getStartElapsedRealtime()
