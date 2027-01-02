package com.nendo.argosy.ui.components

import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import com.nendo.argosy.platform.GameStillOpen
import com.nendo.argosy.res.ArgosyR as R
import com.nendo.argosy.res.stringResource
import com.nendo.argosy.ui.primitives.ArgosyConfirmModalHost

@Composable
fun GameStillOpenModal() {
    val wait by GameStillOpen.wait.collectAsState()
    val programs = wait?.programs.orEmpty().joinToString()
    ArgosyConfirmModalHost(
        visible = wait?.asks == true,
        title = stringResource(R.string.running_still_open_title),
        message = if (programs.isEmpty()) stringResource(R.string.running_still_open_message_unknown)
        else stringResource(R.string.running_still_open_message, programs),
        confirmLabel = stringResource(R.string.running_still_open_closed),
        cancelLabel = stringResource(R.string.running_still_open_wait),
        onConfirm = GameStillOpen::gameIsClosed,
        onDismiss = GameStillOpen::keepWaiting
    )
}
