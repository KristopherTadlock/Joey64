package com.joeysretro.joey64.launcher.screens

import com.joeysretro.joey64.launcher.files.FileFilter
import com.joeysretro.joey64.launcher.files.rememberFilePicker
import com.joeysretro.joey64.launcher.files.rememberFolderPicker


import com.joeysretro.joey64.Drawables
import com.joeysretro.joey64.Plurals
import com.joeysretro.joey64.Str
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Icon
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import com.joeysretro.joey64.launcher.text.resPainter
import androidx.compose.ui.unit.dp
import androidx.compose.foundation.layout.size
import com.joeysretro.joey64.JLog
import com.joeysretro.joey64.controls.GameBoyFiles
import com.joeysretro.joey64.controls.GbFound
import com.joeysretro.joey64.controls.PlayerSetup
import com.joeysretro.joey64.launcher.components.Hint
import com.joeysretro.joey64.launcher.components.JoeyDialog
import com.joeysretro.joey64.launcher.components.JoeyRow
import com.joeysretro.joey64.launcher.components.LocalFocusLanding
import com.joeysretro.joey64.launcher.components.PopupDivider
import com.joeysretro.joey64.launcher.components.PopupNote
import com.joeysretro.joey64.launcher.components.PopupTitle
import com.joeysretro.joey64.launcher.components.initialFocus
import com.joeysretro.joey64.launcher.settings.SettingsStore
import com.joeysretro.joey64.launcher.text.Words
import com.joeysretro.joey64.launcher.text.rememberWords
import com.joeysretro.joey64.launcher.theme.JoeyTheme
import com.joeysretro.joey64.launcher.text.resString
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * Transfer Pak setup (approved paks mockup 2026-11-08, scratchpad build_paks2.py / paks2_mock.png, "Approve as drawn",
 * screen 4): the Game Boy game and its save for one game. B is Done.
 */
@Composable
internal fun TransferSetupPopup(gameTitle: String, setup: PlayerSetup, row: String, onDismiss: () -> Unit,
                                onGame: () -> Unit, onSave: () -> Unit) {
    JoeyDialog(onDismiss = onDismiss, hints = listOf(Hint("A", resString(Str.hint_change)), Hint("B", resString(Str.hint_close))), width = 470.dp) {
        Column {
            PopupTitle(resString(Str.paks_transfer), resString(Str.tpak_setup_sub, gameTitle))
            JoeyRow(resString(Str.tpak_row_game), Modifier.initialFocus(row == "game"),
                value = (setup.gbGame?.let { GameBoyFiles.title(it.name) } ?: resString(Str.controls_none)) + "  ›", onClick = onGame)
            JoeyRow(resString(Str.tpak_row_save), Modifier.initialFocus(row == "save"),
                value = (setup.gbSave?.name ?: resString(Str.tpak_new_save)) + "  ›", onClick = onSave)
            PopupNote(resString(Str.tpak_setup_note))
        }
    }
}

/**
 * Screen 5: the Game Boy games ([games]) or saves found ([GameBoyFiles.scan]: the ROM folders and the Game Boy folders),
 * None (New save for saves), Choose a file (only where the screen can open a picker, so not over a paused
 * game) and Game Boy folders ([onFolders]). [onPick] gets the pick and, for a game, the save that goes with it by default
 * (same name, .sav first); null is None.
 *
 * Approved Game Boy folder mockup 2026-11-08 (scratchpad build_gbfolder.py / gbfolder_mock.png, "Approve as drawn"):
 * with nothing found, the first row is Choose your Game Boy folder (the picker opens at the folder above the ROM folder)
 * or Choose your saves folder (it opens at RetroArch's saves folder); after a pick the lists fill and the folder row moves
 * to the end as Game Boy folders. A game's save list shows only the saves named like the game, with where each one is.
 */
