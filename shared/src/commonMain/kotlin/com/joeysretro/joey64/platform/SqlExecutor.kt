package com.joeysretro.joey64.platform

/**
 * The library database's tiny executor (design seam 4): the same schema and
 * SQL on every platform, SQLiteOpenHelper on Android and JDBC on Linux.
 * The session mirrors the Android helpers the code was written against, so
 * each call keeps its exact meaning: query args are strings (SQLite
 * affinity does the rest), insert/update/delete take column/value pairs
 * (String, Int, Long or null only), and read/write preserve the
 * readable-vs-writable distinction. Sessions are reentrant: a query inside
 * a cursor loop or inside a transaction joins the same database, and no
 * locking is added (WAL reads while a scan writes). Nothing closes it.
 */
enum class Conflict { Throw, Ignore, Replace }

interface RowCursor : AutoCloseable {
    fun moveToFirst(): Boolean
    fun moveToNext(): Boolean
    fun isNull(column: Int): Boolean
    /** 0 on SQL NULL, as Android's Cursor. */
    fun getLong(column: Int): Long
    /** 0 on SQL NULL, as Android's Cursor. */
    fun getInt(column: Int): Int
    /** The text; SQL NULL comes back null despite the type, as Android's Cursor does. Guard with isNull. */
    fun getString(column: Int): String
}

interface SqlSession {
    fun query(sql: String, args: List<String>? = null): RowCursor
    fun exec(sql: String, args: List<Any?> = emptyList())
    /** An UPDATE whose changed-row count matters (compileStatement on Android). */
    fun execUpdate(sql: String, args: List<Any?> = emptyList()): Int
    /** One migration step: already-there DDL ("duplicate column name", "already exists") is passed over. */
    fun execStep(sql: String)
    /** The new row id, or -1 when [conflict] is Ignore and the row was already there. */
    fun insert(table: String, values: RowValues, conflict: Conflict): Long
    fun update(table: String, values: RowValues, where: String?, whereArgs: List<String>?): Int
    fun delete(table: String, where: String?, whereArgs: List<String>?): Int
    fun <T> transaction(block: SqlSession.() -> T): T
}

interface SqlExecutor {
    fun readSession(): SqlSession
    fun writeSession(): SqlSession
}

/** Column values being built for an insert/update, in the order they were put. */
class RowValues {
    private val pairs = mutableListOf<Pair<String, Any?>>()
    fun put(key: String, value: String?) { pairs += key to value }
    fun put(key: String, value: Int) { pairs += key to value }
    fun put(key: String, value: Long?) { pairs += key to value }
    fun putNull(key: String) { pairs += key to null }
    fun values(): List<Pair<String, Any?>> = pairs.toList()
}
