package com.joeysretro.joey64

import android.content.Context
import java.io.File
import java.io.IOException

/** Android's fetch of joey64-data's switches.json (the shared [GpuSwitches] parses and applies it; item 12 on Linux). */
object GpuSwitchesAndroid {
    private fun file(ctx: Context) = File(File(ctx.filesDir, "drivers"), "switches.json")

    fun cached(ctx: Context): Map<String, Map<String, String>> = GpuSwitches.cached(ctx.filesDir)

    /** Looks at the file again when the kept one is 15 minutes old (or missing). Network: call off the main thread. */
    fun refresh(ctx: Context) {
        val f = file(ctx)
        if (!DataFeed.due(f)) return
        try {
            val got = DataFeed.get(base(ctx) + PATH, f, 64 * Capped.KB, "switches.json", BuildConfig.VERSION_NAME)
            if (got !is DataFeed.Got.New) return
            val text = String(got.bytes, Charsets.UTF_8)
            org.json.JSONObject(text)
            f.parentFile?.mkdirs()
            val part = File(f.parentFile, f.name + ".part")
            part.writeText(text)
            if (!part.renameTo(f)) { part.delete(); throw IOException("can't keep ${f.name}") }
            DataFeed.keep(f, got)
        } catch (e: DataFeed.NotPublished) {
            // None published: kept empty, looked at again like a kept file.
            f.parentFile?.mkdirs(); f.writeText(""); DataFeed.forget(f)
        } catch (e: Exception) {
            JLog.w(TAG, "GPU switches not read ($e), ${if (f.exists()) "using the kept ones" else "none yet"}")
        }
    }

    /** joey64-data's release branch; debug builds read a stand-in from files/dev_drivers_base, as GpuOrder does. */
    private fun base(ctx: Context): String {
        if (BuildConfig.DEBUG) {
            val dev = try { File(ctx.filesDir, "dev_drivers_base").readText().trim() } catch (e: IOException) { "" }
            if (dev.isNotEmpty()) return dev.trimEnd('/') + "/"
        }
        return com.joeysretro.joey64.staterequest.StateRequests.BASE
    }

    private const val PATH = "drivers/switches.json"
    private const val TAG = "Joey64Drivers"
}
