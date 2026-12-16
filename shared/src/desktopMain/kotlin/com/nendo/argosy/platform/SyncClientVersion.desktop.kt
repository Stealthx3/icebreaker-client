package com.nendo.argosy.platform

import com.nendo.argosy.data.sync.DeviceSaveTrust

actual fun syncClientVersion(appVersion: String): String =
    "$appVersion${DeviceSaveTrust.MARKER}${System.getProperty("jpackage.app-version") ?: "dev"}"
