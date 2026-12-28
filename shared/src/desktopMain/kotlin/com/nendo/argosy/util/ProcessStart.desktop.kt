package com.nendo.argosy.util

import java.lang.management.ManagementFactory

actual fun millisSinceProcessStart(): Long = ManagementFactory.getRuntimeMXBean().uptime
