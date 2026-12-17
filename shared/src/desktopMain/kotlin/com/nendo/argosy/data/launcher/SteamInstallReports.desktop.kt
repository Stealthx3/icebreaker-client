package com.nendo.argosy.data.launcher

import javax.inject.Inject
import javax.inject.Singleton

@Singleton
actual class SteamInstallReports @Inject constructor() {
    actual suspend fun launchersReporting(steamAppId: Long): List<String> = emptyList()
}
