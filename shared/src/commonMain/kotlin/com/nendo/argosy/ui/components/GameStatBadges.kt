package com.nendo.argosy.ui.components

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.size
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.EmojiEvents
import androidx.compose.material.icons.filled.Public
import androidx.compose.material.icons.filled.Schedule
import androidx.compose.material.icons.filled.Star
import androidx.compose.material.icons.filled.Whatshot
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import com.nendo.argosy.platform.LocalPlatformContext as LocalContext
import com.nendo.argosy.platform.getLaunchIntentForPackage
import com.nendo.argosy.platform.addFlags
import com.nendo.argosy.platform.externalCacheDir
import com.nendo.argosy.platform.dataDir
import com.nendo.argosy.platform.startActivity
import com.nendo.argosy.platform.getApplicationInfo
import com.nendo.argosy.platform.getApplicationLabel
import com.nendo.argosy.platform.applicationContext
import com.nendo.argosy.platform.packageName
import com.nendo.argosy.platform.getSystemService
import com.nendo.argosy.platform.getExternalFilesDir
import com.nendo.argosy.platform.packageManager
import com.nendo.argosy.platform.getPackageInfo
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
import com.nendo.argosy.ui.theme.ALauncherColors
import com.nendo.argosy.ui.theme.Dimens
import com.nendo.argosy.ui.theme.LocalArgosyTheme
import com.nendo.argosy.util.formatTimeToBeat

@Composable
internal fun gameStatBadges(
    rating: Float?,
    userRating: Int,
    userDifficulty: Int,
    achievementCount: Int,
    earnedAchievementCount: Int,
    timeToBeatMainSec: Int?,
    textColor: Color = MaterialTheme.colorScheme.onSurfaceVariant
): List<StatBadge> = gameStatBadges(
    rating, userRating, userDifficulty, achievementCount, earnedAchievementCount,
    timeToBeat = formatTimeToBeat(LocalContext.current, timeToBeatMainSec),
    textColor = textColor,
    ratingColor = LocalArgosyTheme.current.accentInk
)

internal fun gameStatBadges(
    rating: Float?,
    userRating: Int,
    userDifficulty: Int,
    achievementCount: Int,
    earnedAchievementCount: Int,
    timeToBeat: String?,
    textColor: Color,
    ratingColor: Color
): List<StatBadge> = buildList {
    if (rating != null) {
        add(StatBadge(Icons.Default.Public, ratingColor, "${rating.toInt()}%"))
    }
    if (userRating > 0) {
        add(StatBadge(Icons.Default.Star, ALauncherColors.StarGold, "$userRating/10"))
    }
    if (userDifficulty > 0) {
        add(StatBadge(Icons.Default.Whatshot, ALauncherColors.DifficultyRed, "$userDifficulty/10"))
    }
    if (achievementCount > 0) {
        add(
            StatBadge(
                Icons.Filled.EmojiEvents,
                ALauncherColors.TrophyAmber,
                "$earnedAchievementCount/$achievementCount"
            )
        )
    }
    if (timeToBeat != null) {
        add(StatBadge(Icons.Default.Schedule, textColor, timeToBeat))
    }
}

internal data class StatBadge(val icon: ImageVector, val tint: Color, val label: String)

@Composable
internal fun StatBadgeItem(badge: StatBadge, tint: Color, textColor: Color) {
    Row(
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(Dimens.spacingXs)
    ) {
        Icon(
            imageVector = badge.icon,
            contentDescription = null,
            tint = tint,
            modifier = Modifier.size(Dimens.iconXs)
        )
        Text(
            text = badge.label,
            style = MaterialTheme.typography.labelMedium,
            color = textColor
        )
    }
}
