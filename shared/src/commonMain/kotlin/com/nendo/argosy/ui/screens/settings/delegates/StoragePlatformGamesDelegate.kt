package com.nendo.argosy.ui.screens.settings.delegates

import com.nendo.argosy.core.notification.NotificationDuration
import com.nendo.argosy.core.notification.NotificationManager
import com.nendo.argosy.core.notification.NotificationText
import com.nendo.argosy.core.notification.NotificationType
import com.nendo.argosy.data.repository.GameRepository
import com.nendo.argosy.domain.usecase.download.FilePickerFlowUseCase
import com.nendo.argosy.domain.usecase.storage.GameStorageBreakdownUseCase
import com.nendo.argosy.domain.usecase.storage.GameStorageBucket
import com.nendo.argosy.res.ArgosyR as R
import com.nendo.argosy.ui.common.GameConfirm
import com.nendo.argosy.ui.common.showDeleted
import com.nendo.argosy.ui.screens.common.GameActionsDelegate
import com.nendo.argosy.ui.screens.settings.GameStorageCategoryDeleteConfirm
import com.nendo.argosy.ui.screens.settings.StorageLocationFilter
import com.nendo.argosy.ui.screens.settings.StoragePlatformGamesState
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import javax.inject.Inject

class StoragePlatformGamesDelegate @Inject constructor(
    private val breakdownUseCase: GameStorageBreakdownUseCase,
    private val gameActions: GameActionsDelegate,
    private val filePickerFlowUseCase: FilePickerFlowUseCase,
    private val gameRepository: GameRepository,
    private val notificationManager: NotificationManager
) {
    private val _state = MutableStateFlow(StoragePlatformGamesState())
    val state: StateFlow<StoragePlatformGamesState> = _state.asStateFlow()

    fun open(platformId: Long, platformName: String, scope: CoroutineScope) {
        _state.update {
            StoragePlatformGamesState(
                selectedPlatformId = platformId,
                platformName = platformName,
                isLoading = true,
                sort = it.sort
            )
        }
        reload(scope)
    }

    fun openLocalOnly(scope: CoroutineScope) {
        _state.update { StoragePlatformGamesState(localOnly = true, isLoading = true, sort = it.sort) }
        reload(scope)
    }

    fun cycleSort() = _state.update { it.copy(sort = it.sort.next(), highlightedCategoryIndex = 0) }

    fun reload(scope: CoroutineScope, onPlatformEmpty: (() -> Unit)? = null) {
        val current = _state.value
        if (!current.localOnly && current.selectedPlatformId < 0) return
        scope.launch {
            val games = if (current.localOnly) {
                breakdownUseCase.loadLocalOnly()
            } else {
                breakdownUseCase.loadPlatform(current.selectedPlatformId)
            }
            val covers = gameRepository.getArt(games.map { it.gameId }).mapValues { (_, art) -> art.coverPath }
            _state.update {
                it.copy(
                    isLoading = false,
                    games = games,
                    coverPaths = covers
                )
            }
            if (games.isEmpty()) onPlatformEmpty?.invoke()
        }
    }

    fun setHighlightedCategory(index: Int) = _state.update { it.copy(highlightedCategoryIndex = index) }

    fun setLocationFilter(filter: StorageLocationFilter) =
        _state.update { it.copy(locationFilter = filter, highlightedCategoryIndex = 0) }

    fun cycleLocationFilter(delta: Int) = _state.update {
        val entries = StorageLocationFilter.entries
        it.copy(
            locationFilter = entries[(it.locationFilter.ordinal + delta).mod(entries.size)],
            highlightedCategoryIndex = 0
        )
    }

    fun requestDeleteConfirm(gameId: Long) {
        val game = _state.value.games.find { it.gameId == gameId } ?: return
        _state.update {
            it.copy(
                deleteConfirm = GameConfirm.DeleteDownload(
                    gameId = gameId,
                    title = game.title,
                    hasSoundtrack = game.hasSoundtrack,
                    unsyncedSaves = game.unsyncedSaves,
                    platformSlug = game.platformSlug
                )
            )
        }
    }

    fun dismissDeleteConfirm() = _state.update { it.copy(deleteConfirm = null) }

    fun requestCategoryDeleteConfirm(gameId: Long, bucket: GameStorageBucket) {
        if (bucket == GameStorageBucket.BASE) return
        val game = _state.value.games.find { it.gameId == gameId } ?: return
        val row = game.buckets.firstOrNull { it.bucket == bucket } ?: return
        if (row.rommFileIds.isEmpty()) return
        _state.update {
            it.copy(
                categoryDeleteConfirm = GameStorageCategoryDeleteConfirm(
                    gameId = gameId,
                    bucket = bucket,
                    fileCount = row.fileCount,
                    totalBytes = row.totalBytes
                )
            )
        }
    }

    fun dismissCategoryDeleteConfirm() = _state.update { it.copy(categoryDeleteConfirm = null) }

    fun confirmDeleteGame(gameId: Long, withSoundtrack: Boolean, scope: CoroutineScope, onPlatformEmpty: () -> Unit) {
        _state.update { it.copy(deleteConfirm = null) }
        scope.launch {
            val kept = gameActions.deleteLocalFile(gameId, withSoundtrack)
            notificationManager.showDeleted(NotificationText.Res(R.string.settings_storage_notice_download_deleted), kept)
            reload(scope, onPlatformEmpty)
        }
    }

    /**
     * Removes the files of a platform's games and reports how many, and which games were left.
     */
    suspend fun removeLocalFiles(platformId: Long, platformName: String) {
        val result = gameActions.removeLocalFiles(platformId)
        if (result.left.isNotEmpty()) {
            val titles = result.left.take(TITLES_SHOWN).joinToString() + if (result.left.size > TITLES_SHOWN) " …" else ""
            notificationManager.show(
                title = NotificationText.Res(R.string.settings_shell_vm_files_left_title),
                subtitle = NotificationText.Res(R.string.settings_shell_vm_files_left_subtitle, listOf(titles, result.removed)),
                type = NotificationType.INFO,
                duration = NotificationDuration.LONG
            )
        } else if (result.removed > 0) {
            notificationManager.show(
                title = NotificationText.Res(R.string.settings_shell_vm_files_removed_title),
                subtitle = NotificationText.Plural(
                    R.plurals.settings_shell_vm_files_removed_subtitle,
                    result.removed,
                    listOf(result.removed, platformName)
                ),
                type = NotificationType.SUCCESS,
                duration = NotificationDuration.MEDIUM
            )
        }
    }

    fun deleteCategory(gameId: Long, bucket: GameStorageBucket, scope: CoroutineScope, onPlatformEmpty: () -> Unit) {
        if (bucket == GameStorageBucket.BASE) return
        val current = _state.value
        val breakdown = current.games.find { it.gameId == gameId } ?: return
        val targetIds = breakdown.buckets.firstOrNull { it.bucket == bucket }?.rommFileIds?.toSet().orEmpty()
        _state.update { it.copy(categoryDeleteConfirm = null) }
        if (targetIds.isEmpty()) return
        scope.launch {
            val setup = filePickerFlowUseCase.buildManageRows(gameId)
            if (setup != null) {
                val keep = setup.preselectedFileIds - targetIds
                filePickerFlowUseCase.applyManagedSelection(gameId, setup.rows, keep)
            }
            reload(scope, onPlatformEmpty)
        }
    }

    private companion object {
        const val TITLES_SHOWN = 5
    }
}