@Composable
internal fun GameBoyListPopup(games: Boolean, setup: PlayerSetup,
                              /** The Game Boy games this N64 game takes ([com.joeysretro.joey64.controls.TransferPakDb]); null: any. */
                              group: String? = null, n64Title: String = "",
                              onDismiss: () -> Unit, onFolders: () -> Unit,
                              onDefaultSave: (GbFound) -> Unit = {},
                              onPick: (GbFound?, GbFound?) -> Unit) {
    val platform = com.joeysretro.joey64.launcher.host.LocalPlatform.current!!
    val words = rememberWords()
    // Rows that change after a scan (the folder row, the pick) take focus again (the popup's landing).
    val landing = LocalFocusLanding.current
    var scanned by remember { mutableStateOf(0) }
    // The last scan shows at once, so the popup opens with its rows in and focus already on the ticked one
    // (2026-11-17: it opened on Looking…, then scrolled to the highlighted row on screen); the new scan replaces it.
    var found by remember { mutableStateOf(lastGameBoyScan) }
    var gbFolders by remember { mutableStateOf<List<String>>(emptyList()) }
    var romFolders by remember { mutableStateOf<List<String>>(emptyList()) }
    LaunchedEffect(scanned) {
        val s = SettingsStore(platform.dirs).settings.first()
        gbFolders = s.gbFolders.sorted(); romFolders = s.romFolders.sorted()
        val f = scanGameBoy(platform)
        lastGameBoyScan = f
        if (f != found) { found = f; landing?.arm() }
        // A saves folder just picked, the game on New save: its same-name save is picked, as picking the game does.
        val game = setup.gbGame
        if (scanned > 0 && !games && game != null && setup.gbSave == null) GameBoyFiles.saveFor(game, f.saves)?.let(onDefaultSave)
    }
    val canPick = com.joeysretro.joey64.launcher.files.LocalPickerHost.current != null
    val picker = if (canPick) rememberGbFolderPicker { scanned++ } else null
    val current = if (games) setup.gbGame else setup.gbSave
    val game = setup.gbGame
    // Only the Game Boy games this game takes, and only their saves (2026-11-17).
    val fitting = found?.games?.filter { com.joeysretro.joey64.controls.TransferPakDb.fits(group, it.name) }
    val inFolders = found?.let { f ->
        if (games) fitting.orEmpty()
        else if (game != null) f.saves.filter { GameBoyFiles.namedLike(it.name, GameBoyFiles.title(game.name)) }
        else if (group != null) f.saves.filter { sv -> fitting.orEmpty().any { GameBoyFiles.namedLike(sv.name, GameBoyFiles.title(it.name)) } }
        else f.saves
    }
    // Games found, none of them this game's: say so, rather than "can't see your games".
    val noneFit = group != null && found?.let { if (games) it.games.isNotEmpty() else it.saves.isNotEmpty() } == true
    // A file picked elsewhere isn't in the folders: it still shows, ticked.
    val list = inFolders?.let { l -> if (current != null && l.none { it.uri == current.uri }) listOf(current) + l else l }
    // Nothing in the folders (a file picked elsewhere doesn't count): the folder row comes first.
    val none = inFolders?.isEmpty() == true
    fun pick(f: GbFound?) {
        if (!games) { onPick(f, null); return }
        onPick(f, f?.let { GameBoyFiles.saveFor(it, found?.saves.orEmpty()) })
    }
    val subtitle = when {
        found == null -> null
        none && noneFit -> if (games) words.get(Str.tpak_none_fit_games, n64Title) else words.get(Str.tpak_none_fit_saves, n64Title)
        none -> if (games) words.get(Str.tpak_none_games) else words.get(Str.tpak_none_saves)
        !games && game != null -> words.get(Str.tpak_for_game, GameBoyFiles.title(game.name))
        else -> words.get(Str.tpak_from, fromLabel(platform, words, found!!, list.orEmpty()))
    }
    JoeyDialog(onDismiss = onDismiss, hints = listOf(Hint("A", words.get(Str.hint_select)), Hint("B", words.get(Str.hint_close))), width = 470.dp) {
        val scroll = rememberScrollState()
        Column(Modifier.heightIn(max = 460.dp).verticalScroll(scroll)) {
            PopupTitle(if (games) words.get(Str.tpak_row_game) else words.get(Str.tpak_row_save), subtitle)
            if (found == null) PopupNote(words.get(Str.tpak_looking))
            else if (none && picker != null) JoeyRow(if (games) words.get(Str.tpak_choose_gb_folder) else words.get(Str.tpak_choose_saves_folder), Modifier.initialFocus(true),
                detail = if (games) words.get(Str.tpak_choose_gb_folder_detail)
                    else words.get(Str.tpak_choose_saves_folder_detail)) {
                picker.launch(if (games) platform.ports.pickerStarts.gbGamesStart(romFolders) else platform.ports.pickerStarts.gbSavesStart())
            }
            for (f in list.orEmpty()) {
                val on = f.uri == current?.uri
                JoeyRow(if (games) GameBoyFiles.title(f.name) else f.name, Modifier.initialFocus(on && !none),
                    detail = if (games) null else found?.from?.get(f.uri)?.let { pathLabel(platform, words, it) },
                    trailing = if (on) { _ -> TickMark() } else null) { pick(f) }
            }
            if (!none) PopupDivider()
            JoeyRow(if (games) words.get(Str.controls_none) else words.get(Str.tpak_new_save), Modifier.initialFocus(current == null && !(none && picker != null)),
                detail = if (games) words.get(Str.tpak_none_detail) else words.get(Str.tpak_new_save_detail),
                trailing = if (current == null) { _ -> TickMark() } else null) { pick(null) }
            if (canPick) ChooseFileRow(games) { pick(it) }
            if (gbFolders.isNotEmpty()) JoeyRow(words.get(Str.tpak_folders),
                value = (if (gbFolders.size == 1) placeLabel(platform, words, gbFolders[0]) else words.plural(Plurals.tpak_folders_n, gbFolders.size, gbFolders.size)) + "  ›", onClick = onFolders)
        }
    }
}

