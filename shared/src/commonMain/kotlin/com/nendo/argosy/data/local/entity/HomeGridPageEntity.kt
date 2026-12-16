package com.nendo.argosy.data.local.entity

import androidx.room.ColumnInfo
import androidx.room.Entity
import androidx.room.Index
import androidx.room.PrimaryKey

@Entity(
    tableName = "home_grid_pages",
    indices = [Index(value = ["ownerUserId", "gridKind", "sortOrder", "startLine"], unique = true)]
)
data class HomeGridPageEntity(
    @PrimaryKey(autoGenerate = true)
    val id: Long = 0,
    val ownerUserId: Long?,
    val sortOrder: Int,
    val name: String? = null,
    val backgroundKind: String = PageBackgroundKind.NONE.name,
    val backgroundPath: String? = null,
    val backgroundGameId: Long? = null,
    val audioKind: String = PageAudioKind.GLOBAL.name,
    val audioPath: String? = null,
    val createdAt: Long = System.currentTimeMillis(),
    @ColumnInfo(defaultValue = "PAGED")
    val gridKind: String = "PAGED",
    @ColumnInfo(defaultValue = "0")
    val startLine: Int = 0,
    val blurPercent: Int? = null,
    val dimPercent: Int? = null
)

/**
 * [GAME_ART] draws artwork already held for a game in the library, so a page can be themed without
 * bringing a second copy of the image onto the device. [COVER_GLOW] stores no path: it draws colours
 * sampled from the cover of the game focused most recently.
 */
enum class PageBackgroundKind {
    NONE,
    FILE,
    GAME_ART,
    COVER_GLOW;

    companion object {
        fun fromString(value: String?): PageBackgroundKind =
            entries.find { it.name == value } ?: NONE
    }
}

/**
 * What the page does about sound. [TILE] hands the output to whatever video tile is playing on the
 * page, and [THEME] plays the page's own file; both stand in for the launcher's music while the
 * page is shown. [SILENT] stops the launcher's music and plays nothing in its place.
 */
enum class PageAudioKind {
    GLOBAL,
    THEME,
    TILE,
    SILENT;

    companion object {
        fun fromString(value: String?): PageAudioKind =
            entries.find { it.name == value } ?: GLOBAL
    }
}
