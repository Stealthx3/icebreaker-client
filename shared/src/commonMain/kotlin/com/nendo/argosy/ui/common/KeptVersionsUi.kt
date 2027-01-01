package com.nendo.argosy.ui.common

import com.nendo.argosy.core.notification.NotificationDuration
import com.nendo.argosy.core.notification.NotificationManager
import com.nendo.argosy.core.notification.NotificationText
import com.nendo.argosy.core.notification.NotificationType
import com.nendo.argosy.core.notification.showSuccess
import com.nendo.argosy.data.repository.KeptVersions
import com.nendo.argosy.res.ArgosyR as R

/**
 * Reports [done], and with it the saves and states that stayed on this computer.
 */
fun NotificationManager.showDeleted(done: NotificationText, kept: KeptVersions) {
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
