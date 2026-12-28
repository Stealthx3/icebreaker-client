package com.nendo.argosy.data.setup

import com.nendo.argosy.domain.model.SetupFacts
import kotlinx.coroutines.flow.Flow

expect class SetupStateRepository {
    val facts: Flow<SetupFacts>

    val needsSetup: Flow<Boolean>

    fun refresh()

    suspend fun confirmLibrarySource()

    suspend fun confirmLocalLibrary()

    suspend fun confirmRomFolder(path: String)

    suspend fun declineDefaultHome()

    suspend fun declineUsageAccess()

    suspend fun markPagesSeen(tokens: Set<String>)

    suspend fun finishFlow()

    suspend fun seedNewInstallHomeLayout()

    suspend fun answerSaveSync(enabled: Boolean): Boolean
}
