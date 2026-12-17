package com.nendo.argosy.ui.components.connections

import androidx.compose.runtime.Composable

@Composable
expect fun QuickConnectionsEffects(
    controller: QuickConnectionsController,
    pageVisible: Boolean,
    onLeave: (() -> Unit)? = null
)
