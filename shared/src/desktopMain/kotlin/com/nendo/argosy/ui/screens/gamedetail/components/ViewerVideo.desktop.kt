package com.nendo.argosy.ui.screens.gamedetail.components

import androidx.compose.foundation.layout.Box
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import com.nendo.argosy.ui.theme.Dimens

@Composable
internal actual fun ViewerVideo(
    resourcePath: String,
    paused: Boolean,
    modifier: Modifier
) {
    Box(modifier = modifier, contentAlignment = Alignment.Center) {
        VideoEntryPlaceholder(iconSize = Dimens.iconXl, tint = Color.White)
    }
}
