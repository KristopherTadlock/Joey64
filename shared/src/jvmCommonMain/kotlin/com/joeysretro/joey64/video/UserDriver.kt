package com.joeysretro.joey64.video

import com.joeysretro.joey64.Str
import com.joeysretro.joey64.launcher.text.Words
import java.io.File

/**
 * A GPU driver added by the user (queue 5k): a zip in the AdrenoTools format picked with the
 * platform file picker, checked, and copied into the user drivers folder with an info.json.
 * Settings > Video > GPU driver stores one as "user:<key>".
 */
data class UserDriver(
    val key: String,
    val name: String,
    val version: String,
    val author: String,
    val minApi: Int,
    val library: String,
    val from: String,
    val addedAt: Long,
    val md5: String,
    val dir: File,
) {
    val value get() = PREFIX + key
    val lib get() = File(dir, library)
    /** The line under its name: "Mesa 26.0.0 - Android 11 and up". */
    fun line(words: Words) = listOfNotNull(version.ifEmpty { null }, needs(words, minApi)).joinToString(" \u00b7 ")

    companion object {
        const val PREFIX = "user:"

        /** The drivers added, for VideoChoices' list; the shell's UserDrivers.load fills it. */
        @Volatile var listed: List<UserDriver> = emptyList()

        fun needs(words: Words, minApi: Int): String? =
            if (minApi <= 0) null else words.get(Str.driver_check_needs, android(minApi))

        fun android(api: Int): String = when (api) {
            in 0..25 -> "7"; 26 -> "8"; 27 -> "8.1"; 28 -> "9"; 29 -> "10"; 30 -> "11"; 31, 32 -> "12"; 33 -> "13"; 34 -> "14"
            35 -> "15"; 36 -> "16"; else -> "${api - 20}"
        }
    }
}
