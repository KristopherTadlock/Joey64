package com.joeysretro.joey64.launcher.screens

import com.joeysretro.joey64.launcher.components.PickerTick

import com.joeysretro.joey64.platform.kv

import com.joeysretro.joey64.Str
import com.joeysretro.joey64.launcher.components.PopupRows
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.joeysretro.joey64.JLog
import com.joeysretro.joey64.launcher.text.Words
import com.joeysretro.joey64.launcher.text.rememberWords
import com.joeysretro.joey64.launcher.text.resString
import com.joeysretro.joey64.emulation.EmuAuto
import com.joeysretro.joey64.emulation.EmuChoices
import com.joeysretro.joey64.emulation.EmuKey
import com.joeysretro.joey64.emulation.EmuSettings
import com.joeysretro.joey64.emulation.EmuStore
import com.joeysretro.joey64.emulation.ExpansionPak
import com.joeysretro.joey64.emulation.SaveTypes
import com.joeysretro.joey64.launcher.components.DescriptionLine
import com.joeysretro.joey64.launcher.components.Hint
import com.joeysretro.joey64.launcher.components.JoeyDialog
import com.joeysretro.joey64.launcher.components.JoeyRow
import com.joeysretro.joey64.launcher.components.PopupTitle
import com.joeysretro.joey64.launcher.components.SectionLabel
import com.joeysretro.joey64.launcher.components.initialFocus
import com.joeysretro.joey64.launcher.controls.Control
import com.joeysretro.joey64.launcher.data.LibraryDb
import com.joeysretro.joey64.launcher.data.get
import com.joeysretro.joey64.states.GameStates
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/**
 * Settings › Emulation (approved mockup, 2026-11-08: scratchpad build_emu.py). Left, Console: the
 * Expansion Pak, set for one game only (greyed on All games, and for a game that needs it). Right,
 * Advanced: Overclock, CPU core, Thermal fallback. For one game ([target]) a row set for it has the
 * dot and Y puts it back. Performance mode was dropped (2026-11-08: measured, no difference on the Thor).
 */
