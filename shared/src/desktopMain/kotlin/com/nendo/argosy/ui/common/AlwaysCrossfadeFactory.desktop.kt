package com.nendo.argosy.ui.common

import androidx.compose.runtime.Composable
import androidx.compose.runtime.ReadOnlyComposable
import com.nendo.argosy.ui.theme.LocalMotionTier
import com.nendo.argosy.ui.theme.MotionTier

actual data class AlwaysCrossfadeFactory actual constructor(internal val durationMillis: Int)

@Composable
@ReadOnlyComposable
actual fun alwaysCrossfade(durationMillis: Int): Any =
    AlwaysCrossfadeFactory(if (LocalMotionTier.current == MotionTier.Reduced) 0 else durationMillis.coerceAtLeast(0))
