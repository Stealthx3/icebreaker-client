package com.nendo.argosy.ui.components

import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import com.nendo.argosy.data.sync.platform.TwinnedCard
import com.nendo.argosy.res.ArgosyR as R
import com.nendo.argosy.res.stringResource
import com.nendo.argosy.ui.primitives.ArgosyConfirmModalHost
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.time.format.FormatStyle

/**
 * Tells the player that sync is off for a game whose GameCube card holds two files for one save.
 */
object TwinnedCardNotice {
    private val _shown = MutableStateFlow<TwinnedCard?>(null)
    val shown: StateFlow<TwinnedCard?> = _shown.asStateFlow()
    private val told = java.util.concurrent.ConcurrentHashMap.newKeySet<Long>()

    fun show(card: TwinnedCard) {
        told += card.gameId
        _shown.value = card
    }

    fun dismiss() {
        _shown.value = null
    }

    /**
     * Shows [card] and waits until the player has read it; once per run of the app and game.
     */
    suspend fun tellOnce(gameId: Long, card: suspend () -> TwinnedCard?) {
        if (!told.add(gameId)) return
        show(card() ?: return)
        shown.first { it == null }
    }
}

@Composable
fun TwinnedCardModal() {
    val card by TwinnedCardNotice.shown.collectAsState()
    val dates = DateTimeFormatter.ofLocalizedDateTime(FormatStyle.MEDIUM, FormatStyle.SHORT).withZone(ZoneId.systemDefault())
    val files = card?.files.orEmpty().joinToString("\n") { "${it.name} (${dates.format(it.changedAt)})" }
    ArgosyConfirmModalHost(
        visible = card != null,
        title = stringResource(R.string.savesync_two_files_title, card?.gameTitle.orEmpty()),
        message = stringResource(R.string.savesync_two_files_message, files, card?.folder.orEmpty()),
        confirmLabel = stringResource(R.string.savesync_two_files_confirm),
        onConfirm = TwinnedCardNotice::dismiss,
        onDismiss = TwinnedCardNotice::dismiss
    )
}
