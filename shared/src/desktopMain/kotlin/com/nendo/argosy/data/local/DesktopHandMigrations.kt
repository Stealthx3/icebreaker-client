package com.nendo.argosy.data.local

import androidx.room.migration.Migration
import androidx.sqlite.SQLiteConnection
import androidx.sqlite.execSQL
import com.nendo.argosy.data.local.entity.MusicDownloadEntity

/**
 * Upstream migrations that hold logic besides SQL, ported by hand for the bundled driver;
 * scripts/desktop/gen_desktop_migrations.py lists them in HAND_PORTED and slots them into
 * [DesktopMigrations.ALL].
 */
object DesktopHandMigrations {
    val MIGRATION_231_232 = object : Migration(231, 232) {
        override fun migrate(connection: SQLiteConnection) {
            connection.execSQL(
                "CREATE TABLE IF NOT EXISTS `music_game_contexts` (" +
                    "`id` INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL, `ownerKey` INTEGER NOT NULL, " +
                    "`gameId` INTEGER NOT NULL, `sessionStartTime` INTEGER NOT NULL, `gameKey` TEXT NOT NULL, " +
                    "`rommId` INTEGER, `igdbId` INTEGER, `platformSlug` TEXT NOT NULL, `gameTitle` TEXT NOT NULL, " +
                    "`emulatorPackage` TEXT NOT NULL, `isBuiltIn` INTEGER NOT NULL)"
            )
            connection.execSQL(
                "CREATE UNIQUE INDEX IF NOT EXISTS `index_music_game_contexts_ownerKey_gameId_sessionStartTime` " +
                    "ON `music_game_contexts` (`ownerKey`, `gameId`, `sessionStartTime`)"
            )
            connection.execSQL(
                "CREATE TABLE IF NOT EXISTS `music_game_context_tags` (" +
                    "`contextId` INTEGER NOT NULL, `kind` TEXT NOT NULL, `tagKey` TEXT NOT NULL, " +
                    "`ownerKey` INTEGER NOT NULL, `label` TEXT NOT NULL, " +
                    "PRIMARY KEY(`contextId`, `kind`, `tagKey`), " +
                    "FOREIGN KEY(`contextId`) REFERENCES `music_game_contexts`(`id`) " +
                    "ON UPDATE NO ACTION ON DELETE CASCADE )"
            )
            connection.execSQL(
                "CREATE INDEX IF NOT EXISTS `index_music_game_context_tags_ownerKey_kind_tagKey` " +
                    "ON `music_game_context_tags` (`ownerKey`, `kind`, `tagKey`)"
            )
            connection.execSQL(
                "CREATE TABLE IF NOT EXISTS `music_listens` (" +
                    "`id` INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL, `ownerKey` INTEGER NOT NULL, " +
                    "`startedAt` INTEGER NOT NULL, `endedAt` INTEGER NOT NULL, `localDay` INTEGER NOT NULL, " +
                    "`listenedMs` INTEGER NOT NULL, `endPositionMs` INTEGER NOT NULL, `durationMs` INTEGER NOT NULL, " +
                    "`counted` INTEGER NOT NULL, `endReason` TEXT, `source` TEXT NOT NULL, " +
                    "`sourceAccountKey` TEXT NOT NULL, `sourceTrackId` TEXT NOT NULL, `trackKey` TEXT NOT NULL, " +
                    "`recordingKey` TEXT, `albumKey` TEXT, `selectionId` TEXT, `romId` INTEGER, `romFileId` INTEGER, " +
                    "`isrc` TEXT, `title` TEXT NOT NULL, `artistCredit` TEXT, `albumTitle` TEXT, " +
                    "`trackGameTitle` TEXT, `contextId` INTEGER, `scrobbleState` TEXT NOT NULL, `scrobbledAt` INTEGER, " +
                    "FOREIGN KEY(`contextId`) REFERENCES `music_game_contexts`(`id`) " +
                    "ON UPDATE NO ACTION ON DELETE SET NULL )"
            )
            listOf(
                "ownerKey_startedAt" to "`ownerKey`, `startedAt`",
                "ownerKey_trackKey" to "`ownerKey`, `trackKey`",
                "ownerKey_albumKey" to "`ownerKey`, `albumKey`",
                "ownerKey_localDay" to "`ownerKey`, `localDay`",
                "ownerKey_scrobbleState" to "`ownerKey`, `scrobbleState`",
                "contextId" to "`contextId`"
            ).forEach { (suffix, columns) ->
                connection.execSQL("CREATE INDEX IF NOT EXISTS `index_music_listens_$suffix` ON `music_listens` ($columns)")
            }
            connection.execSQL(
                "CREATE TABLE IF NOT EXISTS `music_listen_artists` (" +
                    "`listenId` INTEGER NOT NULL, `position` INTEGER NOT NULL, `ownerKey` INTEGER NOT NULL, " +
                    "`artistKey` TEXT NOT NULL, `name` TEXT NOT NULL, " +
                    "PRIMARY KEY(`listenId`, `position`), " +
                    "FOREIGN KEY(`listenId`) REFERENCES `music_listens`(`id`) " +
                    "ON UPDATE NO ACTION ON DELETE CASCADE )"
            )
            connection.execSQL(
                "CREATE INDEX IF NOT EXISTS `index_music_listen_artists_ownerKey_artistKey` " +
                    "ON `music_listen_artists` (`ownerKey`, `artistKey`)"
            )
        }
    }