/**
 * Game Boy folders (approved Game Boy folder mockup 2026-11-08, screen 5): the folders picked for Game Boy games and saves,
 * and Add a folder. A on one asks to remove it: only Joey64's permission goes, nothing in it is deleted.
 */
@Composable
internal fun GameBoyFoldersPopup(onDismiss: () -> Unit) {
    val platform = com.joeysretro.joey64.launcher.host.LocalPlatform.current!!
    val words = rememberWords()
    val scope = rememberCoroutineScope()
    val store = remember { SettingsStore(platform.dirs) }
    var scanned by remember { mutableStateOf(0) }
    var folders by remember { mutableStateOf<List<String>?>(null) }
    var places by remember { mutableStateOf<Map<String, GameBoyFiles.Place>>(emptyMap()) }
    var removing by remember { mutableStateOf<String?>(null) }
    var reconnect by androidx.compose.runtime.saveable.rememberSaveable { mutableStateOf<String?>(null) }
    var romFolders by remember { mutableStateOf<List<String>>(emptyList()) }
    LaunchedEffect(scanned) {
        val s = store.settings.first()
        folders = s.gbFolders.sorted(); romFolders = s.romFolders.sorted()
        places = scanGameBoy(platform).places
    }
    val canPick = com.joeysretro.joey64.launcher.files.LocalPickerHost.current != null
    val picker = if (canPick) rememberGbFolderPicker(reconnect) { reconnect = null; scanned++ } else null
    removing?.let { tree ->
        val name = placeLabel(platform, words, tree)
        JoeyDialog(onDismiss = { removing = null }, hints = listOf(Hint("A", words.get(Str.hint_select)), Hint("B", words.get(Str.hint_close))), width = 470.dp) {
            Column {
                val lost = picker != null && places[tree]?.readable == false
                if (lost) PopupTitle(name, words.get(Str.tpak_cant_read))
                else PopupTitle(words.get(Str.tpak_remove_title, name), words.get(Str.tpak_remove_sub))
                if (lost && picker != null) {
                    JoeyRow(words.get(Str.problem_lost_choose_again)) {
                        reconnect = tree
                        removing = null
                        picker.launch(platform.ports.pickerStarts.gbGamesStart(romFolders))
                    }
                }
                JoeyRow(words.get(Str.tpak_keep_it), Modifier.initialFocus(true)) { removing = null }
                JoeyRow(words.get(Str.tpak_remove)) {
                    removing = null
                    scope.launch {
                        store.removeGbFolder(tree)
                        lastGameBoyScan = null
                        // A ROM folder or the data folder may be the same folder: its grant stays.
                        platform.storage.releaseIfUnused(tree)
                        JLog.i("Joey64GameBoy", "Game Boy folder removed")
                        scanned++
                    }
                }
            }
        }
        return
    }
    JoeyDialog(onDismiss = onDismiss, hints = listOf(Hint("A", words.get(Str.hint_select)), Hint("B", words.get(Str.hint_close))), width = 470.dp) {
        Column {
            PopupTitle(words.get(Str.tpak_folders), words.get(Str.tpak_folders_sub))
            folders?.forEachIndexed { i, tree ->
                JoeyRow(placeLabel(platform, words, tree), Modifier.initialFocus(i == 0), detail = placeDetail(words, places[tree])) { removing = tree }
            }
            if (picker != null) JoeyRow(words.get(Str.tpak_add_folder), Modifier.initialFocus(folders?.isEmpty() == true)) { reconnect = null; picker.launch(platform.ports.pickerStarts.gbGamesStart(romFolders)) }
        }
    }
}

