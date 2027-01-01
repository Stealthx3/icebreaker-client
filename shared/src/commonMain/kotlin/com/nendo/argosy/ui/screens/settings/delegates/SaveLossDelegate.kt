package com.nendo.argosy.ui.screens.settings.delegates

import com.nendo.argosy.core.notification.NotificationManager
import com.nendo.argosy.core.notification.NotificationText
import com.nendo.argosy.core.notification.showError
import com.nendo.argosy.data.repository.SaveLoss
import com.nendo.argosy.data.repository.SaveLossReader
import com.nendo.argosy.data.repository.SavesAtStake
import com.nendo.argosy.res.ArgosyR as R
import com.nendo.argosy.util.Logger
import javax.inject.Inject
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch

data class SaveLossQuestion(val loss: SaveLoss, val isChecking: Boolean = false)

/**
 * Stands between the yes to a larger deletion and the deletion: asks once more when saves that
 * are not confirmed on RomM would go with it.
 */
class SaveLossDelegate @Inject constructor(
    private val reader: SaveLossReader,
    private val notificationManager: NotificationManager
) {
    private class Deletion(val stake: SavesAtStake, val isStillWanted: () -> Boolean, val cancel: () -> Unit, val run: () -> Unit)

    private val _question = MutableStateFlow<SaveLossQuestion?>(null)
    val question: StateFlow<SaveLossQuestion?> = _question.asStateFlow()

    private var deletion: Deletion? = null
    private var isSlow = false

    /**
     * Calls [delete] when nothing would be lost for good, and after a second yes in every other case.
     * [isStillWanted] tells whether the first question is still open once RomM has answered. Another
     * deletion asked for meanwhile is turned down with a notice.
     */
    fun ask(scope: CoroutineScope, stake: SavesAtStake, isStillWanted: () -> Boolean, cancel: () -> Unit, delete: () -> Unit) {
        if (deletion != null) {
            if (isSlow) notificationManager.show(NotificationText.Res(R.string.ui_save_loss_still_checking))
            return
        }
        check(scope, Deletion(stake, isStillWanted, cancel, delete).also { deletion = it }, agreedTo = null)
    }

    fun confirm(scope: CoroutineScope) {
        val asked = _question.value?.takeIf { !it.isChecking } ?: return
        _question.value = asked.copy(isChecking = true)
        deletion?.let { check(scope, it, agreedTo = asked.loss) }
    }

    fun dismiss() {
        if (_question.value?.isChecking == true) return
        deletion?.cancel?.invoke()
        close()
    }

    private fun close() {
        deletion = null
        _question.value = null
    }

    private fun check(scope: CoroutineScope, deletion: Deletion, agreedTo: SaveLoss?) {
        scope.launch {
            val notice = launch {
                delay(NOTICE_AFTER_MS)
                isSlow = true
                notificationManager.show(NotificationText.Res(R.string.ui_save_loss_checking))
            }
            val loss = try {
                reader.read(deletion.stake)
            } catch (e: CancellationException) {
                close()
                throw e
            } catch (e: Exception) {
                Logger.error(TAG, "Saves at stake could not be read, nothing is deleted", e)
                null
            } finally {
                notice.cancel()
                isSlow = false
            }
            when {
                loss == null -> {
                    deletion.cancel()
                    close()
                    notificationManager.showError(NotificationText.Res(R.string.ui_save_loss_check_failed))
                }
                !deletion.isStillWanted() -> close()
                loss.count == 0 || (agreedTo != null && !loss.isMoreThan(agreedTo)) -> {
                    deletion.run()
                    close()
                }
                else -> _question.value = SaveLossQuestion(loss)
            }
        }
    }

    private companion object {
        const val TAG = "SaveLossDelegate"
        const val NOTICE_AFTER_MS = 800L
    }
}
