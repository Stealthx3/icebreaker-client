package com.nendo.argosy.ui.notification

import javax.inject.Inject
import javax.inject.Singleton

@Singleton
actual class ExternalLaunchCover @Inject constructor() {
    actual fun canCover(): Boolean = false

    actual fun begin(gameId: Long?, gameTitle: String?, emulatorPackage: String, backdropPath: String?) = Unit

    actual fun cancel() = Unit
}
