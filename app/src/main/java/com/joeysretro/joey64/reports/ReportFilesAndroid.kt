package com.joeysretro.joey64.reports
import com.joeysretro.joey64.reports.on
import android.content.Context
import com.joeysretro.joey64.platform.AndroidAppDirs
import java.io.File
/** Android's report-file entry points (item 7). */
fun ReportFiles.dir(context: Context): File = dir(AndroidAppDirs(context))
fun ReportFiles.pending(context: Context): File = pending(AndroidAppDirs(context))
fun ReportFiles.open(context: Context): File = open(AndroidAppDirs(context))
fun ReportFiles.coversSent(context: Context): File = coversSent(AndroidAppDirs(context))
fun ReportFiles.clear(context: Context) {
    // Serialize clearing with library scan writes and acknowledgements.
    synchronized(LibraryRecords) { dir(context).deleteRecursively() }
}
fun LibraryRecords.keep(context: Context, record: org.json.JSONObject) =
    keep(AndroidAppDirs(context), record, ReportPrefs.on(context))
fun ImportRecords.keep(context: Context, record: org.json.JSONObject) =
    keep(AndroidAppDirs(context), record, ReportPrefs.on(context))
fun LibraryRecords.waiting(context: Context) = waiting(AndroidAppDirs(context))
fun LibraryRecords.finish(context: Context, snapshot: LibraryRecords.Pending, code: Int) =
    finish(AndroidAppDirs(context), snapshot, code)
fun ImportRecords.waiting(context: Context) = waiting(AndroidAppDirs(context))
