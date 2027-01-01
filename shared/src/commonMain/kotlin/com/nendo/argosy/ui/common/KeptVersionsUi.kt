package com.nendo.argosy.ui.common

import com.nendo.argosy.core.notification.NotificationDuration
import com.nendo.argosy.core.notification.NotificationManager
import com.nendo.argosy.core.notification.NotificationText
import com.nendo.argosy.core.notification.NotificationType
import com.nendo.argosy.core.notification.showError
import com.nendo.argosy.core.notification.showSuccess
import com.nendo.argosy.data.repository.DeletionRefusal
import com.nendo.argosy.data.repository.KeptVersions
import com.nendo.argosy.res.ArgosyR as R

private val DeletionRefusal.textRes: Int
    get() = when (this) {
        DeletionRefusal.GAME_RUNNING -> R.string.error_save_slots_game_running
        DeletionRefusal.SAVE_NOT_FILED -> R.string.error_save_slots_session_not_filed
        DeletionRefusal.SAVE_NOT_KEPT -> R.string.error_save_beside_rom_not_kept
    }

/**
 * Reports [done], and with it the saves and states that stayed on this computer, or why nothing
 * was deleted.
 */
fun NotificationManager.showDeleted(done: NotificationText, kept: KeptVersions) {
    kept.refusal?.let { return showError(NotificationText.Res(it.textRes, listOfNotNull(kept.uncopied?.fileNames))) }
    if (kept.isEmpty) return showSuccess(done)
    showKept(done, kept, if (kept.serverAnswered) R.plurals.ui_kept_after_delete else R.plurals.ui_kept_after_delete_unasked)
}

/**
 * Reports the saves and states that stayed when the save cache was reset.
 */
fun NotificationManager.showKeptAfterReset(kept: KeptVersions) {
    if (kept.isEmpty) return
    showKept(
        NotificationText.Res(R.string.ui_kept_after_reset_title),
        kept,
        if (kept.serverAnswered) R.plurals.ui_kept_after_reset else R.plurals.ui_kept_after_reset_unasked
    )
}

private fun NotificationManager.showKept(title: NotificationText, kept: KeptVersions, text: Int) {
    val count = kept.saves + kept.states
    show(
        title = title,
        subtitle = NotificationText.Plural(text, count, listOf(count)),
        type = NotificationType.INFO,
        duration = NotificationDuration.LONG
    )
}
