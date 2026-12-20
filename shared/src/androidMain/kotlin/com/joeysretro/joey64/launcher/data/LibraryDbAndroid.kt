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

    override fun onCreate(db: SQLiteDatabase) {
        for (sql in LibrarySchema.V1 + LibrarySchema.V2 + LibrarySchema.V3 + LibrarySchema.V4 + LibrarySchema.V5 + LibrarySchema.V6 + LibrarySchema.V7 + LibrarySchema.V8 + LibrarySchema.V9) db.execSQL(sql)
    }

    override fun onUpgrade(db: SQLiteDatabase, oldVersion: Int, newVersion: Int) {
        // Version 1 is the first. Each later version adds a step here; nothing is ever dropped
        // and rebuilt, since play time and collections can't be scanned back.
        val session = AndroidSqlSession(db)
        if (oldVersion < 2) for (sql in LibrarySchema.V2) session.execStep(sql)
        if (oldVersion < 3) {
            for (sql in LibrarySchema.V3) session.execStep(sql)
            // Read every file again (a size no file has), so the new columns fill in. Games, play
            // time and covers stay: they're keyed by MD5.
            db.execSQL("UPDATE files SET size = -1")
        }
        if (oldVersion < 4) {
            for (sql in LibrarySchema.V4) session.execStep(sql)
            db.execSQL("UPDATE files SET size = -1")
        }
        if (oldVersion < 5) for (sql in LibrarySchema.V5) session.execStep(sql)
        if (oldVersion < 6) for (sql in LibrarySchema.V6) session.execStep(sql)
        if (oldVersion < 7) for (sql in LibrarySchema.V7) session.execStep(sql)
        if (oldVersion < 8) {
            for (sql in LibrarySchema.V8) session.execStep(sql)
            db.execSQL("UPDATE files SET size = -1")
        }
        if (oldVersion < 9) for (sql in LibrarySchema.V9) session.execStep(sql)
        if (oldVersion < 10) db.execSQL(LibrarySchema.REREAD_NOT_ROMS)
        // A later version that adds a header column: its SQL, then db.execSQL(LibrarySchema.REREAD_HEADER).
        // Every step goes through execStep and only adds, so a database a downgrade left can be upgraded again.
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
