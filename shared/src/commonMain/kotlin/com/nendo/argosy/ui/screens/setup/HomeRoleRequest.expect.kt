package com.nendo.argosy.ui.screens.setup

import androidx.compose.runtime.Composable

@Composable
internal expect fun rememberHomeRoleRequest(onReturned: () -> Unit): () -> Unit
