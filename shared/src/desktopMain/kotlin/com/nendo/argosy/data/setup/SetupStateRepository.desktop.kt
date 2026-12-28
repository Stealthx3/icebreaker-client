package com.nendo.argosy.data.setup

import com.nendo.argosy.data.model.SetupAccess
import com.nendo.argosy.data.permissions.SaveSyncGate
import com.nendo.argosy.data.preferences.AppPreferencesRepository
import com.nendo.argosy.data.preferences.StoragePreferencesRepository
import com.nendo.argosy.data.preferences.SyncPreferencesRepository
import com.nendo.argosy.domain.model.SetupFacts
import com.nendo.argosy.domain.setup.SetupRouter
import com.nendo.argosy.util.Logger
import com.nendo.argosy.util.SafeCoroutineScope
import javax.inject.Inject
import javax.inject.Singleton
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.onStart

@Singleton
actual class SetupStateRepository @Inject constructor(
    private val syncPreferences: SyncPreferencesRepository,
    private val storagePreferences: StoragePreferencesRepository,
    private val appPreferences: AppPreferencesRepository,
    private val legacyMigration: LegacySetupMigration,
    private val homeLayoutSeed: NewInstallHomeLayoutSeed,
    private val saveSyncGate: SaveSyncGate
) {
    private val scope = SafeCoroutineScope(Dispatchers.IO, TAG)

    private val migration = scope.async(start = CoroutineStart.LAZY) { migrateLegacySetup() }

    private val access = SetupAccess(
        allFiles = true,
        usageAccess = true,
        usageAccessGrantable = false,
        notifications = true,
        dualScreenDevice = false,
        defaultHome = true
    )

    actual val facts: Flow<SetupFacts> = combine(
        syncPreferences.preferences,
        storagePreferences.preferences,
        appPreferences.preferences
    ) { sync, storage, app ->
        SetupFacts(
            librarySignedIn = !sync.rommBaseUrl.isNullOrBlank() && !sync.rommToken.isNullOrBlank(),
            librarySourceConfirmed = sync.librarySourceConfirmed,
            libraryLocal = sync.localLibraryConfirmed,
            allFilesAccess = access.allFiles,
            usageAccess = access.usageAccess,
            usageAccessGrantable = access.usageAccessGrantable,
            usageAccessDeclined = app.usageAccessDeclined,
            notifications = access.notifications,
            romFolderPresent = !storage.romStoragePath.isNullOrBlank(),
            romFolderConfirmed = storage.romStoragePathConfirmed,
            saveSyncAnswered = sync.saveSyncAnswered,
            dualScreenDevice = access.dualScreenDevice,
            defaultHome = access.defaultHome,
            defaultHomeDeclined = app.defaultHomeDeclined,
            flowFinished = app.setupFlowFinished,
            pagesSeen = app.setupPagesSeen
        )
    }
        .onStart { migration.await() }
        .distinctUntilChanged()
        .flowOn(Dispatchers.IO)

    actual val needsSetup: Flow<Boolean> = facts.map { SetupRouter.needsSetup(it) }.distinctUntilChanged()

    actual fun refresh() = Unit

    actual suspend fun confirmLibrarySource() = syncPreferences.confirmRommLibrary()

    actual suspend fun confirmLocalLibrary() = syncPreferences.confirmLocalLibrary()

    actual suspend fun confirmRomFolder(path: String) = storagePreferences.confirmRomStoragePath(path)

    actual suspend fun declineDefaultHome() = appPreferences.declineDefaultHome()

    actual suspend fun declineUsageAccess() = appPreferences.declineUsageAccess()

    actual suspend fun markPagesSeen(tokens: Set<String>) = appPreferences.markSetupPagesSeen(tokens)

    actual suspend fun finishFlow() = appPreferences.finishSetupFlow()

    actual suspend fun seedNewInstallHomeLayout() {
        migration.await()
        homeLayoutSeed.run()
    }

    actual suspend fun answerSaveSync(enabled: Boolean): Boolean {
        if (enabled && !saveSyncGate.clearToEnable()) return false
        syncPreferences.answerSaveSync(enabled)
        return true
    }

    private suspend fun migrateLegacySetup() {
        try {
            legacyMigration.run()
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Logger.warn(TAG, "legacy setup migration failed", e)
        }
    }

    private companion object {
        const val TAG = "SetupState"
    }
}