@Composable
fun EmulationTab(target: String?, onHints: (List<Hint>) -> Unit, onControl: (((Control) -> Boolean)?) -> Unit, modifier: Modifier = Modifier,
                 /** Game settings' changed row to open at. */
                 start: EmuKey? = null,
                 /** Over the paused game: the Expansion Pak row says it comes at the next fresh start (E1). */
                 inGame: Boolean = false) {
    val platform = com.joeysretro.joey64.launcher.host.LocalPlatform.current!!
    val caps = com.joeysretro.joey64.platform.LocalPlatformCaps.current
    val words = rememberWords()
    val store = remember { EmuStore(java.io.File(platform.dirs.files, "emulation"), java.io.File(platform.dirs.files, "video")) }
    var version by remember { mutableIntStateOf(0) }
    @Suppress("UNUSED_EXPRESSION") version
    val all = remember(version) { store.all() }
    val own = remember(version, target) { target?.let { store.game(it) } ?: emptyMap() }
    val e = EmuSettings.resolve(all, own)
    // The focused row: an EmuKey's name, or one of the Speed group's ids (SPEED_*).
    var focused by remember { mutableStateOf(start?.name ?: EmuKey.ExpansionPak.name) }
    var popup by remember { mutableStateOf<EmuKey?>(null) }
    var speedPopup by remember { mutableStateOf<String?>(null) }
    // The Speed group (approved emuspeed_mock.png, 2026-11-11): the same settings as Controls › Hotkeys'
    // Fast-forward, Slow motion and Rewind popups, in hotkeys.json; the same for every game.
    val controls = remember { com.joeysretro.joey64.controls.ControlsStore(java.io.File(platform.dirs.files, "controls")) }
    var hk by remember { mutableStateOf(controls.hotkeys()) }
    fun setHk(f: (com.joeysretro.joey64.controls.Hotkeys) -> com.joeysretro.joey64.controls.Hotkeys) {
        val h = f(controls.hotkeys()); controls.saveHotkeys(h); hk = h
    }
    val game = target != null
    // The game's header code, for Auto's pick and the Expansion Pak's needs list, and what Save type's Automatic gives it.
    val looked by produceState<Pair<String?, SaveTypes.Pick?>>(null to null, target) {
        val t = target ?: return@produceState
        value = withContext(Dispatchers.IO) {
            try {
                val g = platform.libraryDb.gameWithFile(t, GameStates::saveNameOf)
                g?.headerId to g?.let { SaveTypes.load(com.joeysretro.joey64.platform.platform.assets).pick(it.md5, it.headerKey, it.headerId, it.revision) }
            }
            catch (x: Exception) { JLog.e("Joey64Emu", "can't look up $t: $x"); null to null }
        }
    }
    val code = looked.first
    val savePick = looked.second
    // Automatic's line (approved savetype mockup): the type and where it comes from.
    val saveAutoLine = savePick?.let { p ->
        val type = EmuChoices.saveTypeLabel(words, p.type)
        when (p.how) {
            SaveTypes.How.List -> words.get(Str.emu_save_auto_list, type)
            SaveTypes.How.GameId -> if (p.idName.isNullOrEmpty()) words.get(Str.emu_save_auto_id_plain, type) else words.get(Str.emu_save_auto_id, type, p.idName.orEmpty())
            SaveTypes.How.Header -> words.get(Str.emu_save_auto_header, type)
            SaveTypes.How.Default -> words.get(Str.emu_save_auto_default, type)
        }
    }
    val needsPak = ExpansionPak.needed(code)
    val smoother = remember { platform.kv("device").let { p ->
        if (p.contains("smoother")) p.getBoolean("smoother", false) else null } }

    // From the store, not this composition's maps: the Y handler and popups can hold an older composition's
    // functions, which wrote the tab as it was then and undid the changes since (code audit 3, M26).
    fun set(k: EmuKey, value: String) {
        if (target == null) store.saveAll(store.all() + (k to value)) else store.saveGame(target, (store.game(target) ?: emptyMap()) + (k to value))
        version++
    }
    fun reset(k: EmuKey) {
        if (target == null) store.saveAll(store.all() - k) else store.saveGame(target, (store.game(target) ?: emptyMap()) - k)
        version++
    }
    // Greyed: the Expansion Pak on All games, or for a game that needs it.
    // Thermal fallback, now in Speed, is the same for every game like the rest of the group (emuspeed_mock screen 4).
    // Overclock while Hardcore is on (this play's, or Settings › RetroAchievements' for the next): greyed, "Normal in
    // Hardcore", as Video's 60 fps row (approved mockup hardcore-overclock, Settings row A, 2026-11-17).
    val hardcore = remember { platform.ports.achievements.hardcoreOn || platform.ports.achievements.hardcoreWanted }
    fun fixed(k: EmuKey) = (k == EmuKey.ExpansionPak && (!game || needsPak)) || (k == EmuKey.Thermal && game) || (k == EmuKey.SaveType && !game) ||
        (k == EmuKey.Overclock && hardcore)
    // No dot on a greyed row: a game that needs the pak keeps it on whatever its file says.
    fun dot(k: EmuKey) = game && k in own && !fixed(k)
    fun autoGives(k: EmuKey): String? = when (k) {
        EmuKey.CpuCore -> if (game) words.get(Str.emulation_auto_gives, EmuChoices.label(words, k, EmuAuto.cpuCore(code))) else null
        EmuKey.Overclock -> if (game) EmuAuto.overclock(code, smoother)?.let { words.get(Str.emulation_auto_gives_device, EmuChoices.label(words, k, it)) } else null
        else -> null
    }

    fun keyOf(id: String) = EmuKey.entries.firstOrNull { it.name == id }
    fun fixedRow(id: String) = keyOf(id)?.let { fixed(it) } ?: game
    val defaults = com.joeysretro.joey64.controls.Hotkeys()
    /** Y on a Speed row: back to its default (they have no All games / game split). */
    fun resetSpeed(id: String) = setHk { h -> when (id) {
        SPEED_FF -> h.copy(ffSpeed = defaults.ffSpeed); SPEED_FF_MODE -> h.copy(ffMode = defaults.ffMode)
        SPEED_SLOW -> h.copy(slowSpeed = defaults.slowSpeed); SPEED_SLOW_MODE -> h.copy(slowMode = defaults.slowMode)
        SPEED_RW -> h.copy(rewindOn = defaults.rewindOn); SPEED_RW_BACK -> h.copy(rewindSeconds = defaults.rewindSeconds); else -> h } }

    // The handler is set once per target; it calls this composition's Y (with the game's needs list as loaded since)
    // through rememberUpdatedState.
    val onY by rememberUpdatedState {
        if (popup != null || speedPopup != null || fixedRow(focused)) false
        else { keyOf(focused)?.let { reset(it) } ?: resetSpeed(focused); true }
    }
    LaunchedEffect(target) {
        onControl { ctl -> if (ctl == Control.Search) onY() else false }
    }
    val y = Hint("Y", if (target == null || keyOf(focused) == null) resString(Str.hint_reset_to_default) else resString(Str.hint_use_global))
    val hBack = resString(Str.hint_back)
    val hChange = resString(Str.hint_change)
    val hints = when {
        fixedRow(focused) -> listOf(Hint("B", hBack))
        focused == SPEED_FF || focused == SPEED_SLOW -> listOf(Hint("◀▶", hChange), y, Hint("B", hBack))
        else -> listOf(Hint("A", hChange), y, Hint("B", hBack))
    }

    // One list with the panel beside it (approved 2026-11-11).
    val panel = com.joeysretro.joey64.launcher.components.rememberListPanel()
    val allE = EmuSettings.resolve(all, null)
    val fk = keyOf(focused)
    val sameForAll = resString(Str.emulation_same_for_all_help)
    // Run-ahead's device note (approved runahead mockup screen 2): the Resolution note's lower tier.
    val runAheadNote = remember { com.joeysretro.joey64.video.ResNote.runAhead(platform) }?.let { resString(it) }
    val info = if (fk != null) {
        val help = when {
            fk == EmuKey.ExpansionPak && !game -> words.get(Str.emulation_pak_all_help)
            fk == EmuKey.ExpansionPak && needsPak -> words.get(Str.emulation_pak_needed_help)
            fk == EmuKey.SaveType && !game -> words.get(Str.emulation_save_all_help)
            fk == EmuKey.SaveType -> describe(words, fk)
            fk == EmuKey.Thermal && game -> sameForAll
            fk == EmuKey.Overclock && hardcore -> words.get(Str.emulation_overclock_hardcore_help, describe(words, fk))
            dot(fk) -> words.get(Str.emulation_changed_for_game, EmuChoices.label(words, fk, allE[fk]))
            else -> listOfNotNull(describe(words, fk), autoGives(fk)?.let { words.get(Str.emulation_sentence, it) }).joinToString(" ")
        }
        if (fixed(fk)) com.joeysretro.joey64.launcher.components.PanelInfo(title(words, fk), help)
        else EmuChoices.of(fk).let { chs -> com.joeysretro.joey64.launcher.components.PanelInfo(title(words, fk), help,
            chs.map { com.joeysretro.joey64.launcher.components.PanelChoice(it.label(words), choiceDetail(words, fk, it, saveAutoLine), it.value == e[fk]) },
            note = when (fk) { EmuKey.RunAhead -> runAheadNote; EmuKey.FrameSkip -> frameSkipNote(words, e)
                EmuKey.ExpansionPak -> if (inGame) words.get(Str.emulation_pak_next_fresh) else null
                EmuKey.SaveType -> words.get(Str.emulation_save_note); else -> null }) { i -> set(fk, chs[i].value) } }
    } else speedInfo(words, focused, hk, game, sameForAll, platform.padRules.xboxLetters(platform.padRules.builtIn())) { f -> setHk(f) }

    com.joeysretro.joey64.launcher.components.ListPanel(panel, info, hints, onHints, modifier) {
        @Composable
        fun row(k: EmuKey, label: String, value: String = EmuChoices.label(words, k, e[k])) =
            JoeyRow(label, Modifier.initialFocus(focused == k.name), value = value, sideways = true, enabled = !fixed(k),
                dot = dot(k), onFocused = { if (it) focused = k.name }) { if (!fixed(k) && !panel.enter()) popup = k }
        @Composable
        fun speedRow(id: String, label: String, value: String) =
            JoeyRow(label, Modifier.initialFocus(focused == id), value = value, sideways = true, enabled = !game,
                onFocused = { if (it) focused = id }) {
                if (!game) {
                    if (id == SPEED_RW) setHk { it.copy(rewindOn = !it.rewindOn) } else if (!panel.enter()) speedPopup = id
                }
            }
        val same = resString(Str.emulation_same_for_every_game)
        val more = resString(Str.emulation_value_more)
        SectionLabel(resString(Str.emulation_section_console))
        row(EmuKey.ExpansionPak, resString(Str.emulation_row_expansion_pak), when {
            // All games: on for every game (2026-11-11 rather than "Auto on"), greyed: it's set per game.
            !game -> resString(Str.common_on)
            needsPak -> resString(Str.emulation_pak_needed)
            else -> EmuChoices.label(words, EmuKey.ExpansionPak, e[EmuKey.ExpansionPak])
        })
        // Save type (approved savetype mockup 2026-12-11): one game only; Automatic says what it gives.
        row(EmuKey.SaveType, resString(Str.emulation_row_save_type), when {
            !game -> resString(Str.emulation_set_per_game)
            e[EmuKey.SaveType] != "auto" -> EmuChoices.label(words, EmuKey.SaveType, e[EmuKey.SaveType])
            savePick != null -> resString(Str.emulation_save_auto_value, EmuChoices.saveTypeLabel(words, savePick.type))
            else -> EmuChoices.label(words, EmuKey.SaveType, "auto")
        })
        SectionLabel(resString(Str.emulation_section_speed))
        val h = hk
        StepRow(resString(Str.emulation_row_ff_speed), if (game) same else resString(Str.emulation_percent, h.ffSpeed), com.joeysretro.joey64.controls.Hotkeys.FF_SPEEDS, h.ffSpeed, focused == SPEED_FF,
            first = focused == SPEED_FF, enabled = !game, onFocused = { if (it) focused = SPEED_FF }) { v -> setHk { it.copy(ffSpeed = v) } }
        speedRow(SPEED_FF_MODE, resString(Str.emulation_row_ff_mode), if (game) same else String.format(more, words.get(h.ffMode.label)))
        StepRow(resString(Str.emulation_row_slow_speed), if (game) same else resString(Str.emulation_percent, h.slowSpeed), com.joeysretro.joey64.controls.Hotkeys.SLOW_SPEEDS, h.slowSpeed, focused == SPEED_SLOW,
            first = focused == SPEED_SLOW, enabled = !game, onFocused = { if (it) focused = SPEED_SLOW }) { v -> setHk { it.copy(slowSpeed = v) } }
        speedRow(SPEED_SLOW_MODE, resString(Str.emulation_row_slow_mode), if (game) same else String.format(more, words.get(h.slowMode.label)))
        speedRow(SPEED_RW, resString(Str.emulation_row_rewind), if (game) same else if (h.rewindOn) resString(Str.common_on) else resString(Str.common_off))
        speedRow(SPEED_RW_BACK, resString(Str.emulation_row_rewind_back), com.joeysretro.joey64.controls.Hotkeys.rewindSecondsLabel(words, h.rewindSeconds).let { if (game) same else String.format(more, it) })
        // Thermal fallback moved here from Advanced: it only changes the fast-forward speed (emuspeed_mock screen 4).
        if (RowGate.Thermal.shown(caps)) row(EmuKey.Thermal, resString(Str.emulation_row_thermal), if (game) same else EmuChoices.label(words, EmuKey.Thermal, e[EmuKey.Thermal]))
        SectionLabel(resString(Str.emulation_section_advanced))
        row(EmuKey.RunAhead, resString(Str.emulation_row_run_ahead))
        row(EmuKey.FrameSkip, resString(Str.emulation_row_frame_skip))
        if (hardcore) row(EmuKey.Overclock, resString(Str.emulation_row_overclock), resString(Str.emulation_normal_in_hardcore))
        else row(EmuKey.Overclock, resString(Str.emulation_row_overclock))
        row(EmuKey.CpuCore, resString(Str.emulation_row_cpu_core))
        if (hardcore) row(EmuKey.ViRefresh, resString(Str.emulation_row_vi_refresh), resString(Str.emulation_auto_in_hardcore))
        else row(EmuKey.ViRefresh, resString(Str.emulation_row_vi_refresh))
    }

    popup?.let { k ->
        EmuChoicePopup(k, e[k], autoGives(k), frameSkipNote(words, e).takeIf { k == EmuKey.FrameSkip }
            ?: words.get(Str.emulation_save_note).takeIf { k == EmuKey.SaveType }, saveAutoLine, onDismiss = { popup = null }) { set(k, it); popup = null }
    }
    // The narrow screens' popups for the Speed group's choice rows (no panel there).
    speedPopup?.let { id ->
        val i = speedInfo(words, id, hk, game, sameForAll, platform.padRules.xboxLetters(platform.padRules.builtIn())) { f -> setHk(f) }
        JoeyDialog(onDismiss = { speedPopup = null }, hints = listOf(Hint("A", resString(Str.hint_select)), Hint("B", resString(Str.hint_close))), width = 470.dp) {
            Column {
                PopupTitle(i.title, i.help)
                i.choices.forEachIndexed { n, ch ->
                    JoeyRow(ch.label, Modifier.initialFocus(ch.on), detail = ch.detail, experimental = ch.experimental,
                        trailing = if (ch.on) { _ -> PickerTick() } else null) { i.onPick?.invoke(n); speedPopup = null }
                }
            }
        }
    }
}

