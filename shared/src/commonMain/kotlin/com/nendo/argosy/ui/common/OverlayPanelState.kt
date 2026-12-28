package com.nendo.argosy.ui.common

import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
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
import com.nendo.argosy.platform.PlatformContextCompat as ContextCompat
import com.nendo.argosy.platform.displayId
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.currentStateAsState
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map

/**
 * The displays with a quick menu, quick settings panel or Resume overlay open on them, for this
 * process. Each place that opens one claims its display under an owner of its own and releases
 * that owner when it closes; every notice host waits while its own display is in [openDisplays].
 */
object OverlayPanelState {
    private val lock = Any()
    private val claims = MutableStateFlow<Map<Any, Int>>(emptyMap())
    private val _openDisplays = MutableStateFlow<Set<Int>>(emptySet())
    val openDisplays: StateFlow<Set<Int>> = _openDisplays.asStateFlow()

    fun open(owner: Any, displayId: Int) {
        synchronized(lock) {
            claims.value = claims.value + (owner to displayId)
            _openDisplays.value = claims.value.values.toSet()
        }
    }

    fun close(owner: Any) {
        synchronized(lock) {
            if (owner !in claims.value) return
            claims.value = claims.value - owner
            _openDisplays.value = claims.value.values.toSet()
        }
    }

    /**
     * Whether a panel is open on [displayId], emitting the current answer to each new collector.
     */
    fun isOpenOn(displayId: Int): Flow<Boolean> =
        openDisplays.map { displayId in it }.distinctUntilChanged()
}

/**
 * Claims this composition's display in [OverlayPanelState] while [open] holds and the host is
 * started.
 */
@Composable
fun OverlayPanelEffect(open: Boolean) {
    val displayId = hostDisplayId()
    val started = LocalLifecycleOwner.current.lifecycle.currentStateAsState().value
        .isAtLeast(Lifecycle.State.STARTED)
    val owner = remember { Any() }
    val claiming = open && started
    DisposableEffect(owner, claiming, displayId) {
        if (claiming) OverlayPanelState.open(owner, displayId)
        onDispose { OverlayPanelState.close(owner) }
    }
}

/**
 * Whether a panel is open on this composition's display.
 */
@Composable
fun overlayPanelOpenHere(): Boolean {
    val displayId = hostDisplayId()
    val open by OverlayPanelState.openDisplays.collectAsState()
    return displayId in open
}

@Composable
private fun hostDisplayId(): Int = ContextCompat.getDisplayOrDefault(LocalContext.current).displayId
