package com.joeysretro.joey64

import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.io.FileOutputStream

/**
 * Joey64's recently played games for a frontend's Recently Played:
 * `recent.json` in the app files folder (Android:
 * `Android/data/com.joeysretro.joey64/files/recent.json` for JoeyOS;
 * Linux: item 4's app files folder), a JSON array, newest first, one
 * entry per game, at most [MAX]:
 * `{"title", "file", "uri", "path", "saveName", "lastPlayed"}`.
 * Written whole (`.part`, then renamed), when a game starts (from the
 * library or a frontend) and again when it's quit. Dev starts aren't
 * listed. Item 14 section 8 moved this to shared code unchanged;
 * Android's document-URI path helpers stay in :app.
 */
object RecentlyPlayed {
    const val FILE = "recent.json"
    const val MAX = 50

    data class Entry(
        /** The library's title, else the file name without extension. */
        val title: String,
        /** The ROM's name as it was handed over (the archive's, for a zip or 7z). */
        val file: String,
        /** The URI Joey64 was started with (the archive's, when the launcher unpacked one). */
        val uri: String,
        /** The real file path when it can be worked out from [uri], else "". */
        val path: String,
        val saveName: String,
        val lastPlayed: Long,
    )

    /** [entry] on top of [existing] (the file's text, or null), the game's older entry dropped, at most [MAX]. */
    fun merge(existing: String?, entry: Entry): String {
        val old = try { if (existing.isNullOrBlank()) JSONArray() else JSONArray(existing) } catch (e: Exception) { JSONArray() }
        val out = JSONArray()
        out.put(JSONObject().apply {
            put("title", entry.title)
            put("file", entry.file)
            put("uri", entry.uri)
            if (entry.path.isNotEmpty()) put("path", entry.path)
            put("saveName", entry.saveName)
            put("lastPlayed", entry.lastPlayed)
        })
        for (i in 0 until old.length()) {
            if (out.length() >= MAX) break
            val o = old.optJSONObject(i) ?: continue
            if (o.optString("saveName") == entry.saveName) continue
            out.put(o)
        }
        return out.toString()
    }

    /** A Linux frontend start's entry: `file://` URI and the absolute path. */
    fun entryForFile(path: File, title: String? = null, at: Long = System.currentTimeMillis()): Entry {
        val abs = path.absoluteFile
        val saveName = abs.name.substringBeforeLast('.', abs.name)
        return Entry(
            title = title ?: saveName,
            file = abs.name,
            uri = fileUri(abs),
            path = abs.path,
            saveName = saveName,
            lastPlayed = at,
        )
    }

    /** `file://` plus the absolute path, percent-encoding what a URI cannot hold raw. */
    fun fileUri(path: File): String = buildString {
        append("file://")
        for (b in path.absolutePath.toByteArray(Charsets.UTF_8)) {
            val c = b.toInt().toChar()
            if (c.isLetterOrDigit() || c in "/-._~!$&'()*+,;=:@") append(c)
            else append("%%%02X".format(b.toInt() and 0xff))
        }
    }

    /**
     * Puts [entry] at the top of [dir]/recent.json. Blocks (file I/O):
     * call it off the main thread. False when the write failed.
     */
    fun record(dir: File, entry: Entry): Boolean {
        val file = File(dir, FILE)
        val part = File(dir, "$FILE.part")
        return try {
            dir.mkdirs()
            val text = merge(if (file.isFile) file.readText() else null, entry)
            FileOutputStream(part).use { out ->
                out.write(text.toByteArray(Charsets.UTF_8))
                out.channel.force(true)
            }
            if (!part.renameTo(file)) {
                file.delete()
                if (!part.renameTo(file)) throw java.io.IOException("can't rename ${part.name}")
            }
            true
        } catch (e: Exception) {
            JLog.e(TAG, "recently played: can't write $file: $e")
            false
        }
    }

    private const val TAG = "Joey64Recent"
}
