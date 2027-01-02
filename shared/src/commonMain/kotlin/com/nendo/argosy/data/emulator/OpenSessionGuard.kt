package com.nendo.argosy.data.emulator

import com.nendo.argosy.data.preferences.UserPreferencesRepository
import javax.inject.Inject
import javax.inject.Singleton

enum class SessionHold { PLAYING, SAVE_NOT_FILED }

/**
 * Tells whether a game's save slots must stay as they are: [SessionHold.PLAYING] while the game
 * runs, [SessionHold.SAVE_NOT_FILED] until the save of its last session is filed.
 */
@Singleton
class OpenSessionGuard @Inject constructor(
    private val preferencesRepository: UserPreferencesRepository,
    private val playSessionTracker: dagger.Lazy<PlaySessionTracker>
) {
    suspend fun holdOn(gameId: Long): SessionHold? = when (gameId) {
        playSessionTracker.get().activeSession.value?.gameId -> SessionHold.PLAYING
        preferencesRepository.getPersistedSession()?.gameId -> SessionHold.SAVE_NOT_FILED
        else -> null
    }
}
