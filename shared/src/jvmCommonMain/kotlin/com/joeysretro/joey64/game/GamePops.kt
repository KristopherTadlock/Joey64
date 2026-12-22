package com.joeysretro.joey64.game

import com.joeysretro.joey64.Plurals
import com.joeysretro.joey64.Str
import com.joeysretro.joey64.StrId
import com.joeysretro.joey64.controls.HotkeyAction
import com.joeysretro.joey64.controls.Hotkeys
import com.joeysretro.joey64.controls.N64Button
import com.joeysretro.joey64.controls.heldLine
import com.joeysretro.joey64.controls.latchLabel
import com.joeysretro.joey64.controls.turboNames
import com.joeysretro.joey64.host.GameHost
import com.joeysretro.joey64.launcher.ingame.InGamePopup
import com.joeysretro.joey64.launcher.ingame.InGameUiModel
import com.joeysretro.joey64.launcher.ingame.PopupQueue
import com.joeysretro.joey64.launcher.ingame.SlotDates
import com.joeysretro.joey64.launcher.text.Words
import com.joeysretro.joey64.netplay.NetplayWords
import com.joeysretro.joey64.states.StateSlots
import java.util.Locale

/**
 * What a play says over the game: MainActivity's pop-ups, word for word, over
 * the shared [InGameUiModel]. With no [ui] (nothing can be drawn over the
 * game) every one of them is silent. Session thread.
 */
