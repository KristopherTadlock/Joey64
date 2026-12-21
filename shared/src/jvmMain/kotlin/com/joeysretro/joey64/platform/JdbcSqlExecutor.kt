package com.joeysretro.joey64.platform

import com.joeysretro.joey64.JLog
import com.joeysretro.joey64.launcher.data.LibrarySchema
import java.io.File
import java.sql.Connection
import java.sql.DriverManager
import java.sql.PreparedStatement
import java.sql.ResultSet
import java.util.concurrent.ArrayBlockingQueue
import java.util.concurrent.locks.ReentrantLock
import kotlin.concurrent.withLock

/** SqlExecutor over sqlite-jdbc (design §5). */
class JdbcSqlExecutor(private val file: File, private val cacheDir: File? = null) : SqlExecutor {
    private val primaryLock = ReentrantLock()
    private val txDepth = ThreadLocal.withInitial { 0 }
    private val primary: Connection
    private val readers = ArrayBlockingQueue<Connection>(3)

    init {
        file.parentFile?.mkdirs()
        // Native lib: unpacked in install lib when shipped, else cache (noexec /tmp guard).
        if (System.getProperty("org.sqlite.lib.path") == null && cacheDir != null) {
            val native = File(cacheDir, "native").apply { mkdirs() }
            System.setProperty("org.sqlite.tmpdir", native.absolutePath)
        }
        try { Class.forName("org.sqlite.JDBC") }
        catch (e: Throwable) { throw IllegalStateException("SQLite JDBC driver unavailable for ${file.absolutePath}: $e", e) }
        primary = open()
        try { migrate() } catch (e: Exception) {
            if ("SHMMAP" in e.message.orEmpty() || "shm" in e.message.orEmpty().lowercase()) {
                JLog.w("LibraryDb", "WAL shared memory failed, reopening DELETE journal: $e")
                execRaw(primary, "PRAGMA journal_mode=DELETE"); migrate()
            } else throw e
        }
        repeat(3) { readers.put(open()) }
    }
    private fun open(): Connection {
        val c = DriverManager.getConnection("jdbc:sqlite:${file.absolutePath}")
        c.autoCommit = true
        execRaw(c, "PRAGMA foreign_keys=ON"); execRaw(c, "PRAGMA journal_mode=WAL"); execRaw(c, "PRAGMA busy_timeout=5000")
        return c
    }
    private fun execRaw(c: Connection, sql: String) { c.createStatement().use { it.execute(sql) } }
    private fun userVersion(c: Connection): Int =
        c.createStatement().use { st -> st.executeQuery("PRAGMA user_version").use { rs -> if (rs.next()) rs.getInt(1) else 0 } }
    private fun migrate() {
        val v = userVersion(primary)
        when {
            v == LibrarySchema.VERSION -> {}
            v > LibrarySchema.VERSION -> JLog.i("LibraryDb", "library database $v kept for this older build (${LibrarySchema.VERSION})")
            else -> {
                primary.autoCommit = false
                try {
                    val s = Session(primary, primaryOwned = true)
                    if (v == 0) LibrarySchema.create(s) else LibrarySchema.upgrade(s, v)
                    execRaw(primary, "PRAGMA user_version=${LibrarySchema.VERSION}")
                    primary.commit()
                } catch (e: Exception) { primary.rollback(); throw e }
                finally { primary.autoCommit = true }
            }
        }
    }
    override fun readSession(): SqlSession = Session(null, primaryOwned = false)
    override fun writeSession(): SqlSession = Session(primary, primaryOwned = true)

