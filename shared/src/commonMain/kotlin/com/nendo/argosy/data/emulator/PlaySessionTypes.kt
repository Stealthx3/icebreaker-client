package com.nendo.argosy.data.emulator

import java.time.Instant

/**
 * Whether a session knows the save slot it started on. [NOT_RECORDED] is a session stored by a
 * version that kept no slot, [UNREAD] one whose slot was unreadable at the start. [READ_LATE] names
 * the slot in play at the end of the session.
 */
enum class SessionSlotState {
    NOT_RECORDED, READ, UNREAD, READ_LATE;

    val isKnown: Boolean get() = this == READ || this == READ_LATE
}

/**
 * The save slot a session started on; null is the default one.
 */
data class SessionSlot(val channelName: String?)

data class ActiveSession(
    val gameId: Long,
    val startTime: Instant,
    val emulatorPackage: String,
    val coreName: String? = null,
    val isHardcore: Boolean = false,
    val isNewGame: Boolean = false,
    val channelName: String? = null,
    val slotState: SessionSlotState = SessionSlotState.NOT_RECORDED,
    val isNetplayGuest: Boolean = false,
    val variantFileId: Long? = null,
    val origin: LaunchOrigin = LaunchOrigin.INTERNAL
)

sealed class SessionEndResult {
    data object Success : SessionEndResult()
    data object Duplicate : SessionEndResult()
    data object Skipped : SessionEndResult()
    data class SaveUnreadable(val dirPath: String, val emulatorId: String) : SessionEndResult()
    data class Error(val message: String) : SessionEndResult()
}

data class SaveConflictEvent(
    val gameId: Long,
    val emulatorId: String,
    val channelName: String?,
    val localTimestamp: Instant,
    val serverTimestamp: Instant,
    val serverDeviceName: String? = null,
    val conflictId: Long? = null,
    val isHardcoreDowngrade: Boolean = false,
    val isMisplaced: Boolean = false
)