/** The folder picker for a Game Boy folder: read only, the grant kept, the folder added to the list. */
@Composable
private fun rememberGbFolderPicker(previous: String? = null, onAdded: () -> Unit): com.joeysretro.joey64.launcher.files.PickLauncher {
    val platform = com.joeysretro.joey64.launcher.host.LocalPlatform.current!!
    val scope = rememberCoroutineScope()
    val landing = LocalFocusLanding.current
    return rememberFolderPicker(needWrite = true) { ref ->
        landing?.arm()
        val uri = ref?.value ?: return@rememberFolderPicker
        scope.launch {
            val hadGrant = platform.storage.stillReadable(uri)
            val readable = withContext(Dispatchers.IO) {
                try {
                    platform.storage.keep(uri, write = false)
                    platform.storage.readableNow(uri)
                } catch (_: Exception) { false }
            }
            SettingsStore(platform.dirs).addGbFolder(uri, previous, readable)
            if (!readable) {
                if (!hadGrant) platform.storage.releaseIfUnused(uri)
                platform.toast(platform.words.get(Str.tpak_cant_read))
                return@launch
            }
            if (previous != null && previous != uri) platform.storage.releaseIfUnused(previous)
            lastGameBoyScan = null
            JLog.i("Joey64GameBoy", "Game Boy folder added")
            onAdded()
        }
    }
}

/** The last Game Boy scan in this process: the lists open with it while a new one runs. */
@Volatile private var lastGameBoyScan: GameBoyFiles.Scan? = null

/** Scans the ROM folders and the Game Boy folders, off the main thread. */
private suspend fun scanGameBoy(platform: com.joeysretro.joey64.launcher.host.JoeyPlatform): GameBoyFiles.Scan {
    val s = SettingsStore(platform.dirs).settings.first()
    return withContext(Dispatchers.IO) {
        GameBoyFiles.scan(platform, s.romFolders.sorted(), s.gbFolders.sorted())
    }
}

/** "SD card › ROMs": a picked folder, with its storage. */
private fun placeLabel(platform: com.joeysretro.joey64.launcher.host.JoeyPlatform, words: Words, tree: String): String = try {
    platform.storage.folderName(tree).let { (listOf(it.place) + it.folders).joinToString(" › ") }
} catch (e: Exception) { words.get(Str.tpak_picked_folder) }

