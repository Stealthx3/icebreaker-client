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
     * A key from the primary display. [action] and [repeatCount] are the source event's, and tell a tap
     * from a hold. [deviceId] is the source pad, whose button swaps the companion reads the key through.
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
