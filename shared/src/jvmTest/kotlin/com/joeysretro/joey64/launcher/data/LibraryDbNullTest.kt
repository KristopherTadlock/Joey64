package com.joeysretro.joey64.launcher.data

import com.joeysretro.joey64.platform.Conflict
import com.joeysretro.joey64.platform.RowCursor
import com.joeysretro.joey64.platform.RowValues
import com.joeysretro.joey64.platform.SqlExecutor
import com.joeysretro.joey64.platform.SqlSession
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

/**
 * LibraryDb reads nullable columns (reread, box_art kind/cover, header
 * fields) through RowCursor.getString: SQL NULL must come back null, not
 * throw. A fake executor feeds NULL rows the way a fresh scan / a game
 * without box art produces them.
 */
class LibraryDbNullTest {
    private class FakeCursor(private val rows: List<List<Any?>>) : RowCursor {
        private var at = -1
        override fun moveToFirst(): Boolean { at = 0; return rows.isNotEmpty() }
        override fun moveToNext(): Boolean { at++; return at < rows.size }
        override fun isNull(column: Int): Boolean = rows[at][column] == null
        override fun getLong(column: Int): Long = (rows[at][column] as? Number)?.toLong() ?: 0L
        override fun getInt(column: Int): Int = (rows[at][column] as? Number)?.toInt() ?: 0
        override fun getString(column: Int): String? = rows[at][column] as String?
        override fun close() {}
    }

    private class FakeExecutor(private val rows: List<List<Any?>>) : SqlExecutor {
        private val session = object : SqlSession {
            override fun query(sql: String, args: List<String>?): RowCursor = FakeCursor(rows)
            override fun exec(sql: String, args: List<Any?>) {}
            override fun execUpdate(sql: String, args: List<Any?>): Int = 0
            override fun execStep(sql: String) {}
            override fun insert(table: String, values: RowValues, conflict: Conflict): Long = 0
            override fun update(table: String, values: RowValues, where: String?, whereArgs: List<String>?): Int = 0
            override fun delete(table: String, where: String?, whereArgs: List<String>?): Int = 0
            override fun <T> transaction(block: SqlSession.() -> T): T = block()
        }
        override fun readSession(): SqlSession = session
        override fun writeSession(): SqlSession = session
    }

    @Test fun knownFilesWithNullReread() {
        // uri, tree_uri, size, modified, game_id, reread (NULL after a full read)
        val db = LibraryDb(FakeExecutor(listOf(listOf("u", "t", 10L, 20L, 1L, null))))
        val known = db.knownFiles()
        assertEquals(1, known.size)
        assertEquals(false, known[0].headerOnly)
    }

    @Test fun libraryGamesWithoutBoxArtOrHeader() {
        // id, title, md5, a.kind, crc32, played, favourite, header_key,
        // header_id, last_played, play_seconds, added, region, revision,
        // hidden, picked, pack_name — kind/header/pack NULL (LEFT JOIN).
        val row = listOf<Any?>(1L, "Game", "md5", null, "crc", 0, 0, null, null,
            null, 0L, 0L, null, null, null, null, null)
        val db = LibraryDb(FakeExecutor(listOf(row)))
        val games = db.libraryGames()
        assertEquals(1, games.size)
        assertNull(games[0].headerKey)
        assertNull(games[0].packName)
    }
}
