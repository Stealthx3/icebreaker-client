package com.nendo.argosy.ui.screens.setup

import androidx.compose.runtime.Composable

@Composable
internal actual fun rememberHomeRoleRequest(onReturned: () -> Unit): () -> Unit = onReturned
