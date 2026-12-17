package com.nendo.argosy.ui.screens.settings.delegates

import com.nendo.argosy.data.social.uploader.UNASSIGNED_PLAY_DEVICE_ID
import com.nendo.argosy.di.ApplicationContext
import com.nendo.argosy.platform.PlatformContext as Context
import com.nendo.argosy.platform.startActivity
import com.nendo.argosy.platform.getApplicationInfo
import com.nendo.argosy.platform.getApplicationLabel
import com.nendo.argosy.platform.applicationContext
import com.nendo.argosy.platform.packageName
import com.nendo.argosy.platform.getSystemService
import com.nendo.argosy.platform.getExternalFilesDir
import com.nendo.argosy.platform.externalCacheDir
import com.nendo.argosy.platform.dataDir
import com.nendo.argosy.platform.packageManager
import com.nendo.argosy.platform.getPackageInfo
import com.nendo.argosy.platform.getLaunchIntentForPackage
import com.nendo.argosy.platform.addFlags
import com.nendo.argosy.platform.versionName
import com.nendo.argosy.platform.assets
import com.nendo.argosy.platform.contentResolver
import com.nendo.argosy.platform.cacheDir
import com.nendo.argosy.platform.filesDir
import com.nendo.argosy.platform.getSharedPreferences
import com.nendo.argosy.platform.list
import com.nendo.argosy.platform.open
import com.nendo.argosy.platform.getQuantityString
import com.nendo.argosy.platform.resources
import com.nendo.argosy.platform.getString
import com.nendo.argosy.res.ArgosyR as R
import com.nendo.argosy.data.model.PlayTimeSnapshot
import com.nendo.argosy.data.repository.GameRepository
import com.nendo.argosy.data.repository.PlatformRepository
import com.nendo.argosy.data.repository.PlayStatsRepository
import com.nendo.argosy.data.social.uploader.PlaySessionBackfill
import com.nendo.argosy.data.social.uploader.PlaySessionPull
import com.nendo.argosy.ui.common.DisplayText
import com.nendo.argosy.ui.common.playSessionDeviceLabelRes
import com.nendo.argosy.ui.components.recap.MonthlyRecapController
import com.nendo.argosy.ui.screens.settings.PlayTimeDeleteConfirm
import com.nendo.argosy.ui.screens.settings.PlayTimeEntryUi
import com.nendo.argosy.ui.screens.settings.PlayTimeFigure
import com.nendo.argosy.ui.screens.settings.PlayTimeGamesSortMode
import com.nendo.argosy.ui.screens.settings.PlayTimeScrub
import com.nendo.argosy.ui.screens.settings.PlayTimeSessionUi
import com.nendo.argosy.ui.screens.settings.PlayTimeState
import com.nendo.argosy.ui.screens.settings.PlayTimeSummaryUi
import com.nendo.argosy.ui.theme.generated.ComponentDefaults
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import javax.inject.Inject