private const val SPEED_FF = "speed_ff"
private const val SPEED_FF_MODE = "speed_ff_mode"
private const val SPEED_SLOW = "speed_slow"
private const val SPEED_SLOW_MODE = "speed_slow_mode"
private const val SPEED_RW = "speed_rw"
private const val SPEED_RW_BACK = "speed_rw_back"

/** The Speed group's panel (emuspeed_mock): its help, which button turns it on, and the choices of a mode row. */
private fun speedInfo(words: Words, id: String, h: com.joeysretro.joey64.controls.Hotkeys, game: Boolean, sameForAll: String, xbox: Boolean,
                      set: ((com.joeysretro.joey64.controls.Hotkeys) -> com.joeysretro.joey64.controls.Hotkeys) -> Unit):
    com.joeysretro.joey64.launcher.components.PanelInfo {
    fun button(a: com.joeysretro.joey64.controls.HotkeyAction) = words.get(Str.emulation_line_button) to (if (h.keys[a] == null) words.get(Str.emulation_button_not_set)
        else words.get(Str.emulation_button_change, hotkeyValue(words, h, a, xbox)))
    fun g(help: String) = if (game) sameForAll else help
    val hk = com.joeysretro.joey64.controls.Hotkeys
    return when (id) {
        SPEED_FF -> com.joeysretro.joey64.launcher.components.PanelInfo(words.get(Str.emulation_row_ff_speed),
            g(words.get(Str.emulation_ff_speed_help)),
            lines = listOf(button(com.joeysretro.joey64.controls.HotkeyAction.FastForward), words.get(Str.emulation_ff_speed_range) to words.get(Str.emulation_ff_speed_steps)))
        SPEED_FF_MODE -> if (game) com.joeysretro.joey64.launcher.components.PanelInfo(words.get(Str.emulation_row_ff_mode), sameForAll)
            else com.joeysretro.joey64.controls.FastForwardMode.entries.let { m ->
                com.joeysretro.joey64.launcher.components.PanelInfo(words.get(Str.emulation_row_ff_mode), words.get(Str.emulation_mode_help),
                    m.map { com.joeysretro.joey64.launcher.components.PanelChoice(words.get(it.label), words.get(it.detail), it == h.ffMode, it.experimental) }) { i ->
                    set { x -> x.copy(ffMode = m[i]) } } }
        SPEED_SLOW -> com.joeysretro.joey64.launcher.components.PanelInfo(words.get(Str.emulation_row_slow_speed),
            g(words.get(Str.emulation_slow_speed_help)),
            lines = listOf(button(com.joeysretro.joey64.controls.HotkeyAction.SlowMotion), words.get(Str.emulation_slow_speed_range) to words.get(Str.emulation_slow_speed_steps)))
        SPEED_SLOW_MODE -> if (game) com.joeysretro.joey64.launcher.components.PanelInfo(words.get(Str.emulation_row_slow_mode), sameForAll)
            else com.joeysretro.joey64.controls.SlowMode.entries.let { m ->
                com.joeysretro.joey64.launcher.components.PanelInfo(words.get(Str.emulation_row_slow_mode), words.get(Str.emulation_mode_help),
                    m.map { com.joeysretro.joey64.launcher.components.PanelChoice(words.get(it.label), words.get(it.detail), it == h.slowMode) }) { i ->
                    set { x -> x.copy(slowMode = m[i]) } } }
        SPEED_RW -> com.joeysretro.joey64.launcher.components.PanelInfo(words.get(Str.emulation_row_rewind),
            g(words.get(Str.emulation_rewind_help)),
            lines = listOf(button(com.joeysretro.joey64.controls.HotkeyAction.Rewind),
                words.get(Str.emulation_line_memory) to words.get(Str.emulation_rewind_memory, hk.rewindMb(h.rewindSeconds, h.rewindEvery), hk.rewindSecondsLabel(words, h.rewindSeconds))))
        else -> if (game) com.joeysretro.joey64.launcher.components.PanelInfo(words.get(Str.emulation_row_rewind_back), sameForAll)
            else hk.REWIND_SECONDS.let { secs ->
                com.joeysretro.joey64.launcher.components.PanelInfo(words.get(Str.emulation_row_rewind_back), words.get(Str.emulation_rewind_back_help),
                    secs.map { com.joeysretro.joey64.launcher.components.PanelChoice(hk.rewindSecondsLabel(words, it), words.get(Str.emulation_about_mb, hk.rewindMb(it, h.rewindEvery)), it == h.rewindSeconds) }) { i ->
                    set { x -> x.copy(rewindSeconds = secs[i]) } } }
    }
}

