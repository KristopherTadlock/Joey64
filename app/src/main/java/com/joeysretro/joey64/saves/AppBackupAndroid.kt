package com.joeysretro.joey64.saves

import android.content.Context
import com.joeysretro.joey64.launcher.storage.FileSpace
import com.joeysretro.joey64.platform.AndroidJoeyPlatform
import java.io.InputStream
import java.io.OutputStream

/** Android entry points for the shared [AppBackup] (the settings mirror). */
suspend fun AppBackup.write(context: Context, data: FileSpace, parts: Set<BackupPart>, out: OutputStream,
                            withCheats: Boolean = true, madeAt: Long = System.currentTimeMillis(), onFile: (Int) -> Unit = {}): Int =
    write(AndroidJoeyPlatform(context), data, parts, out, withCheats, madeAt, onFile)

suspend fun AppBackup.restore(context: Context, data: FileSpace, parts: Set<BackupPart>, input: InputStream,
                              onFile: (Int) -> Unit = {}): Int =
    restore(AndroidJoeyPlatform(context), data, parts, input, onFile)
