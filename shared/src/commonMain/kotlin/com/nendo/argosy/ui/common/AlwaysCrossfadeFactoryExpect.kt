package com.nendo.argosy.ui.common

import androidx.compose.runtime.Composable
import androidx.compose.runtime.ReadOnlyComposable

expect class AlwaysCrossfadeFactory(durationMillis: Int)

/**
 * The transition factory for [durationMillis], for `ImageRequest.Builder.transitionFactory`. Under
 * reduced motion, or with no duration, it shows the image at once.
 */
@Composable
@ReadOnlyComposable
expect fun alwaysCrossfade(durationMillis: Int): Any
