package com.joeysretro.joey64.saves

import com.joeysretro.joey64.Str
import com.joeysretro.joey64.launcher.storage.PlaceKind
import com.joeysretro.joey64.launcher.text.Words

/**
 * Not enough space to save (approved problem screens, scratchpad build_problems2.py / problems2_mock.png, "Approve as
 * drawn" 2026-11-08, screen 5): a state, a screenshot or the game's own save that couldn't be written because the
 * storage is full says why, over the paused game, instead of "wasn't saved · The log has the details".
 */
object NoSpace {
    enum class What { State, Screenshot, GameSave }

    /** Room a write leaves for the file system's own use: under this much free, a failed write counts as a full disk. */
    const val MARGIN = 256L * 1024

    /** True when [need] bytes can't fit in [free] (a failed write on a disk that still has room is some other problem). */
    fun isFull(free: Long?, need: Long) = free != null && free < need + MARGIN

    /** The popup's title. */
    val TITLE = Str.ingame_nospace_title

    /** The popup's text. [slot] names the state ("Slot 3", "Auto"); [own] is the game's own save, which is in [place] always. */
    fun text(words: Words, what: What, slot: String?, place: String, kind: PlaceKind, free: Long, need: Long): String {
        val f = SaveManager.sizeLabel(words, free)
        // "on the SD card" as drawn, "in internal storage", "on SanDisk SD card" for a named one. [place] is the storage's
        // name as placeOf / FolderNames give it, [kind] which storage it is.
        val on = when (kind) {
            PlaceKind.SdCard -> words.get(Str.ingame_nospace_on_the, place)
            PlaceKind.Internal -> words.get(Str.ingame_nospace_in_internal)
            PlaceKind.Named -> words.get(Str.ingame_nospace_on, place)
        }
        val n = SaveManager.sizeLabel(words, need)
        return when (what) {
            What.State -> words.get(Str.ingame_nospace_state, slot ?: words.get(Str.ingame_nospace_the_state), on, f, n)
            What.Screenshot -> words.get(Str.ingame_nospace_screenshot, on, f, n)
            What.GameSave -> words.get(Str.ingame_nospace_game_save, place, f, n)
        }
    }
}
