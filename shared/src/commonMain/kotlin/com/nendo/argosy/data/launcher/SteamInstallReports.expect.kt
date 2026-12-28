package com.nendo.argosy.data.launcher

expect class SteamInstallReports {
    suspend fun launchersReporting(steamAppId: Long): List<String>
}
