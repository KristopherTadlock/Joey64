package com.joeysretro.joey64.achievements

import com.joeysretro.joey64.JLog
import com.joeysretro.joey64.Str
import com.joeysretro.joey64.platform.Online
import com.joeysretro.joey64.platform.OnlineEnv
import java.io.File

/**
 * The unlock sound (item 12 section 2): shared choice/gain/import logic
 * over the SoundPlayer seam (Android's MediaPlayer, Linux's host
 * playEffect with its vendored decoders). The bundled sounds keep their
 * names on both platforms.
 */
object UnlockSound {
    private const val TAG = "UnlockSound"
    const val DIR = "sounds"
    private const val OWN = "unlock-own"
    /** Bigger files aren't taken: an unlock sound is a second or two, and backups carry it. */
    const val MAX_BYTES = 5L * 1024 * 1024
    val VOLUME_STEPS = UNLOCK_VOLUME_STEPS

    fun ownFile(env: OnlineEnv) = File(File(env.files, DIR), OWN)

    /** Plays [choice] at [volume] % (gain (v/100)^2, as Settings › Audio's Volume), stopping the one before. */
    fun play(env: OnlineEnv, choice: UnlockSoundChoice, volume: Int) {
        val bundled = when (choice) {
            UnlockSoundChoice.None -> { stop(); return }
            UnlockSoundChoice.Chime -> "unlock_chime"
            UnlockSoundChoice.Ping -> "unlock_ping"
            UnlockSoundChoice.Coin -> "unlock_coin"
            UnlockSoundChoice.Own -> null
        }
        if (volume <= 0) { stop(); return }
        val gain = (volume / 100f).let { it * it }
        try {
            if (bundled != null) env.sound.play(null, bundled, gain)
            else {
                val f = ownFile(env)
                if (f.isFile) env.sound.play(f, null, gain)
            }
        } catch (e: Exception) {
            JLog.e(TAG, "can't play $choice: $e")
        }
    }

    fun stop() {
        try { Online.env?.sound?.stop() } catch (e: Exception) { JLog.w(TAG, "stop: $e") }
    }

    /**
     * Copies the picked file in as the own sound, when it's small enough and this
     * platform can play it. Null when it went in, else the line to show.
     * Blocking: call it off the main thread. [ref] is a stored reference
     * (Android document URI, Linux path).
     */
    fun importOwn(env: OnlineEnv, ref: String): String? {
        val words = env.words()
        fun line(id: com.joeysretro.joey64.StrId) = words?.get(id) ?: id.toString()
        val target = ownFile(env)
        val part = File(target.parentFile, target.name + ".part")
        try {
            target.parentFile?.mkdirs()
            val input = env.openPicked(ref) ?: return line(Str.ra_sound_cant_open)
            var size = 0L
            input.use { inp ->
                part.outputStream().use { out ->
                    val buf = ByteArray(64 * 1024)
                    while (true) {
                        val n = inp.read(buf)
                        if (n < 0) break
                        size += n
                        if (size > MAX_BYTES) return line(Str.ra_sound_too_big)
                        out.write(buf, 0, n)
                    }
                }
            }
            if (!env.sound.canPlay(part)) return line(Str.ra_sound_cant_play)
            if (!part.renameTo(target)) { target.delete(); if (!part.renameTo(target)) return line(Str.ra_sound_cant_keep) }
            return null
        } catch (e: Exception) {
            JLog.e(TAG, "own sound import failed: $e")
            return line(Str.ra_sound_cant_keep)
        } finally {
            part.delete()
        }
    }
}
