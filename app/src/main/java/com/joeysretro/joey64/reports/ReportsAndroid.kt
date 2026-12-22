package com.joeysretro.joey64.reports

import android.content.Context
import com.joeysretro.joey64.platform.androidOnlineEnv

/** Android's Context entry points over the shared env-based objects (item 12). */
fun ReportPrefs.on(context: Context): Boolean = on(androidOnlineEnv(context))
fun ReportPrefs.recording(context: Context): Boolean = recording(androidOnlineEnv(context))
fun ReportPrefs.setOnce(context: Context, once: Boolean) = setOnce(androidOnlineEnv(context), once)
fun ReportSender.keepJavaCrash(context: Context, stack: String) =
    keepJavaCrash(androidOnlineEnv(context), stack)
fun StartFailRecords.keep(context: Context, md5: String?, why: String, fileName: String?) =
    keep(androidOnlineEnv(context), md5, why, fileName)
fun DeviceModes.read(context: Context): Map<String, String> = read(androidOnlineEnv(context))
