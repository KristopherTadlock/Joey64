package com.joeysretro.joey64.launcher.ingame

import java.io.File

/**
 * A pop-up over the running game (plan, Phase 3: the pop-up system; Phase 7: achievements): the
 * approved toast's shape at Settings › Pop-up place, with nothing to press. [key] names what it's
 * about: a newer pop-up with the same key takes the place of the one showing or waiting (pressing
 * the slot hotkey five times shows the last slot, not five pop-ups in a row).
 *
 * [label] may mark a part in the accent colour with asterisks ("Achievement unlocked · *10 points*").
 * Achievement pop-ups carry their [badge] picture (approved toast.html / toast2.html): an unlock has
 * a 40 dp badge and three lines, plus [extra] when it was earned offline; [compact] ones (progress,
 * challenge failed) a 30 dp badge and two lines; [framed] ones (Beaten, Mastered) a yellow border.
 * [stayMs] overrides how long it stays (the short ones), else Settings › Pop-ups stay for;
 * [PopupQueue.UNTIL_HIDDEN] stays until it's hidden (Paused), letting newer ones show over it meanwhile.
 * [bar] (0 to 1) draws a bar under the lines (the volume).
 * [chip]: the small chip (fast-forward, rewind, slow motion; approved ffchip mockup A 2026-11-14), [name] only,
 * in orange with [warn].
 */
data class InGamePopup(
    val key: String,
    val kind: Kind,
    val label: String,
    val name: String,
    val line: String,
    val badge: File? = null,
    val compact: Boolean = false,
    val framed: Boolean = false,
    val extra: String? = null,
    val stayMs: Long? = null,
    val bar: Float? = null,
    val chip: Boolean = false,
    val warn: Boolean = false,
    /** It answers a press with nothing done (Nothing to undo, No turbo buttons): shown with its On screen switch off. */
    val answer: Boolean = false,
    /** Mute: the sound is now off (its icon), not read from the shown text, which a translation changes. */
    val off: Boolean = false,
) {
    enum class Kind { Saved, Loaded, Slot, Screenshot, Reset, Problem, Account, Achievement, Progress, ChallengeFailed, Game, Stats,
        /** The hotkeys' (approved hotkeys mockup 2026-11-07). */
        Volume, Mute, Resolution, Paused, NoAchievements,
        /** Approved Slow motion and Rewind mockup (2026-11-08). */
        SlowMotion, Rewind,
        /** Fast forward while it's on, as Slow motion (2026-11-11). */
        FastForward,
        /** Controls extras' Tap to hold: a button held by a tap (approved mockup 2026-11-08). */
        Held,
        /** Offline unlocks: RAOfflineProxy picked and not running (approved mockup 2026-11-08). */
        AchievementsOff,
        /** The Turbo hotkey and Undo load / save state (approved mockups 2026-11-08). */
        Turbo, TurboOff, Undo,
        /** Next shader and Shader on/off (approved Picture mockup 2026-11-08). */
        Shader,
        /** A RetroArch overlay's word at game start: "No overlay for this game" (approved mockup 2026-11-08). */
        Sides,
        /** Netplay (approved mockup 2026-11-10): waiting for a slow player (screen 3), a hotkey that waits until you leave (screen 6). */
        NetWait, NetBlocked,
        /** Play's popup set Continue on Play (approved E4 2026-11-11, screens 5-6). */
        PlayNote,
        /** The first game on a device with no sticks (approved stickless mockup 2026-11-13, screen 7). */
        NoSticks,
        /** The Swap D-pad hotkey (2026-11-13). */
        DPadSwap,
        /** Auto's driver trial found one that draws (approved gputry mockup 2026-11-15, screen 3a). */
        GpuOk,
        /** A driver picked in Settings that didn't work here: Auto's pick runs (approved drvnote mockup 2026-11-15). */
        GpuNote,
        /** Auto tries a faster driver (approved drvspeed mockup 2026-11-15, screens 1, 4). */
        GpuFaster,
        /** Texture packs (approved mockup 2026-11-15, screen 5): the pack a game starts with, and its folder that can't be reached (orange). */
        TexPack, TexPackNote,
        /** RetroAchievements Hardcore (approved part B mockup 2026-11-16): what it keeps off (gold), and Hardcore off for this play (grey). */
        Hardcore, HardcoreOff,
        /** Leaderboards (approved 2026-11-04, toast2.html): started (flag), the result (trophy). */
        Leaderboard, LeaderboardResult,
        /** The tried driver wasn't faster, or didn't start: back to the one in use (screen 2b). */
        GpuBack,
        /** A controller seen before connected (approved newpad3 mockup 2026-11-17, screen 7): its player, or not playing. */
        PadConnected,
        /** Hey You, Pikachu! without the microphone permission (approved vrudl mockup 2026-12-01, card 4). */
        MicOff }
}

