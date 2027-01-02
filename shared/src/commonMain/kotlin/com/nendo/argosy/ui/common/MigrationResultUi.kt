package com.nendo.argosy.ui.common

import androidx.annotation.StringRes
import com.nendo.argosy.core.notification.NotificationText
import com.nendo.argosy.core.notification.NotificationType
import com.nendo.argosy.domain.usecase.MigrationResult
import com.nendo.argosy.res.ArgosyR as R

/**
 * `MigrationResult` lives in `domain/` and must not import `R`, so the completion notification
 * text is composed here from its raw counts. [resId] lets each call site (global migration,
 * per-platform migration) supply its own string so identical English is never shared between
 * usage sites. Folders that were renamed at the new place are listed for both.
 */
fun MigrationResult.toNotificationText(@StringRes resId: Int): NotificationText =
    if (keptFolders.isEmpty()) {
        NotificationText.Res(resId, listOf(migrated, skipped, failed))
    } else {
        NotificationText.Res(R.string.notif_storage_migrate_kept_folders, listOf(migrated, skipped, failed, keptFolders.joinToString("\n")))
    }

fun MigrationResult.notificationType(): NotificationType =
    if (failed > 0 || keptFolders.isNotEmpty()) NotificationType.WARNING else NotificationType.SUCCESS
