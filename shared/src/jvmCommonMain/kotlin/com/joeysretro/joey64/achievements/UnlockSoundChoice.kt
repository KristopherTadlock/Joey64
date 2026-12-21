package com.joeysretro.joey64.achievements

import com.joeysretro.joey64.Str
import com.joeysretro.joey64.StrId

/**
 * Settings › RetroAchievements › Unlock sound (approved mockup 2026-11-05, build_rapop.py): None,
 * Joey64's three (made by devtools/make-sounds.py, ours under the app's licence) or the user's own
 * file, which Joey64 copies to `files/sounds/` (a Settings folder, so backups carry it).
 */
enum class UnlockSoundChoice(val label: StrId) {
    None(Str.ra_choice_sound_none), Chime(Str.ra_choice_sound_chime), Ping(Str.ra_choice_sound_ping), Coin(Str.ra_choice_sound_coin), Own(Str.ra_choice_sound_own);

    companion object {
        fun of(name: String?, default: UnlockSoundChoice) = entries.firstOrNull { it.name == name } ?: default
    }
}

/** Unlock sound volume steps, percent (RaSettings reads them; the player is item 12's). */
val UNLOCK_VOLUME_STEPS = (0..100 step 10).toList()
