package com.nendo.argosy.ui.common

import androidx.compose.runtime.Composable

@Composable
actual fun rememberNotificationPermissionRequest(onResult: () -> Unit): () -> Unit = onResult