private fun title(words: Words, k: EmuKey) = words.get(when (k) {
    EmuKey.Overclock -> Str.emulation_row_overclock
    EmuKey.CpuCore -> Str.emulation_row_cpu_core
    EmuKey.ExpansionPak -> Str.emulation_row_expansion_pak
    EmuKey.Thermal -> Str.emulation_row_thermal
    EmuKey.RunAhead -> Str.emulation_row_run_ahead
    EmuKey.FrameSkip -> Str.emulation_row_frame_skip
    EmuKey.ViRefresh -> Str.emulation_row_vi_refresh
    EmuKey.SaveType -> Str.emulation_row_save_type
})

/** A choice's line; Save type's Automatic has the game's own ([SaveTypes]). */
private fun choiceDetail(words: Words, k: EmuKey, ch: com.joeysretro.joey64.emulation.EmuChoice, saveAutoLine: String?): String? =
    if (k == EmuKey.SaveType && ch.value == "auto") saveAutoLine else ch.detail(words)

/** The frameskip mockup's box (screen 2): run-ahead's extra frames are what fall behind, so the two don't mix. */
private fun frameSkipNote(words: Words, e: com.joeysretro.joey64.emulation.EmuSettings): String? =
    if (e[EmuKey.FrameSkip] != "off" && e[EmuKey.RunAhead] != "off")
        words.get(Str.emulation_frame_skip_run_ahead_note) else null

