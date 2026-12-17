package com.nendo.argosy.data.emulator

import com.nendo.argosy.platform.PlatformContext

actual fun setGameSessionMusicPlaying(context: PlatformContext, playing: Boolean) = GameSessionService.setMusicPlaying(context, playing)
