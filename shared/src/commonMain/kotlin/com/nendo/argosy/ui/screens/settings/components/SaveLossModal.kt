package com.nendo.argosy.ui.screens.settings.components

import androidx.compose.runtime.Composable
import com.nendo.argosy.data.repository.SaveLoss
import com.nendo.argosy.res.ArgosyR as R
import com.nendo.argosy.res.pluralStringResource
import com.nendo.argosy.res.stringResource
import com.nendo.argosy.ui.primitives.ArgosyConfirmModalHost
import com.nendo.argosy.ui.screens.settings.delegates.SaveLossQuestion

private const val MAX_TITLES = 8

/**
 * Asks before saves that are not confirmed on RomM are deleted for good. Starts on Cancel.
 */
@Composable
fun SaveLossModal(question: SaveLossQuestion?, onDelete: () -> Unit, onDismiss: () -> Unit) {
    ArgosyConfirmModalHost(
        visible = question != null && !question.isChecking,
        title = stringResource(R.string.ui_save_loss_title),
        message = question?.let { saveLossMessage(it.loss) }.orEmpty(),
        confirmLabel = stringResource(R.string.ui_save_loss_confirm),
        destructive = true,
        onConfirm = onDelete,
        onDismiss = onDismiss
    )
}

@Composable
private fun saveLossMessage(loss: SaveLoss): String {
    val text = if (loss.serverAnswered) R.plurals.ui_save_loss_only_here else R.plurals.ui_save_loss_unknown
    val sentence = pluralStringResource(text, loss.count, loss.count)
    if (loss.gameTitles.isEmpty()) return sentence
    val shown = loss.gameTitles.take(MAX_TITLES).joinToString(", ")
    val more = loss.gameTitles.size - MAX_TITLES
    val games = if (more > 0) {
        pluralStringResource(R.plurals.ui_save_loss_games_more, more, more, shown)
    } else {
        stringResource(R.string.ui_save_loss_games, shown)
    }
    if (loss.uncopied.isEmpty()) return "$sentence\n\n$games"
    val names = loss.uncopied.values.map { it.label }.sortedWith(String.CASE_INSENSITIVE_ORDER)
    val uncopied = names.take(MAX_TITLES).joinToString(", ") + if (names.size > MAX_TITLES) " …" else ""
    return "$sentence\n\n$games\n\n${stringResource(R.string.ui_save_loss_uncopied, uncopied)}"
}
