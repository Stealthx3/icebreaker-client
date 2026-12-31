package com.nendo.argosy.data.sync

import com.nendo.argosy.domain.usecase.sync.SyncLibraryUseCase
import com.nendo.argosy.domain.usecase.sync.SyncPlatformUseCase
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import javax.inject.Inject
import javax.inject.Singleton

@Singleton
class PlatformSyncQueue internal constructor(
    private val syncPlatformUseCase: dagger.Lazy<SyncPlatformUseCase>,
    private val syncLibraryUseCase: dagger.Lazy<SyncLibraryUseCase>,
    dispatcher: CoroutineDispatcher,
    private val drainMutex: Mutex
) {
    @Inject
    constructor(
        syncPlatformUseCase: dagger.Lazy<SyncPlatformUseCase>,
        syncLibraryUseCase: dagger.Lazy<SyncLibraryUseCase>
    ) : this(syncPlatformUseCase, syncLibraryUseCase, Dispatchers.IO, Mutex())

    sealed interface Job {
        data class Library(val initializeFirst: Boolean, val changesSince: java.time.Instant? = null) : Job
        data class Platform(val id: Long, val name: String) : Job
    }

    private val scope = CoroutineScope(dispatcher + SupervisorJob())
    private data class Pending(val job: Job, val onComplete: (() -> Unit)?)

    private val pending = ArrayDeque<Pending>()
    private val afterLibrary = LinkedHashMap<Long, String>()
    private val lock = Any()

    private val _activeJob = MutableStateFlow<Job?>(null)
    val activeJob: StateFlow<Job?> = _activeJob.asStateFlow()

    private val _queuedPlatformIds = MutableStateFlow<Set<Long>>(emptySet())
    val queuedPlatformIds: StateFlow<Set<Long>> = _queuedPlatformIds.asStateFlow()

    private val _libraryQueued = MutableStateFlow(false)
    val libraryQueued: StateFlow<Boolean> = _libraryQueued.asStateFlow()

    val busyPlatformIds: StateFlow<Set<Long>> =
        combine(activeJob, queuedPlatformIds) { active, queued ->
            queued + ((active as? Job.Platform)?.id?.let { setOf(it) } ?: emptySet())
        }.stateIn(scope, SharingStarted.Eagerly, emptySet())

    val isLibraryBusy: StateFlow<Boolean> =
        combine(activeJob, libraryQueued) { active, queued ->
            queued || active is Job.Library
        }.stateIn(scope, SharingStarted.Eagerly, false)

    fun isPlatformBusy(platformId: Long): Boolean = synchronized(lock) {
        if (_libraryQueued.value) return true
        if (_activeJob.value is Job.Library) return true
        if (platformId in _queuedPlatformIds.value) return true
        val active = _activeJob.value
        active is Job.Platform && active.id == platformId
    }

    fun isLibraryBusyNow(): Boolean = synchronized(lock) {
        _libraryQueued.value || _activeJob.value is Job.Library
    }

    fun enqueuePlatform(
        platformId: Long,
        platformName: String,
        onComplete: (() -> Unit)? = null
    ): Boolean {
        synchronized(lock) {
            if (isPlatformBusy(platformId)) return false
            pending.addLast(Pending(Job.Platform(platformId, platformName), onComplete))
            _queuedPlatformIds.update { it + platformId }
        }
        scope.launch { drain() }
        return true
    }

    /**
     * Queues a platform sync once any library sync has finished. A library sync picks its
     * platforms when it starts, so a platform enabled while one runs is not part of it.
     */
    fun enqueuePlatformAfterLibrary(platformId: Long, platformName: String) {
        synchronized(lock) {
            if (isLibraryBusyNow()) {
                afterLibrary[platformId] = platformName
                return
            }
        }
        enqueuePlatform(platformId, platformName)
    }

    private fun queueAfterLibrary() {
        for ((id, name) in afterLibrary) {
            if (id in _queuedPlatformIds.value) continue
            pending.addLast(Pending(Job.Platform(id, name), onComplete = null))
            _queuedPlatformIds.update { it + id }
        }
        afterLibrary.clear()
    }

    fun enqueueLibrary(
        initializeFirst: Boolean = false,
        changesSince: java.time.Instant? = null,
        onComplete: (() -> Unit)? = null
    ): Boolean {
        synchronized(lock) {
            if (isLibraryBusyNow()) return false
            pending.addLast(Pending(Job.Library(initializeFirst, changesSince), onComplete))
            _libraryQueued.value = true
        }
        scope.launch { drain() }
        return true
    }

    private suspend fun drain() {
        do {
            if (!drainMutex.tryLock()) return
            try {
                runPending()
            } finally {
                drainMutex.unlock()
            }
        } while (synchronized(lock) { pending.isNotEmpty() })
    }

    private suspend fun runPending() {
        while (true) {
            val item = synchronized(lock) { pending.removeFirstOrNull() } ?: break
            val job = item.job
            _activeJob.value = job
            try {
                when (job) {
                    is Job.Platform -> syncPlatformUseCase.get().invoke(job.id, job.name)
                    is Job.Library -> syncLibraryUseCase.get()
                        .invoke(initializeFirst = job.initializeFirst, changesSince = job.changesSince)
                }
            } finally {
                synchronized(lock) {
                    when (job) {
                        is Job.Platform -> _queuedPlatformIds.update { it - job.id }
                        is Job.Library -> {
                            _libraryQueued.value = false
                            queueAfterLibrary()
                        }
                    }
                    _activeJob.value = null
                }
                item.onComplete?.invoke()
            }
        }
    }
}
