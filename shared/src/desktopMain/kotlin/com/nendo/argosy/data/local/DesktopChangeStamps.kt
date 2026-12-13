package com.nendo.argosy.data.local

import androidx.room.RoomDatabase
import androidx.sqlite.SQLiteConnection
import androidx.sqlite.execSQL

/**
 * The desktop counterpart of upstream's `ChangeStampTriggers`, `GameChangeTriggers`,
 * `GameArtChangeTriggers` and `GameIdHighWaterMark` (Android `app` module), on the bundled driver's
 * [SQLiteConnection]. The statements match upstream's text exactly.
 */
object DesktopChangeStamps {
    private const val GAMES_MAX = "(SELECT IFNULL(MAX(`changeSeq`), 0) FROM `games`)"
    private const val ART_MAX = "(SELECT IFNULL(MAX(`changeSeq`), 0) FROM `game_art`)"
    private const val ART_PAST_OLD = "(MAX(OLD.`changeSeq`, $ART_MAX) + 1)"

    val gameArtStatements: Map<String, String> = linkedMapOf(
        "game_art_change_seq_insert" to "CREATE TRIGGER IF NOT EXISTS `game_art_change_seq_insert` AFTER INSERT ON `game_art` " +
            "BEGIN UPDATE `game_art` SET `changeSeq` = ($ART_MAX + 1) " +
            "WHERE `gameId` = NEW.`gameId` AND `slot` = NEW.`slot`; END",
        "game_art_change_seq_update" to "CREATE TRIGGER IF NOT EXISTS `game_art_change_seq_update` AFTER UPDATE ON `game_art` " +
            "WHEN NEW.`changeSeq` <= OLD.`changeSeq` " +
            "BEGIN UPDATE `game_art` SET `changeSeq` = $ART_PAST_OLD " +
            "WHERE `gameId` = NEW.`gameId` AND `slot` = NEW.`slot`; END",
        "game_art_change_seq_delete" to "CREATE TRIGGER IF NOT EXISTS `game_art_change_seq_delete` AFTER DELETE ON `game_art` " +
            "BEGIN UPDATE `game_art` SET `changeSeq` = $ART_PAST_OLD " +
            "WHERE `gameId` = OLD.`gameId`; " +
            "UPDATE `game_art` SET `changeSeq` = $ART_PAST_OLD " +
            "WHERE `rowid` = (SELECT `rowid` FROM `game_art` ORDER BY `changeSeq` DESC LIMIT 1); END"
    )

    val gameStatements: Map<String, String> = linkedMapOf(
        "games_change_seq_insert" to "CREATE TRIGGER IF NOT EXISTS `games_change_seq_insert` AFTER INSERT ON `games` " +
            "BEGIN UPDATE `games` SET `changeSeq` = ($GAMES_MAX + 1) " +
            "WHERE `id` = NEW.`id`; END",
        "games_change_seq_update" to "CREATE TRIGGER IF NOT EXISTS `games_change_seq_update` AFTER UPDATE ON `games` " +
            "WHEN NEW.`changeSeq` <= OLD.`changeSeq` " +
            "BEGIN UPDATE `games` SET `changeSeq` = MAX(OLD.`changeSeq`, $GAMES_MAX) + 1 " +
            "WHERE `id` = NEW.`id`; END",
        "games_change_seq_delete" to "CREATE TRIGGER IF NOT EXISTS `games_change_seq_delete` AFTER DELETE ON `games` " +
            "BEGIN UPDATE `games` SET `changeSeq` = MAX(OLD.`changeSeq`, $GAMES_MAX) + 1 " +
            "WHERE `id` = (SELECT `id` FROM `games` ORDER BY `changeSeq` DESC LIMIT 1); END"
    )

    val expected: Map<String, String> get() = gameArtStatements + gameStatements

    val referencingTables: List<String> = listOf(
        "save_cache", "state_cache", "play_sessions", "home_tiles", "save_sync",
        "save_channels", "pending_sync_queue", "save_ownership", "state_ownership"
    )

    private val ifNotExists = Regex("IF\\s+NOT\\s+EXISTS\\s+", RegexOption.IGNORE_CASE)
    private val whitespace = Regex("\\s+")

    fun normalise(sql: String): String = sql.replace(ifNotExists, "").replace(whitespace, " ").trim()

    fun staleTriggers(expected: Map<String, String>, stored: Map<String, String>): List<String> =
        expected.filter { (name, statement) -> stored[name]?.let(::normalise) != normalise(statement) }.keys.toList()

    fun create(connection: SQLiteConnection, statements: Map<String, String>) {
        statements.keys.forEach { connection.execSQL("DROP TRIGGER IF EXISTS `$it`") }
        statements.values.forEach(connection::execSQL)
    }

    fun recreateStale(connection: SQLiteConnection) {
        val stored = buildMap {
            connection.prepare("SELECT name, sql FROM sqlite_master WHERE type = 'trigger'").use { statement ->
                while (statement.step()) {
                    if (!statement.isNull(0) && !statement.isNull(1)) put(statement.getText(0), statement.getText(1))
                }
            }
        }
        val all = expected
        staleTriggers(all, stored).forEach { name ->
            connection.execSQL("DROP TRIGGER IF EXISTS `$name`")
            connection.execSQL(all.getValue(name))
        }
    }

    fun raiseStatements(): List<String> = listOf(
        "INSERT INTO sqlite_sequence (name, seq) SELECT 'games', 0 " +
            "WHERE NOT EXISTS (SELECT 1 FROM sqlite_sequence WHERE name = 'games')",
        "UPDATE sqlite_sequence SET seq = MAX(seq, " +
            referencingTables.joinToString(", ", prefix = "MAX(0, ", postfix = ")") { "COALESCE((SELECT MAX(gameId) FROM $it), 0)" } +
            ") WHERE name = 'games'"
    )

    val callback: RoomDatabase.Callback = object : RoomDatabase.Callback() {
        override fun onCreate(connection: SQLiteConnection) {
            create(connection, expected)
        }

        override fun onOpen(connection: SQLiteConnection) {
            recreateStale(connection)
            raiseStatements().forEach(connection::execSQL)
        }
    }
}