class GamePops(
    private val words: Words,
    private val ui: InGameUiModel?,
    private val host: GameHost,
    private val ticker: Ticker,
    private val hotkeys: () -> Hotkeys,
    private val clockMs: () -> Long = { System.nanoTime() / 1_000_000L },
) : GameControls.Shows {
    fun word(id: StrId, vararg args: Any): String = words.get(id, *args)

    /** [answer]: it answers a press with nothing done, so it shows with its On screen switch off. */
    fun pop(key: String, kind: InGamePopup.Kind, label: String, name: String, line: String, bar: Float? = null, answer: Boolean = false,
            off: Boolean = false, stayMs: Long? = null) {
        val p = InGamePopup(key, kind, label, name, line, bar = bar, answer = answer, off = off)
        ui?.show(if (stayMs == null) p else p.copy(stayMs = stayMs))
    }
    fun show(p: InGamePopup) { ui?.show(p) }
    fun hide(key: String, waiting: Boolean = false) { ui?.hide(key, waiting) }

    // ---- save states ---------------------------------------------------------------------------------------
    // Every one has the key "state": the newest takes the place of the one showing.

    fun slotName(slot: Int) = StateSlots.label(words, slot)
    fun date(at: Long) = SlotDates.label(words, at, System.currentTimeMillis())
    private val log get() = word(Str.ingame_log_details)

    /** [twoLines]: Increment save state automatically's, without the game's name. */
    fun saved(slot: Int, twoLines: Boolean) = pop("state", InGamePopup.Kind.Saved, word(Str.ingame_save_state_label),
        word(Str.ingame_state_saved, slotName(slot)), if (twoLines) "" else ui?.title.orEmpty())
    fun notSaved(slot: Int) = pop("state", InGamePopup.Kind.Problem, word(Str.ingame_save_state_label), word(Str.ingame_state_not_saved, slotName(slot)), log)
    fun loaded(slot: Int, savedAt: Long?) = pop("state", InGamePopup.Kind.Loaded, word(Str.ingame_load_state_label),
        word(Str.ingame_state_loaded, slotName(slot)), savedAt?.let { word(Str.ingame_saved_at, date(it)) }.orEmpty())
    fun notLoaded(slot: Int) = pop("state", InGamePopup.Kind.Problem, word(Str.ingame_load_state_label), word(Str.ingame_didnt_load, slotName(slot)), log)
    fun empty(slot: Int) = pop("state", InGamePopup.Kind.Problem, word(Str.ingame_load_state_label), word(Str.ingame_state_empty, slotName(slot)),
        word(Str.ingame_state_nothing_loaded))
    fun slot(slot: Int, savedAt: Long?) = pop("state", InGamePopup.Kind.Slot, word(Str.ingame_save_state_label), slotName(slot),
        savedAt?.let { word(Str.ingame_saved_at, date(it)) } ?: word(Str.ingame_slot_empty))

    /** [slot]: the load that was undone, null when there was none; [any]: a state was loaded in this play. */
    fun undoLoad(slot: Int?, any: Boolean) {
        val label = word(Str.ingame_undo_load_label)
        if (slot != null) pop("state", InGamePopup.Kind.Undo, label, word(Str.ingame_undo_load_back, slotName(slot).lowercase()), "")
        else pop("state", InGamePopup.Kind.Undo, label, word(Str.ingame_nothing_to_undo),
            word(if (any) Str.ingame_already_undone else Str.ingame_undo_load_none), answer = true)
    }

    fun undoSave(slot: Int?, savedAt: Long?, any: Boolean) {
        val label = word(Str.ingame_undo_save_label)
        if (slot != null) pop("state", InGamePopup.Kind.Undo, label, savedAt?.let { word(Str.ingame_undo_save_back, slotName(slot), date(it)) }
            ?: word(Str.ingame_undo_save_empty, slotName(slot)), "")
        else pop("state", InGamePopup.Kind.Undo, label, word(Str.ingame_nothing_to_undo),
            word(if (any) Str.ingame_already_undone else Str.ingame_undo_save_none), answer = true)
    }

    fun screenshot(saved: Boolean) {
        val label = word(Str.ingame_screenshot_label)
        if (saved) pop("screenshot", InGamePopup.Kind.Screenshot, label, word(Str.ingame_screenshot_saved), word(Str.ingame_screenshot_folder))
        else pop("screenshot", InGamePopup.Kind.Problem, label, word(Str.ingame_screenshot_not_saved), log)
    }

    fun reset(ok: Boolean) {
        if (ok) pop("reset", InGamePopup.Kind.Reset, word(Str.ingame_reset_label), word(Str.ingame_reset_done), ui?.title.orEmpty())
        else pop("reset", InGamePopup.Kind.Problem, word(Str.ingame_reset_label), word(Str.ingame_reset_failed), log)
    }

    // ---- sound and picture ---------------------------------------------------------------------------------

    fun volume(percent: Int, thisGame: Boolean) = pop("volume", InGamePopup.Kind.Volume, word(Str.ingame_volume_label), word(Str.ingame_percent, percent),
        word(if (thisGame) Str.ingame_volume_this_game else Str.ingame_volume_global), bar = percent / 100f)

    fun mute(muted: Boolean) = pop("mute", InGamePopup.Kind.Mute, word(Str.ingame_mute_label), word(if (muted) Str.ingame_sound_off else Str.ingame_sound_on),
        if (muted) word(Str.ingame_mute_stays_off) else "", off = muted)

    /** GLideN64 reads its resolution at the start only. */
    fun resolutionFixed() = pop("upscale", InGamePopup.Kind.Problem, word(Str.ingame_resolution_label), word(Str.ingame_resolution_cant_change),
        word(Str.ingame_resolution_gliden64))
    fun resolutionEnd(highest: Boolean) = pop("upscale", InGamePopup.Kind.Resolution, word(Str.ingame_resolution_label),
        word(if (highest) Str.ingame_resolution_highest else Str.ingame_resolution_lowest), "")
    /** [to]: "2x"; [kept]: what Settings › Video keeps. */
    fun resolution(to: String, kept: String) = pop("upscale", InGamePopup.Kind.Resolution, word(Str.ingame_resolution_label),
        if (to == CoreOptions.UPSCALES.first()) word(Str.ingame_resolution_native) else to, word(Str.ingame_resolution_this_play, kept))

    /** Next shader: the [at]th (from 0) of [of]. */
    fun nextShader(name: String, at: Int, of: Int) = pop("shader", InGamePopup.Kind.Shader, word(Str.ingame_shader_next), name, word(Str.ingame_shader_n_of, at + 1, of))
    /** Shader on/off; [name] null: off. */
    fun shaderSwitched(name: String?) = pop("shader", InGamePopup.Kind.Shader, word(Str.ingame_shader_toggle), name ?: word(Str.ingame_shader_off),
        word(Str.ingame_shader_this_play))

    /** A shader preset that didn't load; [why] in plain words. */
    fun shaderFailed(name: String, why: String) = pop("shader", InGamePopup.Kind.Problem, word(Str.ingame_shader_label), word(Str.ingame_didnt_load, name), why)

    /** No RetroArch overlay fits this game: [other] is what the sides are instead. */
    fun noOverlay(other: String?) = pop("sides", InGamePopup.Kind.Sides, word(Str.ingame_sides_label), word(Str.ingame_sides_no_overlay),
        word(Str.ingame_sides_using, other ?: word(Str.ingame_sides_none)))
    fun overlayFailed(name: String) = pop("sides", InGamePopup.Kind.Problem, word(Str.ingame_sides_label), word(Str.ingame_didnt_load, name),
        word(Str.ingame_sides_image_missing))

    // ---- the controls' own ---------------------------------------------------------------------------------

    /** 400 -> "4x", 150 -> "1.5x", 125 -> "1.25x". */
    private fun times(percent: Int) = word(Str.ingame_speed_times, "%.2f".format(Locale.ROOT, percent / 100.0).trimEnd('0').trimEnd('.'))

    override fun fastForward(percent: Int) {
        if (percent == 0) hide("ff", waiting = true)
        else show(InGamePopup("ff", InGamePopup.Kind.FastForward, word(Str.ingame_ff_label), times(percent), "", chip = true, stayMs = PopupQueue.UNTIL_HIDDEN))
    }

    override fun slowMotion(percent: Int) {
        if (percent == 0) hide("slow", waiting = true)
        else show(InGamePopup("slow", InGamePopup.Kind.SlowMotion, word(Str.ingame_slow_label), word(Str.ingame_percent, percent), "", chip = true,
            stayMs = PopupQueue.UNTIL_HIDDEN))
    }

    private var rewindTick: Ticker.Handle? = null
    /** This press has shown the full "Can't go further back". */
    private var rewindEndShown = false

    override fun rewinding(held: Boolean) {
        rewindTick?.cancel(); rewindTick = null
        if (!held) { hide("rewind", waiting = true); return }
        rewindEndShown = false
        if (ui != null) rewindLook()
    }

    private fun rewindLook() {
        val i = host.rewindInfo()
        val label = word(Str.ingame_rewind_label)
        if (i.size >= 4) {
            val end = i[3] == 1
            show(InGamePopup("rewind", InGamePopup.Kind.Rewind, label, if (end) word(Str.ingame_rewind_cant_further) else word(Str.ingame_rewind_seconds, (i[2] + 30) / 60),
                "", chip = true, warn = end, stayMs = PopupQueue.UNTIL_HIDDEN, bar = if (end || i[1] <= 0) 0f else i[0].toFloat() / i[1]))
            if (end && !rewindEndShown) {
                rewindEndShown = true
                show(InGamePopup("rewindend", InGamePopup.Kind.Rewind, label, word(Str.ingame_rewind_cant_further_back),
                    word(Str.ingame_rewind_kept, Hotkeys.rewindSecondsLabel(words, hotkeys().rewindSeconds))))
            }
        }
        rewindTick = ticker.after(REWIND_POLL_MS) { rewindLook() }
    }

    override fun rewindOff() = pop("rewind", InGamePopup.Kind.Problem, word(Str.ingame_rewind_title), word(Str.ingame_rewind_off), word(Str.ingame_rewind_off_line))

    override fun paused(on: Boolean) {
        if (!on) { hide("paused", waiting = true); return }
        val keys = hotkeys().keys
        val pause = keys[HotkeyAction.Pause] != null
        val line = if (keys[HotkeyAction.FrameAdvance] == null) (if (pause) Str.ingame_paused_press_pause else Str.ingame_paused_resume)
            else if (pause) Str.ingame_paused_pause_frame else Str.ingame_paused_menu_frame
        show(InGamePopup("paused", InGamePopup.Kind.Paused, word(Str.ingame_paused_label), word(line), "", stayMs = PopupQueue.UNTIL_HIDDEN))
    }

    override fun turbo(buttons: Set<N64Button>, on: Boolean) = when {
        buttons.isEmpty() -> pop("turbo", InGamePopup.Kind.Turbo, "", word(Str.ingame_turbo_none), word(Str.ingame_turbo_none_line), answer = true)
        on -> pop("turbo", InGamePopup.Kind.Turbo, "", word(Str.ingame_turbo_on), turboNames(words, buttons))
        else -> pop("turbo", InGamePopup.Kind.TurboOff, "", word(Str.ingame_turbo_off),
            words.plural(Plurals.ingame_turbo_press_normally, buttons.size, turboNames(words, buttons, and = true)))
    }

    override fun dpad(swapped: Boolean?) = when (swapped) {
        null -> pop("dpadswap", InGamePopup.Kind.DPadSwap, "", word(Str.ingame_dpad_is_n64), word(Str.ingame_dpad_no_stick), answer = true)
        true -> pop("dpadswap", InGamePopup.Kind.DPadSwap, "", word(Str.ingame_dpad_n64), word(Str.ingame_dpad_again_stick))
        false -> pop("dpadswap", InGamePopup.Kind.DPadSwap, "", word(Str.ingame_dpad_stick), word(Str.ingame_dpad_again_n64))
    }

    override fun held(by: List<Pair<Int, Set<N64Button>>>) {
        if (by.isEmpty()) { hide("held", waiting = true); return }
        val text = if (by.size == 1) heldLine(words, by[0].second)
            else word(Str.ingame_held_many, by.joinToString(word(Str.common_separator)) { (p, held) -> word(Str.ingame_held_player, p + 1, latchLabel(words, held)) })
        show(InGamePopup("held", InGamePopup.Kind.Held, "", text, "", compact = true, stayMs = PopupQueue.UNTIL_HIDDEN))
    }

    override fun connected(name: String, player: Int) = pop("pad", InGamePopup.Kind.PadConnected, word(Str.ingame_pad_connected),
        name.ifEmpty { word(Str.ingame_pad_default_name) }, if (player >= 0) word(Str.ingame_pad_player, player + 1) else word(Str.ingame_pad_not_playing))

    // ---- Hardcore and netplay ------------------------------------------------------------------------------

    private var refusedWhat: StrId? = null
    private var refusedAt = 0L

    /** What Hardcore keeps off; the same one again only after 3 s, so a held press doesn't stack them. */
    fun hardcoreRefused(what: StrId) {
        val now = clockMs()
        if (what == refusedWhat && now - refusedAt < 3_000) return
        refusedWhat = what; refusedAt = now
        pop("hardcore", InGamePopup.Kind.Hardcore, word(Str.ingame_hardcore_label), word(what), word(Str.ingame_hardcore_still_work))
    }

    fun hardcoreRefused(action: HotkeyAction) = when (action) {
        HotkeyAction.Load -> Str.ingame_hardcore_off_load
        HotkeyAction.UndoLoad -> Str.ingame_hardcore_off_undo_load
        HotkeyAction.SlowMotion -> Str.ingame_hardcore_off_slow_motion
        HotkeyAction.Rewind -> Str.ingame_hardcore_off_rewind
        HotkeyAction.FrameAdvance -> Str.ingame_hardcore_off_frame_advance
        HotkeyAction.GameShark -> Str.ingame_hardcore_off_gameshark
        else -> null
    }?.let { hardcoreRefused(it) } ?: Unit

    fun hardcoreOff() = pop("hardcore", InGamePopup.Kind.HardcoreOff, word(Str.ingame_hardcore_off_label), word(Str.ingame_hardcore_off_casual),
        word(Str.ingame_hardcore_off_restart))

    /** A hotkey that waits until the player leaves the room; [line] says why. */
    fun netBlocked(line: StrId) = pop("npblock", InGamePopup.Kind.NetBlocked, word(Str.ingame_netplay_label), NetplayWords.blocked(words), word(line), stayMs = 3_000)

    /** The room waits for slow player [player]; 0: for no one any more. */
    fun netWait(player: Int, name: String?) {
        if (player == 0) { hide("npwait"); return }
        show(InGamePopup("npwait", InGamePopup.Kind.NetWait, word(Str.ingame_netplay_label), NetplayWords.waitingTitle(words, player),
            NetplayWords.slowLine(words, player, name), stayMs = PopupQueue.UNTIL_HIDDEN))
    }

    fun waitingForYou(others: List<Int>): String = NetplayWords.waitingForYou(words, others)

    private companion object { const val REWIND_POLL_MS = 100L }
}
