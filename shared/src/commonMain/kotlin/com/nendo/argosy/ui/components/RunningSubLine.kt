package com.nendo.argosy.ui.components

import com.nendo.argosy.platform.PlatformResources as Resources
import androidx.annotation.StringRes
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.unit.dp
import com.nendo.argosy.ui.common.LocalRunningBreath
import com.nendo.argosy.ui.theme.generated.ComponentDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import com.nendo.argosy.platform.LocalPlatformConfiguration as LocalConfiguration
import com.nendo.argosy.platform.get
import com.nendo.argosy.platform.locales
import com.nendo.argosy.platform.orientation
import com.nendo.argosy.platform.screenHeightDp
import com.nendo.argosy.platform.screenWidthDp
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
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import com.nendo.argosy.data.emulator.EmulatorRegistry
import com.nendo.argosy.ui.common.RunningGameUi
import com.nendo.argosy.ui.common.runDurationText
import com.nendo.argosy.ui.theme.Dimens
import com.nendo.argosy.ui.theme.LocalLauncherTheme

/**
 * The words one surface uses for a running game. [runningWithTime] takes the play time as its
 * argument; a surface without it shows the time as separate dimmed text after [running].
 */
data class RunningLineLabels(
    @StringRes val running: Int,
    @StringRes val runningIn: Int,
    @StringRes val saving: Int,
    @StringRes val runningWithTime: Int? = null
)

/**
 * The words of a running line: [lead] in the running green, then [trailingTime] dimmed when the
 * surface shows the play time apart from it.
 */
data class RunningLineText(val lead: String, val trailingTime: String?)

/**
 * "Running" with this run's play time, "Running in" the emulator for a game an external emulator
 * holds, or "Saving" while the game closes, in [labels]' wording.
 */
fun runningLineText(resources: Resources, running: RunningGameUi, labels: RunningLineLabels): RunningLineText {
    val showsTime = !running.isClosing && running.playedThisRunMs >= MIN_SHOWN_PLAY_MS
    val duration = if (showsTime) runDurationText(resources, running.playedThisRunMs) else null
    val emulatorName = if (running.isBuiltIn) null else EmulatorRegistry.getByPackage(running.emulatorPackage)?.displayName
    val withTime = labels.runningWithTime
    val lead = when {
        running.isClosing -> resources.getString(labels.saving)
        emulatorName != null -> resources.getString(labels.runningIn, emulatorName)
        withTime != null && duration != null -> resources.getString(withTime, duration)
        else -> resources.getString(labels.running)
    }
    return RunningLineText(lead, duration?.takeIf { withTime == null || emulatorName != null })
}

@Composable
fun RunningSubLine(
    running: RunningGameUi,
    labels: RunningLineLabels,
    modifier: Modifier = Modifier,
    style: TextStyle = MaterialTheme.typography.bodySmall,
    timeColor: Color = MaterialTheme.colorScheme.onSurfaceVariant
) {
    val success = LocalLauncherTheme.current.semanticColors.success
    val resources = LocalContext.current.resources
    val configuration = LocalConfiguration.current
    val text = remember(running, labels, resources, configuration) { runningLineText(resources, running, labels) }
    val lead = text.lead
    val trailingTime = text.trailingTime
    val breath = LocalRunningBreath.current
    val strip = ComponentDefaults.RunningStrip
    Row(
        modifier = modifier,
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(Dimens.spacingSm)
    ) {
        StripUnit(
            width = strip.unitWidthDp.dp,
            color = success,
            shape = RoundedCornerShape(strip.unitRadiusDp.dp),
            modifier = Modifier.graphicsLayer {
                alpha = if (running.isClosing) 1f else strip.glyphTroughAlpha + (1f - strip.glyphTroughAlpha) * breath.value
            },
            closingBase = MaterialTheme.colorScheme.surfaceVariant.takeIf { running.isClosing }
        )
        Text(
            text = lead,
            style = style,
            fontWeight = FontWeight.Medium,
            color = success,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis
        )
        if (trailingTime != null) {
            Text(
                text = trailingTime,
                style = style,
                color = timeColor,
                maxLines = 1
            )
        }
    }
}

private const val MIN_SHOWN_PLAY_MS = 60_000L
