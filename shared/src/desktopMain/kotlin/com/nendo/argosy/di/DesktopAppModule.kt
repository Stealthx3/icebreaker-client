package com.nendo.argosy.di

import com.nendo.argosy.data.storage.DesktopFileAccessLayer
import com.nendo.argosy.data.storage.FileAccessLayer
import com.nendo.argosy.data.sync.SyncNotificationCopyResources
import com.nendo.argosy.domain.usecase.recap.MonthlyRecapOverride
import com.nendo.argosy.domain.usecase.recap.PreLaunchRecapOverride
import com.nendo.argosy.domain.usecase.sync.SyncNotificationCopy
import com.nendo.argosy.hardware.DesktopLEDController
import com.nendo.argosy.hardware.LEDController
import com.nendo.argosy.platform.PlatformApplication
import com.nendo.argosy.platform.PlatformContext
import com.squareup.moshi.Moshi
import dagger.Binds
import dagger.Module
import dagger.Provides
import dagger.multibindings.Multibinds
import javax.inject.Singleton

@Module(subcomponents = [DesktopViewModelComponent::class])
abstract class DesktopAppModule {

    @Binds
    @Singleton
    abstract fun bindFileAccessLayer(impl: DesktopFileAccessLayer): FileAccessLayer

    @Binds
    abstract fun bindSyncNotificationCopy(impl: SyncNotificationCopyResources): SyncNotificationCopy

    @Binds
    abstract fun bindLEDController(impl: DesktopLEDController): LEDController

    @Binds
    abstract fun bindContext(application: PlatformApplication): PlatformContext

    @Binds
    @ApplicationContext
    abstract fun bindApplicationContext(application: PlatformApplication): PlatformContext

    @Binds
    abstract fun bindAppEventFeedback(impl: com.nendo.argosy.ui.input.SoundFeedbackManager): com.nendo.argosy.core.input.AppEventFeedback

    @Binds
    abstract fun bindSfxCacheCleaner(impl: com.nendo.argosy.ui.input.SoundFeedbackManager): com.nendo.argosy.core.media.SfxCacheCleaner

    @Binds
    abstract fun bindLibrarySyncNotifier(impl: com.nendo.argosy.ui.screens.common.LibrarySyncBus): com.nendo.argosy.domain.usecase.sync.LibrarySyncNotifier

    @Multibinds
    abstract fun preLaunchRecapOverrides(): Set<PreLaunchRecapOverride>

    @Multibinds
    abstract fun monthlyRecapOverrides(): Set<MonthlyRecapOverride>

    @Binds
    @Singleton
    abstract fun bindMusicLibrary(impl: com.nendo.argosy.data.music.library.MusicLibraryRepository): com.nendo.argosy.data.music.library.MusicLibrary

    @Binds
    @Singleton
    abstract fun bindMusicPlaylists(impl: com.nendo.argosy.data.music.library.MusicPlaylistsRepository): com.nendo.argosy.data.music.library.MusicPlaylists

    @Binds
    @Singleton
    abstract fun bindHasheousClient(impl: com.nendo.argosy.data.metadata.HasheousClientImpl): com.nendo.argosy.data.metadata.HasheousClient

    @Binds
    @Singleton
    abstract fun bindIgdbClient(impl: com.nendo.argosy.data.metadata.IgdbClientImpl): com.nendo.argosy.data.metadata.IgdbClient

    @Binds
    @Singleton
    abstract fun bindRetroAchievementsLookup(impl: com.nendo.argosy.data.metadata.RetroAchievementsLookupImpl): com.nendo.argosy.data.metadata.RetroAchievementsLookup

    @Binds
    @Singleton
    abstract fun bindThumbnailProbe(impl: com.nendo.argosy.data.metadata.HttpThumbnailProbe): com.nendo.argosy.data.metadata.ThumbnailProbe

    @Binds
    @Singleton
    abstract fun bindLocalMetadataStore(impl: com.nendo.argosy.data.metadata.RoomLocalMetadataStore): com.nendo.argosy.data.metadata.LocalMetadataStore

    @Binds
    @Singleton
    abstract fun bindClientKeyVault(impl: com.nendo.argosy.data.remote.ssl.DesktopClientKeyVault): com.nendo.argosy.data.remote.ssl.ClientKeyVault

    @Binds
    abstract fun bindRunningGameNoticeCopy(impl: com.nendo.argosy.ui.common.RunningGameNoticeCopyResources): com.nendo.argosy.data.emulator.background.RunningGameNoticeCopy

    companion object {
        @Provides
        @Singleton
        fun provideTitleIdResolver(): com.nendo.argosy.data.metadata.TitleIdResolver = com.nendo.argosy.data.metadata.UnboundTitleIdResolver

        @Provides
        @Singleton
        fun provideRomScanActivity(): com.nendo.argosy.data.scanner.RomScanActivity =
            object : com.nendo.argosy.data.scanner.RomScanActivity {
                override val isScanning: kotlinx.coroutines.flow.Flow<Boolean> = kotlinx.coroutines.flow.flowOf(false)

                override suspend fun scanFolder(path: String, adoptRomMMatches: Boolean) = Unit
            }

        @Provides
        @Singleton
        fun provideMoshi(): Moshi = Moshi.Builder().build()
    }
}
