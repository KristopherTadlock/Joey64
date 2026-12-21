package com.joeysretro.joey64.launcher.data

import android.content.Context
import android.database.sqlite.SQLiteDatabase
import android.database.sqlite.SQLiteOpenHelper
import com.joeysretro.joey64.JLog
import com.joeysretro.joey64.platform.AndroidSqlSession
import com.joeysretro.joey64.platform.SqlExecutor
import com.joeysretro.joey64.platform.SqlSession

/**
 * The Android side of the library database: SQLiteOpenHelper owns opening,
 * creating and upgrading (its transaction and user_version stamping in both
 * directions included); LibraryDb's logic runs over the executor.
 */
private class LibraryDbHelper(context: Context) :
    SQLiteOpenHelper(context, LibraryDb.NAME, null, LibrarySchema.VERSION), SqlExecutor {

    override fun readSession(): SqlSession = AndroidSqlSession(readableDatabase)
    override fun writeSession(): SqlSession = AndroidSqlSession(writableDatabase)

    override fun onConfigure(db: SQLiteDatabase) {
        db.setForeignKeyConstraintsEnabled(true)
        db.enableWriteAheadLogging()
    }

    override fun onCreate(db: SQLiteDatabase) { LibrarySchema.create(AndroidSqlSession(db)) }

    override fun onUpgrade(db: SQLiteDatabase, oldVersion: Int, newVersion: Int) {
        LibrarySchema.upgrade(AndroidSqlSession(db), oldVersion)
    }

    /**
     * A build older than the database (a tester going back a version): keep it. The newer versions only added nullable
     * columns, tables and indexes the older code doesn't read, and play time and collections can't be scanned back;
     * SQLiteOpenHelper's default threw and the launcher couldn't open the library (0.2.11 audit low). Updating again
     * runs the newer steps once more through execStep.
     */
    override fun onDowngrade(db: SQLiteDatabase, oldVersion: Int, newVersion: Int) {
        JLog.i("LibraryDb", "library database $oldVersion kept for this older build ($newVersion)")
    }
}

@Volatile
private var libraryDbInstance: LibraryDb? = null

/** The one library database per process. */
fun LibraryDb.Companion.get(context: Context): LibraryDb =
    libraryDbInstance ?: synchronized(LibraryDb::class.java) {
        libraryDbInstance ?: LibraryDb(LibraryDbHelper(context.applicationContext)).also { libraryDbInstance = it }
    }
