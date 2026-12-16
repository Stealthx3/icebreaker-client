package com.nendo.argosy

interface CompanionHost {
    fun onForegroundChanged(isForeground: Boolean)
    fun onSessionStarted(gameId: Long, isHardcore: Boolean, channelName: String?)
    fun onSessionHardcoreChanged(isHardcore: Boolean, channelName: String?)
    fun onSessionEnded()
    fun onLibraryRefresh()
    fun onAccountSwitched()
    fun onOverlayRequested(eventName: String)
    fun onRoleSwapped(isSwapped: Boolean)
    fun onOverlayClosed()
    fun onBackgroundForward()
    /**
     * A key from the primary display. [action] and [repeatCount] come straight from the source
     * event because the companion cannot tell a tap from a hold without them, and a forwarded
     * down-only stream makes every press look instantaneous. [deviceId] is the source pad, whose
     * button swaps the companion reads the key through.
     */
    fun onForwardKey(
        keyCode: Int,
        action: Int,
        repeatCount: Int,
        deviceId: Int
    )
    fun refocusSelf()
    fun onDownloadCompleted(gameId: Long)
    fun finishCompanion()
}
