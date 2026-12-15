package com.nendo.argosy.ui.dualscreen

import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier

@Composable
internal expect fun ShowcaseVideo(
    detail: CompanionDetail,
    fadeMs: Int,
    onPlayingChange: (Boolean) -> Unit,
    modifier: Modifier = Modifier
)
