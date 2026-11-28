package com.nendo.argosy.data.emulator

import com.nendo.argosy.data.apps.HostApplications
import com.nendo.argosy.data.local.dao.EmulatorConfigDao
import com.nendo.argosy.data.local.dao.GameDao
import com.nendo.argosy.data.local.entity.GameEntity
import com.nendo.argosy.data.model.GameSource
import com.nendo.argosy.data.preferences.AccountSwitchMarkerStore
import com.nendo.argosy.data.repository.GameUserOverlayWriter
import com.nendo.argosy.data.storage.StorageVolumeHealth
import com.nendo.argosy.platform.HostGameProcess
import com.nendo.argosy.platform.HostShell
import com.nendo.argosy.platform.PlatformIntentType as Intent
import com.nendo.argosy.util.Logger
import java.io.File
import java.time.Instant
import javax.inject.Inject
import javax.inject.Singleton
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

private const val TAG = "GameLauncher"

/**
 * Launches a single-file game on a host emulator found by [EmulatorDetector]. The emulator comes
 * from [EmulatorResolver.getEmulatorPackageForGame], so the launcher and every screen that names
 * the game's emulator agree. A multi-disc game launches its playlist when the emulator takes one
 * ([LinuxEmulator.m3u], or a RetroArch core on an m3u platform) and otherwise one chosen disc.
 * Variants, Steam, GameNative and Android apps are not launched on desktop yet.
 */
