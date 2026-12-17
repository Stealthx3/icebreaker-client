package com.nendo.argosy.ui.components

import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.ui.Modifier

@Composable
internal actual fun ServerVideo(
    url: String,
    muted: Boolean,
    onReady: () -> Unit,
    onError: () -> Unit,
    modifier: Modifier
) {
    LaunchedEffect(url) { onError() }
}