class PlayTimeSettingsDelegate @Inject constructor(
    @ApplicationContext private val context: Context,
    private val playStatsRepository: PlayStatsRepository,
    private val platformRepository: PlatformRepository,
    private val gameRepository: GameRepository,
    private val backfill: PlaySessionBackfill,
    private val pull: PlaySessionPull,
    private val monthlyRecap: MonthlyRecapController
) {
    private val _state = MutableStateFlow(PlayTimeState())
    val state: StateFlow<PlayTimeState> = _state.asStateFlow()

    private var loadJob: Job? = null

    fun openLastMonthRecap() = monthlyRecap.openLastMonth()

    fun load(scope: CoroutineScope) {
        loadJob?.cancel()
        _state.update { it.copy(isLoading = !it.hasLoaded, engagedFigure = null) }
        loadJob = scope.launch {
            val snapshot = playStatsRepository.loadSnapshot(
                ComponentDefaults.PlayTimeChart.calendarWeeks * DAYS_IN_WEEK
            )
            val platformNames = platformRepository.getAllPlatforms().associate { it.slug to it.name }
            val coverPaths = gameRepository.getArt(snapshot.games.map { it.gameId })
                .mapNotNull { (gameId, art) -> art.coverPath?.let { gameId to it } }
                .toMap()
            _state.update { it.apply(snapshot, platformNames, coverPaths) }
        }
    }

    fun requestDeleteConfirm(gameId: Long) {
        val entry = _state.value.games.firstOrNull { it.key == gameId.toString() } ?: return
        _state.update { it.copy(deleteConfirm = PlayTimeDeleteConfirm(gameId = gameId, gameTitle = entry.name)) }
    }

    fun dismissDeleteConfirm() = _state.update { it.copy(deleteConfirm = null) }

    fun confirmDelete(scope: CoroutineScope) {
        val confirm = _state.value.deleteConfirm ?: return
        _state.update { it.copy(deleteConfirm = null) }
        scope.launch {
            playStatsRepository.deletePlayRecords(confirm.gameId)
            load(scope)
        }
    }

    fun setGamesSortMode(mode: PlayTimeGamesSortMode) {
        _state.update { it.copy(gamesSortMode = mode) }
    }

    fun setScrub(scrub: PlayTimeScrub, index: Int) {
        _state.update { it.copy(scrubs = it.scrubs + (scrub to index)) }
    }

    fun setEngagedFigure(figure: PlayTimeFigure?) {
        _state.update { it.copy(engagedFigure = figure) }
    }

    fun scrub(scrub: PlayTimeScrub, direction: Int, size: Int, initial: Int?, step: Int = 1) {
        if (size <= 0) return
        _state.update { state ->
            val current = state.scrubs[scrub] ?: initial ?: 0
            state.copy(scrubs = state.scrubs + (scrub to (current + direction * step).mod(size)))
        }
    }

    fun uploadNow(scope: CoroutineScope) {
        if (_state.value.isUploading) return
        _state.update { it.copy(isUploading = true, uploadNotice = null) }
        scope.launch {
            val summary = backfill.run()
            val notice = summary.stoppedBy?.let { reason ->
                DisplayText.Res(R.string.settings_play_time_romm_upload_stopped, listOf(reason))
            } ?: DisplayText.Res(
                R.string.settings_play_time_romm_upload_result,
                listOf(summary.sent, summary.duplicates, summary.failed)
            )
            _state.update { it.copy(isUploading = false, uploadNotice = notice) }
            load(scope)
        }
    }

    fun refreshFromRomm(scope: CoroutineScope) {
        if (_state.value.isPulling) return
        _state.update { it.copy(isPulling = true, pullNotice = null) }
        scope.launch {
            val summary = pull.run(full = true)
            val notice = summary.stoppedBy?.let { reason ->
                DisplayText.Res(R.string.settings_play_time_romm_refresh_stopped, listOf(reason))
            } ?: DisplayText.Plural(
                R.plurals.settings_play_time_romm_refresh_result,
                summary.added,
                listOf(summary.added)
            )
            _state.update { it.copy(isPulling = false, pullNotice = notice) }
            load(scope)
        }
    }

    private fun PlayTimeState.apply(
        snapshot: PlayTimeSnapshot,
        platformNames: Map<String, String>,
        coverPaths: Map<Long, String>
    ): PlayTimeState {
        val removedDevice = context.getString(R.string.settings_play_time_removed_device)
        fun storedName(deviceId: String, manufacturer: String, model: String): String =
            if (deviceId == UNASSIGNED_PLAY_DEVICE_ID) removedDevice else "$manufacturer $model".trim()
        val deviceNames = snapshot.devices.associate { it.deviceId to storedName(it.deviceId, it.deviceManufacturer, it.deviceModel) }
        fun deviceName(deviceId: String, manufacturer: String, model: String): String =
            deviceNames[deviceId] ?: storedName(deviceId, manufacturer, model)
        return copy(
            isLoading = false,
            hasLoaded = true,
            days = snapshot.days,
            currentStreak = snapshot.streaks.current,
            longestStreak = snapshot.streaks.longest,
            weekHourMs = snapshot.weekHourMs,
            summary = snapshot.summary?.let { summary ->
                PlayTimeSummaryUi(
                    totalActiveMs = summary.totalActiveMs,
                    platformCount = summary.platformCount,
                    platformName = platformNames[summary.topPlatformSlug] ?: summary.topPlatformSlug,
                    weekday = summary.weekday,
                    hour = summary.hour,
                    deviceName = deviceNames[summary.topDeviceId] ?: summary.topDeviceId,
                    deviceNameRes = playSessionDeviceLabelRes(summary.topDeviceId),
                    isThisDevice = summary.topDeviceId == snapshot.localDeviceId
                )
            },
            sessions = snapshot.rangeSessions.map { session ->
                PlayTimeSessionUi(
                    id = session.id,
                    gameId = session.gameId,
                    gameTitle = session.gameTitle,
                    platformSlug = session.platformSlug,
                    platformName = platformNames[session.platformSlug] ?: session.platformSlug,
                    startTime = session.startTime,
                    activeMs = session.activePlayMs,
                    deviceName = deviceName(session.deviceId, session.deviceManufacturer, session.deviceModel),
                    isThisDevice = session.deviceId == snapshot.localDeviceId
                )
            },
            coverPaths = coverPaths,
            platforms = snapshot.platforms.map { total ->
                PlayTimeEntryUi(
                    key = total.platformSlug,
                    name = platformNames[total.platformSlug] ?: total.platformSlug,
                    platformSlug = total.platformSlug,
                    activeMs = total.activeMs,
                    sessionCount = total.sessionCount,
                    lastPlayed = total.lastPlayed
                )
            },
            devices = snapshot.devices.map { total ->
                PlayTimeEntryUi(
                    key = total.deviceId,
                    name = deviceNames.getValue(total.deviceId),
                    nameRes = playSessionDeviceLabelRes(total.deviceId),
                    activeMs = total.activeMs,
                    sessionCount = total.sessionCount,
                    lastPlayed = total.lastPlayed,
                    isThisDevice = total.deviceId == snapshot.localDeviceId
                )
            },
            games = snapshot.games.map { total ->
                PlayTimeEntryUi(
                    key = total.gameId.toString(),
                    name = total.gameTitle,
                    platformName = platformNames[total.platformSlug] ?: total.platformSlug,
                    platformSlug = total.platformSlug,
                    coverPath = coverPaths[total.gameId],
                    activeMs = total.activeMs,
                    sessionCount = total.sessionCount,
                    lastPlayed = total.lastPlayed
                )
            },
            sessionCount = snapshot.sessionCount,
            sessionsOnRomm = snapshot.syncCounts.onRomm,
            sessionsPending = snapshot.syncCounts.pending,
            sessionsUnlinked = snapshot.syncCounts.unlinked,
            sessionsFromOtherDevices = snapshot.syncCounts.fromOtherDevices,
            lastUploadAt = snapshot.lastUploadAt,
            lastPullAt = snapshot.lastPullAt
        )
    }

    private companion object {
        const val DAYS_IN_WEEK = 7
    }
}
