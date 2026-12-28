package com.nendo.argosy.data.emulator.background

/**
 * An app with a task on screen or in the background. [game] is set when the app is an emulator
 * still holding the game a session of ours ended in. [runStartedAtMillis] is when the process
 * holding it started, the start of the run its play time is counted from; [hardcore] is true
 * only for a built-in game running under RetroAchievements hardcore rules. [platformSlug] is set
 * for a game slot, whose pool weight it decides.
 */
data class RunningApp(
    val taskId: Int,
    val packageName: String,
    val displayId: Int,
    val rssKb: Long?,
    val game: BackgroundGame?,
    val runStartedAtMillis: Long?,
    val hardcore: Boolean,
    val slotIndex: Int?,
    val platformSlug: String? = null
)
