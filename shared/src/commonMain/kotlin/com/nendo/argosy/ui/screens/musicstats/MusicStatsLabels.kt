package com.nendo.argosy.ui.screens.musicstats

import androidx.annotation.StringRes
import androidx.compose.runtime.Composable
import com.nendo.argosy.platform.LocalPlatformContext as LocalContext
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
import com.nendo.argosy.platform.getSharedPreferences
import com.nendo.argosy.platform.list
import com.nendo.argosy.platform.open
import com.nendo.argosy.platform.cacheDir
import com.nendo.argosy.platform.filesDir
import com.nendo.argosy.platform.getQuantityString
import com.nendo.argosy.platform.getString
import com.nendo.argosy.platform.resources
import com.nendo.argosy.res.stringResource
import com.nendo.argosy.res.ArgosyR as R
import com.nendo.argosy.domain.music.MusicStatsCalendar
import com.nendo.argosy.ui.components.recap.RecapPlayTime
import com.nendo.argosy.util.formatMonthYear

@get:StringRes
val MusicStatsTab.labelRes: Int
    get() = when (this) {
        MusicStatsTab.MONTH -> R.string.music_stats_tab_month
        MusicStatsTab.FLASHBACK -> R.string.music_stats_tab_flashback
        MusicStatsTab.GAMES -> R.string.music_stats_tab_games
    }

@get:StringRes
val MusicStatsPairingKind.kickerRes: Int
    get() = when (this) {
        MusicStatsPairingKind.GAME -> R.string.music_stats_kicker_game
        MusicStatsPairingKind.PLATFORM -> R.string.music_stats_kicker_platform
        MusicStatsPairingKind.GENRE -> R.string.music_stats_kicker_genre
        MusicStatsPairingKind.FRANCHISE -> R.string.music_stats_kicker_franchise
    }

@get:StringRes
val MusicStatsOptionAction.labelRes: Int
    get() = when (this) {
        MusicStatsOptionAction.PLAY -> R.string.music_stats_options_play
        MusicStatsOptionAction.SHUFFLE -> R.string.music_stats_options_shuffle
    }

@Composable
fun musicStatsShelfTitle(title: MusicStatsShelfTitle, yearMonth: Int): String = when (title) {
    MusicStatsShelfTitle.Month -> formatMonthYear(MusicStatsCalendar.toYearMonth(yearMonth))
    MusicStatsShelfTitle.TopTracks -> stringResource(R.string.music_stats_shelf_top_tracks)
    MusicStatsShelfTitle.TopAlbums -> stringResource(R.string.music_stats_shelf_top_albums)
    MusicStatsShelfTitle.TopArtists -> stringResource(R.string.music_stats_shelf_top_artists)
    is MusicStatsShelfTitle.OnThisDay -> stringResource(R.string.music_stats_shelf_on_this_day, title.year)
    is MusicStatsShelfTitle.MonthInYear -> stringResource(R.string.music_stats_shelf_month_in_year, title.year)
    is MusicStatsShelfTitle.Pairing -> title.label
}

@Composable
fun musicStatsListened(ms: Long): String = RecapPlayTime.of(LocalContext.current, ms)
