package com.nendo.argosy.domain.usecase.savechannel

import com.nendo.argosy.data.emulator.OpenSessionGuard
import com.nendo.argosy.data.emulator.SessionHold
import com.nendo.argosy.data.repository.ActiveSaveRepository
import com.nendo.argosy.domain.usecase.save.RestoreCachedSaveUseCase
import com.nendo.argosy.domain.usecase.state.RestoreCachedStatesUseCase
import javax.inject.Inject

/**
 * Opens an empty save slot and makes the game start from nothing, without the previous slot's
 * states. A game whose session is open gets no new slot; the returned [SessionHold] says why.
 */
class CreateSaveChannelUseCase @Inject constructor(
    private val activeSaveRepository: ActiveSaveRepository,
    private val restoreCachedSaveUseCase: RestoreCachedSaveUseCase,
    private val restoreCachedStatesUseCase: RestoreCachedStatesUseCase,
    private val contextResolver: SaveChannelContextResolver,
    private val openSessions: OpenSessionGuard
) {
    suspend operator fun invoke(gameId: Long, channelName: String, coreId: String? = null): SessionHold? {
        openSessions.holdOn(gameId)?.let { return it }
        activeSaveRepository.createChannel(gameId, channelName)

        val context = contextResolver.resolve(gameId, coreId)
        context.emulatorId?.let { restoreCachedSaveUseCase.clearActiveSave(gameId, it) }

        if (context.movesStates) {
            restoreCachedStatesUseCase(
                gameId = gameId,
                channelName = channelName,
                emulatorPackage = context.emulatorPackage!!,
                coreId = context.coreId
            )
        }
        return null
    }
}
