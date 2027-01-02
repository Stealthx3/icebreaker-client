package com.nendo.argosy.ui.common

import com.nendo.argosy.core.notification.NotificationText
import com.nendo.argosy.data.emulator.SessionHold
import com.nendo.argosy.res.ArgosyR as R

fun SessionHold.toNotificationText(): NotificationText = when (this) {
    SessionHold.PLAYING -> NotificationText.Res(R.string.error_save_slots_game_running)
    SessionHold.SAVE_NOT_FILED -> NotificationText.Res(R.string.error_save_slots_session_not_filed)
}