@Singleton
actual class GameLauncher @Inject constructor(
    private val gameDao: GameDao,
    private val emulatorConfigDao: EmulatorConfigDao,
    private val emulatorResolver: EmulatorResolver,
    private val emulatorDetector: EmulatorDetector,
    private val overlayWriter: GameUserOverlayWriter,
    private val accountSwitchMarkerStore: AccountSwitchMarkerStore,
    private val baseRomFileResolver: BaseRomFileResolver,
    private val volumeHealth: StorageVolumeHealth,
    private val m3uManager: M3uManager
) {
    actual suspend fun launch(gameId: Long, discId: Long?, forResume: Boolean, selectedDiscPath: String?, variantFileId: Long?, skipVariantPrompt: Boolean, allowVariantPrompt: Boolean, prefetchedGame: GameEntity?): LaunchResult = withContext(Dispatchers.IO) {
        launchInternal(gameId, forResume, selectedDiscPath, prefetchedGame)
    }

    private suspend fun launchInternal(gameId: Long, forResume: Boolean, selectedDiscPath: String?, prefetchedGame: GameEntity?): LaunchResult {
        if (accountSwitchMarkerStore.isSwitching()) {
            Logger.warn(TAG, "launch() refused: an account switch is in progress")
            return LaunchResult.Error("Finishing the account switch - try again in a moment")
        }

        val game = prefetchedGame ?: gameDao.getById(gameId)
            ?: return LaunchResult.Error("Game not found")

        when {
            game.source == GameSource.STEAM -> return LaunchResult.Error("Steam games cannot be launched on desktop yet")
            game.source == GameSource.GAMENATIVE -> return LaunchResult.Error("GameNative games cannot be launched on desktop")
            game.source == GameSource.ANDROID_APP || game.platformSlug == "android" -> return launchHostApp(game)
        }

        val romPath = game.localPath ?: return LaunchResult.NoRomFile(null)
        var romFile = File(romPath)
        if (!romFile.exists()) {
            if (volumeHealth.newProbe().isGenuinelyAbsent(romPath)) {
                gameDao.clearLocalPath(game.id)
            }
            return LaunchResult.NoRomFile(romPath)
        }
        romFile = baseRomFileResolver.resolve(game, romFile)

        val packageName = emulatorResolver.getEmulatorPackageForGame(game.id, game.platformId, game.platformSlug)
        val emulator = packageName?.let { emulatorDetector.getByPackage(it) }
        val install = packageName?.let { emulatorDetector.linuxInstall(it) }
        if (emulator == null && packageName != null && !EmulatorRegistry.isKnownPackage(packageName)) {
            HostApplications.find(packageName)?.let { app ->
                if (!forResume) overlayWriter.recordPlayStart(gameId, Instant.now())
                Logger.info(TAG, "[Launch] ${romFile.name} via host app ${app.id} | gameId=$gameId | platform=${game.platformSlug}")
                return LaunchResult.Success(
                    LinuxLaunch.intent(app.id, HostApplications.commandFor(app, romFile.absolutePath), app.workingDirectory)
                )
            }
        }
        if (emulator == null || install == null) {
            Logger.warn(TAG, "launch() failed: no host emulator for platform=${game.platformSlug} (package=$packageName)")
            return LaunchResult.NoEmulator(game.platformSlug)
        }

        romFile = when (val choice = discChoice(game, romFile, emulator, selectedDiscPath)) {
            is DiscChoice.Launch -> choice.file
            is DiscChoice.Stop -> return choice.result
        }

        val command = when (emulator.launchConfig) {
            is LaunchConfig.RetroArch -> {
                val coreName = resolveCoreName(game) ?: return LaunchResult.NoCore(game.platformSlug)
                val corePath = findRetroArchCore(install, coreName)
                    ?: installRetroArchCore(install, coreName).getOrElse { error ->
                        return LaunchResult.NoCore(
                            game.platformSlug,
                            "${coreName}_libretro.so is not installed in RetroArch, and downloading it failed: ${error.message}"
                        )
                    }
                LinuxLaunch.retroArch(install, corePath, romFile.absolutePath)
            }
            else -> LinuxLaunch.standalone(emulator.id, install, romFile.absolutePath)
        } ?: return LaunchResult.Error("Failed to launch ${emulator.displayName}").also {
            Logger.error(TAG, "launch() failed: no verified command line for ${emulator.id} (${install.kind})")
        }

        if (!forResume) {
            overlayWriter.recordPlayStart(gameId, Instant.now())
        }
        Logger.info(TAG, "[Launch] ${romFile.name} via ${emulator.displayName} | gameId=$gameId | platform=${game.platformSlug} | ${install.kind} ${install.target}")
        return LaunchResult.Success(LinuxLaunch.intent(emulator.packageName, command))
    }

    private suspend fun discChoice(game: GameEntity, romFile: File, emulator: EmulatorDef, selectedDiscPath: String?): DiscChoice {
        val isPlaylist = romFile.extension.equals("m3u", ignoreCase = true)
        if (!game.isMultiDisc && !isPlaylist) return DiscChoice.Launch(romFile)
        val playlist = when (val result = m3uManager.ensureM3u(game)) {
            is M3uResult.Valid -> result.m3uFile
            is M3uResult.Generated -> result.m3uFile
            is M3uResult.SingleDisc -> return DiscChoice.Launch(result.discFile)
            is M3uResult.NotApplicable, is M3uResult.Error -> romFile.takeIf { isPlaylist } ?: return DiscChoice.Launch(romFile)
        }
        if (acceptsPlaylist(emulator, game.platformSlug)) return DiscChoice.Launch(playlist)
        selectedDiscPath?.let { return DiscChoice.Launch(File(it)) }
        val discs = M3uManager.parseAllDiscs(playlist).filter { it.exists() }
        return when (discs.size) {
            0 -> DiscChoice.Stop(LaunchResult.NoRomFile(playlist.absolutePath))
            1 -> DiscChoice.Launch(discs.single())
            else -> DiscChoice.Stop(
                LaunchResult.SelectDisc(game.id, discs.mapIndexed { index, file -> DiscOption(file.name, file.absolutePath, index + 1) })
            ).also { Logger.info(TAG, "${emulator.displayName} takes one disc; asking which of ${discs.size} | gameId=${game.id}") }
        }
    }

    private fun acceptsPlaylist(emulator: EmulatorDef, platformSlug: String): Boolean =
        if (emulator.launchConfig is LaunchConfig.RetroArch) M3uManager.supportsM3u(platformSlug)
        else LinuxEmulators.byId(emulator.id)?.m3u == true

    private sealed interface DiscChoice {
        data class Launch(val file: File) : DiscChoice
        data class Stop(val result: LaunchResult) : DiscChoice
    }

    private suspend fun launchHostApp(game: GameEntity): LaunchResult {
        val packageName = game.packageName
            ?: return LaunchResult.Error("Android game missing package name").also {
                Logger.warn(TAG, "launchHostApp() failed: missing packageName")
            }
        val app = HostApplications.find(packageName)
            ?: return LaunchResult.NoAndroidApp(packageName).also {
                Logger.warn(TAG, "launchHostApp() failed: no desktop entry for $packageName")
            }
        overlayWriter.recordPlayStart(game.id, Instant.now())
        Logger.info(TAG, "Launching host app: $packageName")
        return LaunchResult.Success(LinuxLaunch.intent(app.id, app.exec, app.workingDirectory))
    }

    private fun findRetroArchCore(install: LinuxInstall, coreName: String): String? {
        val home = System.getProperty("user.home")
        val config = HostShell.run(listOf("cat", LinuxLaunch.retroArchConfigPath(install, home)))
        val candidates = LinuxLaunch.retroArchCoreCandidates(install, home, coreName, config)
        val found = HostShell.runScript(
            "for f in \"$@\"; do [ -f \"\$f\" ] && { printf '%s' \"\$f\"; exit 0; }; done",
            candidates
        )
        return found?.takeIf { it.isNotBlank() }
    }

    private fun installRetroArchCore(install: LinuxInstall, coreName: String): Result<String> {
        val dir = File(LinuxLaunch.retroArchCoreInstallDir(install, System.getProperty("user.home")))
        Logger.info(TAG, "[Launch] ${coreName}_libretro.so is missing; downloading it from the libretro buildbot")
        return RetroArchCoreInstaller.install(coreName, dir)
            .map { it.absolutePath }
            .onSuccess { Logger.info(TAG, "[Launch] installed ${coreName}_libretro.so for RetroArch") }
            .onFailure { Logger.warn(TAG, "[Launch] ${coreName}_libretro.so download failed: ${it.message}") }
    }

    private suspend fun resolveCoreName(game: GameEntity): String? {
        val configured = emulatorConfigDao.getByGameId(game.id)?.coreName
            ?: emulatorConfigDao.getDefaultForPlatform(game.platformId)?.coreName
        if (configured != null) return normalizeLegacyCoreName(configured, game.platformSlug)
        return EmulatorRegistry.getDefaultCore(game.platformSlug)?.id
            ?: EmulatorRegistry.getPreferredCore(game.platformSlug)
    }

    private fun normalizeLegacyCoreName(coreName: String, platformSlug: String): String {
        val externalCores = EmulatorRegistry.getSelectableCores(platformSlug, isBuiltIn = false)
        if (externalCores.any { it.id == coreName }) return coreName
        val isBuiltinCore = com.nendo.argosy.libretro.LibretroCoreRegistry
            .getCoresForPlatform(platformSlug).any { it.coreId == coreName }
        if (isBuiltinCore) {
            EmulatorRegistry.getDefaultSelectableCore(platformSlug, isBuiltIn = false)?.id?.let { return it }
        }
        return externalCores.find { it.id.startsWith(coreName) }?.id ?: coreName
    }

    actual suspend fun buildInstallIntent(game: GameEntity, file: File): Intent? = null

    actual suspend fun buildBatchInstallIntent(game: GameEntity, files: List<File>): Intent? = null

    actual suspend fun forceStopEmulator(packageName: String) {
        HostGameProcess.stop(packageName)
    }
}
