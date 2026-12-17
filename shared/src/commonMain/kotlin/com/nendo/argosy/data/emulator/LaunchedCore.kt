package com.nendo.argosy.data.emulator

import com.nendo.argosy.data.local.dao.EmulatorConfigDao
import com.nendo.argosy.data.local.entity.GameEntity

/**
 * The RetroArch core [game] starts on: the one chosen for the game or its platform, else the
 * platform's default. Launching and every save lookup ask here, so both always mean the same folder.
 */
suspend fun EmulatorConfigDao.launchedCoreFor(game: GameEntity): String? =
    EmulatorRegistry.launchedCore(game.platformSlug, chosenCoreFor(game))

suspend fun EmulatorConfigDao.chosenCoreFor(game: GameEntity): String? =
    getByGameId(game.id)?.coreName ?: getDefaultForPlatform(game.platformId)?.coreName

/**
 * The core whose RetroArch folder holds [game]'s save. Null where RetroArch may start another core
 * than the one set here, and none is set.
 */
suspend fun EmulatorConfigDao.saveCoreFor(game: GameEntity): String? =
    if (RetroArchHostLayout.savesFollowLaunchedCore) launchedCoreFor(game) else chosenCoreFor(game)