/** The row's description without "Applies when the game next starts." (the popup says that in its note). */
private fun describeBody(words: Words, k: EmuKey): String = words.get(when (k) {
    EmuKey.Overclock -> Str.emulation_overclock_help
    EmuKey.CpuCore -> Str.emulation_cpu_core_help
    EmuKey.ExpansionPak -> Str.emulation_expansion_pak_help
    EmuKey.Thermal -> Str.emulation_thermal_help
    EmuKey.RunAhead -> Str.emulation_run_ahead_help
    EmuKey.FrameSkip -> Str.emulation_frame_skip_help
    EmuKey.ViRefresh -> Str.emulation_vi_refresh_help
    EmuKey.SaveType -> Str.emulation_save_type_help
})

private fun describe(words: Words, k: EmuKey): String = words.get(Str.emulation_help_and_applies, describeBody(words, k), words.get(Str.emulation_applies_next_start))

/** The approved popup (mockup screens 3 to 5): the choices with their lines, the tick on the one in use, "Auto gives ..." under the title. */
@Composable
private fun EmuChoicePopup(k: EmuKey, current: String, autoGives: String?, note: String?, saveAutoLine: String?, onDismiss: () -> Unit, onPick: (String) -> Unit) {
    val words = rememberWords()
    JoeyDialog(onDismiss = onDismiss, hints = listOf(Hint("A", resString(Str.hint_select)), Hint("B", resString(Str.hint_close))), width = 500.dp) {
        Column {
            // The row's description (review sheet L9), then "Auto gives ..."; the note below says when it applies.
            PopupTitle(title(words, k), listOfNotNull(describeBody(words, k), autoGives).joinToString("\n"))
            if (k == EmuKey.RunAhead) { val platform = com.joeysretro.joey64.launcher.host.LocalPlatform.current!!
                remember { com.joeysretro.joey64.video.ResNote.runAhead(platform) }
                    ?.let { com.joeysretro.joey64.launcher.components.DeviceNote(resString(it)) } }
            PopupRows {
            note?.let { com.joeysretro.joey64.launcher.components.DeviceNote(it) }
            for (ch in EmuChoices.of(k)) {
                val on = ch.value == current
                JoeyRow(ch.label(words), Modifier.initialFocus(on), detail = choiceDetail(words, k, ch, saveAutoLine),
                    trailing = if (on) { _ -> PickerTick() } else null) { onPick(ch.value) }
            }
            com.joeysretro.joey64.launcher.components.PopupNote(resString(Str.emulation_applies_next_start))
            }
        }
    }
}