/** "RetroArch › saves › Gambatte": where a found file is, without its storage. */
private fun pathLabel(platform: com.joeysretro.joey64.launcher.host.JoeyPlatform, words: Words, from: GameBoyFiles.From): String = try {
    val f = platform.storage.folderName(from.tree)
    (f.folders + listOfNotNull(from.sub.ifEmpty { null })).ifEmpty { listOf(f.place) }.joinToString(" › ")
} catch (e: Exception) { words.get(Str.tpak_picked_folder) }

/** "SD card › ROMs › gb and gbc": the folders [shown] came from. */
private fun fromLabel(platform: com.joeysretro.joey64.launcher.host.JoeyPlatform, words: Words, scan: GameBoyFiles.Scan, shown: List<GbFound>): String =
    shown.mapNotNull { scan.from[it.uri] }.groupBy { it.tree }.entries.joinToString("; ") { (tree, froms) ->
        val subs = froms.map { it.sub }.filter { it.isNotEmpty() }.distinct().sortedWith(String.CASE_INSENSITIVE_ORDER)
        placeLabel(platform, words, tree) + if (subs.isEmpty()) "" else " › " + andList(words, subs)
    }.ifEmpty { words.get(Str.tpak_your_folders) }

/** "Games: 94, in its gb and gbc folders" / "Saves: in its Gambatte and mGBA folders". */
private fun placeDetail(words: Words, p: GameBoyFiles.Place?): String = when {
    p == null -> words.get(Str.tpak_looking)
    !p.readable -> words.get(Str.tpak_cant_read)
    p.games > 0 -> if (p.gameFolders.isEmpty()) words.get(Str.tpak_games_n, p.games) else words.get(Str.tpak_games_in, p.games, andList(words, p.gameFolders))
    p.saves > 0 -> if (p.saveFolders.isEmpty()) words.get(Str.tpak_saves_n, p.saves) else words.get(Str.tpak_saves_in, andList(words, p.saveFolders))
    else -> words.get(Str.tpak_nothing_found)
}

/** "a", "a and b", "a, b and c". */
private fun andList(words: Words, items: List<String>): String =
    if (items.size <= 1) items.joinToString() else items.dropLast(1).joinToString(", ") + words.get(Str.controls_list_and) + items.last()

@Composable
private fun TickMark() {
    Icon(resPainter(Drawables.ic_tick), contentDescription = resString(Str.controls_chosen), tint = JoeyTheme.colors.gold, modifier = Modifier.size(18.dp))
}

/**
 * Choose a file through the picker seam; a file that isn't a Game Boy game (or save) is left out, and the row says so under
 * it (code audit 3, p2 L11: the popup looked as if nothing happened).
 */
@Composable
private fun ChooseFileRow(games: Boolean, onPicked: (GbFound) -> Unit) {
    val platform = com.joeysretro.joey64.launcher.host.LocalPlatform.current!!
    var wrong by remember { mutableStateOf<String?>(null) }
    val picker = rememberFilePicker(FileFilter(listOf("*/*"), setOf("gb", "gbc", "sav", "srm", "zip"))) { ref ->
        val uri = ref?.value ?: return@rememberFilePicker
        val name = GameBoyFiles.nameOf(platform, uri) ?: return@rememberFilePicker
        if (if (games) !GameBoyFiles.isGame(name) else !GameBoyFiles.isSave(name)) {
            JLog.w("Joey64GameBoy", "picked $name: not a Game Boy ${if (games) "game" else "save"}")
            wrong = name
            return@rememberFilePicker
        }
        wrong = null
        try { platform.storage.keep(uri, write = false) }
        catch (e: Exception) { JLog.w("Joey64GameBoy", "no lasting permission for $name: $e") }
        onPicked(GbFound(uri, name))
    }
    JoeyRow(resString(Str.tpak_choose_file), detail = wrong?.let { resString(if (games) Str.tpak_not_gb_game else Str.tpak_not_gb_save, it) }, detailWarn = true) { picker.launch() }
}
