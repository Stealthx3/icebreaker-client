package com.nendo.argosy.platform

/**
 * The version this app reports to RomM for its device.
 */
expect fun syncClientVersion(appVersion: String): String
