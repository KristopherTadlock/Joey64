package com.joeysretro.joey64.platform

import android.content.ContentValues
import android.database.Cursor
import android.database.sqlite.SQLiteDatabase
import androidx.core.database.sqlite.transaction

/** SqlSession over an Android SQLiteDatabase, delegating 1:1. */
class AndroidSqlSession(private val db: SQLiteDatabase) : SqlSession {
    override fun query(sql: String, args: List<String>?): RowCursor =
        AndroidRowCursor(db.rawQuery(sql, args?.toTypedArray()))

    override fun exec(sql: String, args: List<Any?>) {
        if (args.isEmpty()) db.execSQL(sql) else db.execSQL(sql, args.toTypedArray())
    }

    override fun execUpdate(sql: String, args: List<Any?>): Int =
        db.compileStatement(sql).use { st ->
            args.forEachIndexed { i, arg ->
                when (arg) {
                    null -> st.bindNull(i + 1)
                    is Long -> st.bindLong(i + 1, arg)
                    is Int -> st.bindLong(i + 1, arg.toLong())
                    is String -> st.bindString(i + 1, arg)
                    else -> error("execUpdate arg $arg")
                }
            }
            st.executeUpdateDelete()
        }

    override fun execStep(sql: String) {
        try {
            db.execSQL(sql)
        } catch (e: android.database.SQLException) {
            val m = e.message.orEmpty()
            if ("duplicate column name" !in m && "already exists" !in m) throw e
        }
    }

    private fun valuesOf(values: RowValues): ContentValues = ContentValues().apply {
        for ((key, value) in values.values()) when (value) {
            null -> putNull(key)
            is String -> put(key, value)
            is Int -> put(key, value)
            is Long -> put(key, value)
            else -> error("value $value for $key")
        }
    }

    override fun insert(table: String, values: RowValues, conflict: Conflict): Long =
        when (conflict) {
            Conflict.Throw -> db.insertOrThrow(table, null, valuesOf(values))
            Conflict.Ignore -> db.insertWithOnConflict(table, null, valuesOf(values), SQLiteDatabase.CONFLICT_IGNORE)
            Conflict.Replace -> db.insertWithOnConflict(table, null, valuesOf(values), SQLiteDatabase.CONFLICT_REPLACE)
        }

    override fun update(table: String, values: RowValues, where: String?, whereArgs: List<String>?): Int =
        db.update(table, valuesOf(values), where, whereArgs?.toTypedArray())

    override fun delete(table: String, where: String?, whereArgs: List<String>?): Int =
        db.delete(table, where, whereArgs?.toTypedArray())

    override fun <T> transaction(block: SqlSession.() -> T): T = db.transaction { this@AndroidSqlSession.block() }
}

internal class AndroidRowCursor(private val cursor: Cursor) : RowCursor {
    override fun moveToFirst(): Boolean = cursor.moveToFirst()
    override fun moveToNext(): Boolean = cursor.moveToNext()
    override fun isNull(column: Int): Boolean = cursor.isNull(column)
    override fun getLong(column: Int): Long = cursor.getLong(column)
    override fun getInt(column: Int): Int = cursor.getInt(column)
    override fun getString(column: Int): String? = cursor.getString(column)
    override fun close() = cursor.close()
}
