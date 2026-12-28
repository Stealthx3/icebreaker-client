package com.nendo.argosy.ui.components.connections

import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect

@Composable
actual fun QuickConnectionsEffects(
    controller: QuickConnectionsController,
    pageVisible: Boolean,
    onLeave: (() -> Unit)?
) {
    LaunchedEffect(controller, pageVisible) {
        if (pageVisible) controller.onPageShown() else controller.onPageHidden()
    }
    DisposableEffect(controller) {
        onDispose { controller.onPageHidden() }
    }
}
