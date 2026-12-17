package com.nendo.argosy.ui.common

import androidx.compose.runtime.Composable
import androidx.compose.runtime.ReadOnlyComposable
import com.nendo.argosy.ui.theme.reducedMotion

actual data class AlwaysCrossfadeFactory actual constructor(internal val durationMillis: Int)

@Composable
@ReadOnlyComposable
actual fun alwaysCrossfade(durationMillis: Int): Any =
    AlwaysCrossfadeFactory(if (reducedMotion()) 0 else durationMillis.coerceAtLeast(0))