    private inner class Session(private val fixed: Connection?, private val primaryOwned: Boolean) : SqlSession {
        private fun <T> withConn(write: Boolean, block: (Connection) -> T): T {
            if (txDepth.get() > 0) return block(primary) // inside transaction: see own writes
            if (write || primaryOwned) return primaryLock.withLock { block(primary) }
            val c = readers.take()
            try { return block(c) } finally { readers.put(c) }
        }
        override fun query(sql: String, args: List<String>?): RowCursor {
            if (txDepth.get() > 0) return cursorOn(primary, sql, args, null)
            if (primaryOwned) { primaryLock.lock(); try { return cursorOn(primary, sql, args) { primaryLock.unlock() } }
                catch (e: Exception) { primaryLock.unlock(); throw e } }
            val c = readers.take()
            try { return cursorOn(c, sql, args) { readers.put(c) } }
            catch (e: Exception) { readers.put(c); throw e }
        }
        private fun cursorOn(c: Connection, sql: String, args: List<String>?, release: (() -> Unit)?): RowCursor {
            val st = c.prepareStatement(sql)
            args?.forEachIndexed { i, a -> st.setString(i + 1, a) }
            val rs = st.executeQuery()
            return JdbcRowCursor(rs, st, release)
        }
        private fun bind(st: PreparedStatement, args: List<Any?>) {
            args.forEachIndexed { i, a -> when (a) {
                null -> st.setObject(i + 1, null); is Long -> st.setLong(i + 1, a)
                is Int -> st.setLong(i + 1, a.toLong()); is String -> st.setString(i + 1, a)
                else -> error("arg $a") } }
        }
        override fun exec(sql: String, args: List<Any?>) = withConn(true) { c ->
            if (args.isEmpty()) execRaw(c, sql) else c.prepareStatement(sql).use { bind(it, args); it.execute() }; Unit }
        override fun execUpdate(sql: String, args: List<Any?>): Int = withConn(true) { c ->
            c.prepareStatement(sql).use { bind(it, args); it.executeUpdate() } }
        override fun execStep(sql: String) {
            try { exec(sql) } catch (e: Exception) {
                val m = e.message.orEmpty()
                if ("duplicate column name" !in m && "already exists" !in m) throw e
            }
        }
        override fun insert(table: String, values: RowValues, conflict: Conflict): Long = withConn(true) { c ->
            val pairs = values.values()
            val verb = when (conflict) { Conflict.Throw -> "INSERT"; Conflict.Ignore -> "INSERT OR IGNORE"; Conflict.Replace -> "INSERT OR REPLACE" }
            val sql = "$verb INTO $table (${pairs.joinToString(",") { it.first }}) VALUES (${pairs.joinToString(",") { "?" }})"
            val changed = c.prepareStatement(sql).use { st -> bind(st, pairs.map { it.second }); st.executeUpdate() }
            if (conflict == Conflict.Ignore && changed == 0) -1L
            else c.createStatement().use { st -> st.executeQuery("SELECT last_insert_rowid()").use { rs -> rs.next(); rs.getLong(1) } }
        }
        override fun update(table: String, values: RowValues, where: String?, whereArgs: List<String>?): Int = withConn(true) { c ->
            val pairs = values.values()
            val sql = "UPDATE $table SET ${pairs.joinToString(",") { "${it.first}=?" }}" + (where?.let { " WHERE $it" } ?: "")
            c.prepareStatement(sql).use { st ->
                bind(st, pairs.map { it.second })
                whereArgs?.forEachIndexed { i, a -> st.setString(pairs.size + i + 1, a) }
                st.executeUpdate()
            }
        }
        override fun delete(table: String, where: String?, whereArgs: List<String>?): Int = withConn(true) { c ->
            val sql = "DELETE FROM $table" + (where?.let { " WHERE $it" } ?: "")
            c.prepareStatement(sql).use { st ->
                whereArgs?.forEachIndexed { i, a -> st.setString(i + 1, a) }; st.executeUpdate() }
        }
        override fun <T> transaction(block: SqlSession.() -> T): T {
            if (txDepth.get() > 0) return block()
            primaryLock.lock()
            try {
                primary.autoCommit = false; txDepth.set(1)
                try { val r = block(); primary.commit(); return r }
                catch (e: Throwable) { primary.rollback(); throw e }
                finally { txDepth.set(0); primary.autoCommit = true }
            } finally { primaryLock.unlock() }
        }
    }
    private class JdbcRowCursor(private val rs: ResultSet, private val st: PreparedStatement,
                                private val release: (() -> Unit)?) : RowCursor {
        private var row = -1; private var closed = false
        override fun moveToFirst(): Boolean {
            // Forward-only JDBC: first call advances to row 0; later calls only
            // answer true while still on it (callers moveToFirst once, as Android).
            if (row < 0) { val ok = rs.next(); row = if (ok) 0 else Int.MAX_VALUE; return ok }
            return row == 0
        }
        override fun moveToNext(): Boolean { val ok = rs.next(); if (ok) row++; return ok }
        override fun isNull(column: Int) = rs.getObject(column + 1) == null
        override fun getLong(column: Int) = rs.getLong(column + 1)
        override fun getInt(column: Int) = rs.getInt(column + 1)
        override fun getString(column: Int): String? = rs.getString(column + 1)
        override fun close() { if (!closed) { closed = true; runCatching { rs.close() }; runCatching { st.close() }; release?.invoke() } }
    }
}