    val MIGRATION_233_234 = object : Migration(233, 234) {
        override fun migrate(connection: SQLiteConnection) {
            connection.execSQL("ALTER TABLE `game_art` ADD COLUMN `changeSeq` INTEGER NOT NULL DEFAULT 0")
            connection.execSQL("CREATE INDEX IF NOT EXISTS `index_game_art_changeSeq` ON `game_art` (`changeSeq`)")
            DesktopChangeStamps.create(connection, DesktopChangeStamps.gameArtStatements)
            connection.execSQL("ALTER TABLE `games` ADD COLUMN `changeSeq` INTEGER NOT NULL DEFAULT 0")
            connection.execSQL("CREATE INDEX IF NOT EXISTS `index_games_changeSeq` ON `games` (`changeSeq`)")
            DesktopChangeStamps.create(connection, DesktopChangeStamps.gameStatements)
        }
    }

    val MIGRATION_234_235 = object : Migration(234, 235) {
        private val romm = "romm"
        private val carried = "`trackKey`, `source`, `trackId`, `title`, `artist`, `album`, " +
            "`albumId`, `trackNumber`, `durationSec`, `year`, `genre`, `artCacheKey`, `artLocalPath`, " +
            "`filePath`, `status`, `sizeBytes`, `downloadedAt`"

        override fun migrate(connection: SQLiteConnection) {
            val active = connection.prepare(
                "SELECT `rommUserId`, `baseUrl` FROM `romm_accounts` WHERE `isActive` = 1 LIMIT 1"
            ).use { statement ->
                if (statement.step()) statement.getLong(0) to (if (statement.isNull(1)) null else statement.getText(1)) else null
            }
            val ownerKey = active?.first ?: 0L
            val rommServerKey = MusicDownloadEntity.serverKeyOf(romm, active?.second)
                ?: MusicDownloadEntity.UNSCOPED_SERVER_KEY

            connection.execSQL(
                "CREATE TABLE IF NOT EXISTS `music_downloads_new` (" +
                    "`trackKey` TEXT NOT NULL, `serverKey` TEXT NOT NULL, `ownerKey` INTEGER NOT NULL, " +
                    "`source` TEXT NOT NULL, `trackId` TEXT NOT NULL, " +
                    "`title` TEXT NOT NULL, `artist` TEXT, `album` TEXT, `albumId` TEXT, " +
                    "`trackNumber` INTEGER, `durationSec` INTEGER, `year` INTEGER, `genre` TEXT, " +
                    "`artCacheKey` TEXT, `artLocalPath` TEXT, `filePath` TEXT, `status` TEXT NOT NULL, " +
                    "`sizeBytes` INTEGER, `downloadedAt` INTEGER, PRIMARY KEY(`serverKey`, `trackKey`))"
            )
            connection.prepare(
                "INSERT INTO `music_downloads_new` ($carried, `serverKey`, `ownerKey`) " +
                    "SELECT $carried, " +
                    "CASE WHEN `source` = '$romm' THEN ? ELSE '${MusicDownloadEntity.UNSCOPED_SERVER_KEY}' END, ? " +
                    "FROM `music_downloads`"
            ).use { statement ->
                statement.bindText(1, rommServerKey)
                statement.bindLong(2, ownerKey)
                statement.step()
            }
            connection.execSQL("DROP TABLE `music_downloads`")
            connection.execSQL("ALTER TABLE `music_downloads_new` RENAME TO `music_downloads`")
            connection.execSQL(
                "CREATE INDEX IF NOT EXISTS `index_music_downloads_source_albumId` " +
                    "ON `music_downloads` (`source`, `albumId`)"
            )
            connection.execSQL(
                "CREATE INDEX IF NOT EXISTS `index_music_downloads_ownerKey` ON `music_downloads` (`ownerKey`)"
            )
        }
    }
}
