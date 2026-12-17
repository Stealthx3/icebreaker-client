package com.nendo.argosy.ui.notification

expect class ExternalLaunchCover {
    fun canCover(): Boolean

    fun begin(gameId: Long?, gameTitle: String?, emulatorPackage: String, backdropPath: String?)

    fun cancel()
}
