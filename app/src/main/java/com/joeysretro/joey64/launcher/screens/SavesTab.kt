package com.joeysretro.joey64.launcher.screens

import com.joeysretro.joey64.launcher.storage.openFd
import com.joeysretro.joey64.launcher.storage.of
import com.joeysretro.joey64.launcher.storage.treeUri
import com.joeysretro.joey64.launcher.storage.current
import com.joeysretro.joey64.launcher.components.PickerTick

import com.joeysretro.joey64.launcher.files.FileFilter
import com.joeysretro.joey64.launcher.files.rememberFilePicker
import com.joeysretro.joey64.launcher.files.rememberFolderPicker
import com.joeysretro.joey64.launcher.files.rememberSaveFilePicker

import com.joeysretro.joey64.Plurals
import com.joeysretro.joey64.Str
import com.joeysretro.joey64.launcher.components.TwoColumns
import android.net.Uri
import androidx.compose.foundation.focusGroup
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.focusRestorer
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.core.net.toUri
import com.joeysretro.joey64.JLog
import com.joeysretro.joey64.R
import com.joeysretro.joey64.launcher.text.Words
import com.joeysretro.joey64.launcher.text.rememberWords
import com.joeysretro.joey64.launcher.text.resString
import com.joeysretro.joey64.launcher.components.DescriptionLine
import com.joeysretro.joey64.launcher.components.Hint
import com.joeysretro.joey64.launcher.components.JoeyDialog
import com.joeysretro.joey64.launcher.components.JoeyRow
import com.joeysretro.joey64.launcher.components.LocalFocusLanding
import com.joeysretro.joey64.launcher.components.PopupDivider
import com.joeysretro.joey64.launcher.components.PopupTitle
import com.joeysretro.joey64.launcher.components.PopupWarnNote
import com.joeysretro.joey64.launcher.components.SectionLabel
import com.joeysretro.joey64.launcher.components.initialFocus
import com.joeysretro.joey64.launcher.settings.SettingsStore
import com.joeysretro.joey64.launcher.storage.DataFolder
import com.joeysretro.joey64.launcher.storage.DataFolderMove
import com.joeysretro.joey64.launcher.storage.DataFolders
import com.joeysretro.joey64.launcher.storage.DataMover
import com.joeysretro.joey64.launcher.storage.FolderNames
import com.joeysretro.joey64.launcher.storage.RomFolders
import com.joeysretro.joey64.launcher.storage.SaveTransfer
import com.joeysretro.joey64.saves.AppBackup
import com.joeysretro.joey64.saves.ManualArchive
import com.joeysretro.joey64.saves.BackupChoice
import com.joeysretro.joey64.saves.BackupInfo
import com.joeysretro.joey64.saves.BackupPart
import com.joeysretro.joey64.saves.BackupWhen
import com.joeysretro.joey64.saves.ContinueFrom
import com.joeysretro.joey64.saves.ContinueOnPlay
import com.joeysretro.joey64.saves.SavesOptions
import com.joeysretro.joey64.saves.SavesStore
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * Settings › Saves (approved Saves mockup, 2026-11-07: scratchpad build_saves.py), the same for every
 * game. Left: Save on quit, Continue on Play, Quit saves to keep; Back up saves (save RAM copies in
 * `backups/`). Right: Back up Joey64 and Restore a backup (a .zip, [AppBackup]), Import from RetroArch
 * (the first-run pages again, [onImport]), Import from M64Plus FZ ([onFzImport], approved mockup 2026-11-13), Data folder ([DataFolders]); Advanced: Recovery state.
 * A row that's working shows how far it is as its value, then what came of it.
 */
@Composable
fun SavesTab(onHints: (List<Hint>) -> Unit, onImport: () -> Unit, modifier: Modifier = Modifier, startRow: String = "quit",
             /** A row is working (a backup, restore or move): Settings holds Start: Reset tab meanwhile. */
             onBusy: (Boolean) -> Unit = {}, onFzImport: () -> Unit = {}) {
    val context = LocalContext.current
    val words = rememberWords()
    val landing = LocalFocusLanding.current
    val scope = rememberCoroutineScope()
    val store = remember { SavesStore(java.io.File(context.filesDir, SavesStore.DIR)) }
    var o by remember { mutableStateOf(store.read()) }
    var focused by remember { mutableStateOf(startRow) }
    var popup by remember { mutableStateOf<String?>(null) }
    // A row's progress or outcome ("Saved · 120 files"), by row key.
    var status by remember { mutableStateOf<Pair<String, String>?>(null) }
    // The row in [status] is still working (a backup, restore or move), whatever its text says (it's translated).
    var working by remember { mutableStateOf(false) }
    var backupParts by remember { mutableStateOf(BackupChoice.Everything.parts) }
    var restoring by remember { mutableStateOf<Pair<Uri, BackupInfo>?>(null) }
    var folderTree by remember { mutableStateOf(DataFolders.treeUri(context)) }
    // What the last move did that the row's value can't say: the description line shows it while Data folder has focus, until the tab closes.
    var folderNote by remember { mutableStateOf<String?>(null) }
    val busy = status != null && working

    fun set(next: SavesOptions) { store.save(next); o = next }
    fun show(row: String, text: String, busy: Boolean = false) { status = row to text; working = busy }

    // A move runs on its own (code audit 3, M5: leaving this tab mid-move cut it off half done), so coming back shows it.
    val move by DataFolderMove.state.collectAsState()
    LaunchedEffect(move) {
        when (move) {
            is DataFolderMove.State.Moving -> show("folder", words.get(Str.saves_moving_busy), busy = true)
            is DataFolderMove.State.Done -> DataFolderMove.take()?.let { d ->
                folderTree = DataFolders.treeUri(context)
                show("folder", moveText(words, d.outcome))
                folderNote = moveNote(words, d.outcome)
            }
            else -> {}
        }
    }

    val createZip = rememberSaveFilePicker("application/zip", { AppBackup.fileName() }) { ref ->
        landing?.arm()
        val uri = ref?.value?.toUri() ?: return@rememberSaveFilePicker
        show("backup", words.get(Str.saves_backing_up_busy), busy = true)
        scope.launch {
            val n = withContext(Dispatchers.IO) {
                try {
                    ManualArchive.prepare(backupParts) { SaveTransfer.prepare(com.joeysretro.joey64.platform.AndroidJoeyPlatform(context)) }
                    ManualArchive.export(context.cacheDir, { context.contentResolver.openOutputStream(uri, "wt") }) { out ->
                        AppBackup.write(context, DataFolders.current(context).space, backupParts, out) { k -> if (k % 20 == 0) show("backup", words.get(Str.saves_backing_up_files_busy, k), busy = true) }
                    }
                } catch (e: Exception) { JLog.e(TAG, "backup failed: $e"); null }
            }
            show("backup", if (n == null) words.get(Str.saves_backup_failed) else words.get(Str.saves_backup_saved, n))
        }
    }
    val openZip = rememberFilePicker(FileFilter(listOf("application/zip", "application/octet-stream"), setOf("zip"))) { ref ->
        landing?.arm()
        val uri = ref?.value?.toUri() ?: return@rememberFilePicker
        scope.launch {
            val info = withContext(Dispatchers.IO) { try { context.contentResolver.openInputStream(uri)?.use { AppBackup.info(it) } } catch (e: Exception) { null } }
            if (info == null) show("restore", words.get(Str.saves_not_a_backup)) else { restoring = uri to info; popup = "restore" }
        }
    }
    val pickFolder = rememberFolderPicker(needWrite = true) { ref ->
        landing?.arm()
        val tree = ref?.value ?: return@rememberFolderPicker
        DataFolderMove.start(com.joeysretro.joey64.platform.AndroidJoeyPlatform(context), tree)
    }

    LaunchedEffect(busy) { onBusy(busy) }
    val hBack = resString(Str.hint_back)
    val hints = if (busy && status?.first == focused) listOf(Hint("B", hBack)) else listOf(Hint("A", resString(Str.hint_change)), Hint("B", hBack))
    // One list with the panel beside it (approved 2026-11-11).
    val panel = com.joeysretro.joey64.launcher.components.rememberListPanel()
    val (title, text) = describe(words, focused, o).let { d -> folderNote?.takeIf { focused == "folder" }?.let { d.first to it } ?: d }
    fun <T> pick(all: List<T>, cur: T, label: (T) -> String, detail: (T) -> String?, set: (T) -> Unit) =
        com.joeysretro.joey64.launcher.components.PanelInfo(title, text,
            all.map { com.joeysretro.joey64.launcher.components.PanelChoice(label(it), detail(it), it == cur) }) { i -> set(all[i]) }
    val info = when (focused) {
        "cont" -> pick(ContinueOnPlay.entries, o.continueOnPlay, { words.get(it.label) }, { words.get(it.detail) }) { set(o.copy(continueOnPlay = it)) }
        "cfrom" -> pick(ContinueFrom.entries, o.continueFrom, { words.get(it.label) }, { words.get(it.detail) }) { set(o.copy(continueFrom = it)) }
        "keep" -> pick(SavesOptions.QUIT_SAVES, o.quitSaves, { "$it" }, { if (it == 1) words.get(Str.saves_keep_one_detail) else null }) { set(o.copy(quitSaves = it)) }
        "rec" -> pick(SavesOptions.RECOVERY_MINUTES, o.recoveryMinutes, { recoveryLabel(words, it) }, { null }) { set(o.copy(recoveryMinutes = it)) }
        "bk" -> com.joeysretro.joey64.launcher.components.PanelInfo(title, text,
            lines = listOf(words.get(Str.saves_line_when) to words.get(o.backups.label), words.get(Str.saves_copies_to_keep) to "${o.backupsKeep}"))
        "fzimport" -> com.joeysretro.joey64.launcher.components.PanelInfo(title, text, lines = fzLastImport(context, words))
        else -> com.joeysretro.joey64.launcher.components.PanelInfo(title, text)
    }

    com.joeysretro.joey64.launcher.components.ListPanel(panel, info, hints, onHints, modifier) {
        @Composable
        // Focus lands back on the row that was in use (after Android's file and folder pickers too).
        fun row(key: String, label: String, value: String, open: () -> Unit) =
            JoeyRow(label, Modifier.initialFocus(key == focused), value = status?.takeIf { it.first == key }?.second ?: value,
                sideways = true, onFocused = { if (it) focused = key }) { if (!busy) open() }
        run {
            val opens = resString(Str.saves_value_opens)
            fun more(v: String) = words.get(Str.saves_value_more, v)
            SectionLabel(resString(Str.saves_section_quit))
            row("quit", resString(Str.saves_row_auto_state), if (o.saveOnQuit) resString(Str.common_on) else resString(Str.common_off)) { set(o.copy(saveOnQuit = !o.saveOnQuit)) }
            row("cont", resString(Str.saves_row_continue), more(words.get(o.continueOnPlay.label))) { if (!panel.enter()) popup = "cont" }
            // Only with Always (approved mockup mock_continuefrom_a.png).
            if (o.continueOnPlay == ContinueOnPlay.Always)
                row("cfrom", resString(Str.saves_row_continue_from), more(words.get(o.continueFrom.label))) { if (!panel.enter()) popup = "cfrom" }
            row("keep", resString(Str.saves_row_keep), more("${o.quitSaves}")) { if (!panel.enter()) popup = "keep" }
            // Approved slotinc mockup 2026-12-14: A turns it on and off; Save states to keep greyed while it's off.
            SectionLabel(resString(Str.saves_section_states))
            row("inc", resString(Str.saves_row_increment), if (o.increment) resString(Str.common_on) else resString(Str.common_off)) { set(o.copy(increment = !o.increment)) }
            JoeyRow(resString(Str.saves_row_increment_keep), Modifier.initialFocus(focused == "inckeep").padding(start = 16.dp),
                value = incKeepLabel(words, o.incrementKeep) + if (o.increment) "  ›" else "", enabled = o.increment, sideways = true,
                onFocused = { if (it) focused = "inckeep" }) { if (!busy && o.increment) popup = "inckeep" }
            SectionLabel(resString(Str.saves_section_backups))
            row("bk", resString(Str.saves_row_back_up_saves), more(words.get(o.backups.label))) { popup = "bk" }
            SectionLabel(resString(Str.saves_section_data))
            row("backup", resString(Str.saves_row_back_up_joey64), opens) { popup = "backup" }
            row("restore", resString(Str.saves_row_restore), opens) { openZip.launch() }
            row("import", resString(Str.saves_row_import_ra), opens) { onImport() }
            row("fzimport", resString(Str.saves_row_import_fz), opens) { onFzImport() }
            row("folder", resString(Str.saves_row_data_folder), more(folderLabel(context, words, folderTree))) { popup = "folder" }
            SectionLabel(resString(Str.saves_section_advanced))
            row("rec", resString(Str.saves_row_recovery), more(recoveryLabel(words, o.recoveryMinutes))) { if (!panel.enter()) popup = "rec" }
        }
    }

    val close = { popup = null }
    when (popup) {
        "cont" -> ChoiceList(resString(Str.saves_row_continue), ContinueOnPlay.entries.map { Triple(words.get(it.label), words.get(it.detail), it == o.continueOnPlay) }, close,
            sub = resString(Str.saves_continue_popup_note)) { set(o.copy(continueOnPlay = ContinueOnPlay.entries[it])); popup = null }
        "cfrom" -> ChoiceList(resString(Str.saves_row_continue_from), ContinueFrom.entries.map { Triple(words.get(it.label), words.get(it.detail), it == o.continueFrom) }, close) {
            set(o.copy(continueFrom = ContinueFrom.entries[it])); popup = null }
        "inckeep" -> IncrementKeepPopup(o.incrementKeep, close) { set(o.copy(incrementKeep = it)) }
        "keep" -> ChoiceList(resString(Str.saves_row_keep), SavesOptions.QUIT_SAVES.map { Triple("$it", if (it == 1) words.get(Str.saves_keep_one_detail) else null, it == o.quitSaves) }, close,
            sub = resString(Str.saves_keep_popup_note)) { set(o.copy(quitSaves = SavesOptions.QUIT_SAVES[it])); popup = null }
        // Copies to keep's B or pick comes back to its row ("bkback", A8 2026-11-12; it landed on On start).
        "bk", "bkback" -> BackupsPopup(o, popup == "bkback", close, { set(o.copy(backups = it)); popup = null }) { popup = "bkkeep" }
        "bkkeep" -> ChoiceList(resString(Str.saves_copies_to_keep), SavesOptions.BACKUPS_KEEP.map { Triple("$it", null, it == o.backupsKeep) }, { popup = "bkback" },
            sub = resString(Str.saves_copies_popup_note)) { set(o.copy(backupsKeep = SavesOptions.BACKUPS_KEEP[it])); popup = "bkback" }
        "rec" -> ChoiceList(resString(Str.saves_row_recovery), SavesOptions.RECOVERY_MINUTES.map { Triple(recoveryLabel(words, it), null, it == o.recoveryMinutes) }, close,
            sub = resString(Str.saves_recovery_popup_note)) { set(o.copy(recoveryMinutes = SavesOptions.RECOVERY_MINUTES[it])); popup = null }
        "backup" -> ChoiceList(resString(Str.saves_row_back_up_joey64), BackupChoice.entries.map { Triple(words.get(it.label), words.get(it.detail), false) }, close,
            sub = resString(Str.saves_back_up_popup_note, AppBackup.fileName())) {
            backupParts = BackupChoice.entries[it].parts; popup = null
            createZip.launch()
        }
        "restore" -> restoring?.let { (uri, info) ->
            RestorePopup(info, { popup = null; restoring = null }) { parts ->
                popup = null; restoring = null
                show("restore", words.get(Str.saves_restoring_busy), busy = true)
                scope.launch {
                    val n = withContext(Dispatchers.IO) {
                        try {
                            ManualArchive.prepare(parts) { SaveTransfer.prepare(com.joeysretro.joey64.platform.AndroidJoeyPlatform(context)) }
                            ManualArchive.restore(context.cacheDir, info, { context.contentResolver.openInputStream(uri) }, parts) {
                                AppBackup.restore(context, DataFolders.current(context).space, parts, it)
                            }
                        }
                        catch (e: Exception) { JLog.e(TAG, "restore failed: $e"); null }
                    }
                    o = store.read()
                    // A restored Settings part brings the library lists in: the library reads them again (settings audit L2).
                    if (n != null && com.joeysretro.joey64.saves.BackupPart.Settings in parts) com.joeysretro.joey64.saves.SettingsMirror.broughtIn.value++
                    show("restore", if (n == null) words.get(Str.saves_restore_failed) else words.get(Str.saves_restored, n))
                }
            }
        }
        "folder" -> FolderPopup(folderTree == null, close) { pick ->
            popup = null
            if (pick) pickFolder.launch(folderTree)
            else if (folderTree != null) DataFolderMove.start(com.joeysretro.joey64.platform.AndroidJoeyPlatform(context), null)
        }
    }
}

private const val TAG = "Joey64SavesTab"

private fun recoveryLabel(words: Words, min: Int) = if (min == 0) words.get(Str.common_off) else words.get(Str.saves_recovery_every, min)

private fun folderLabel(context: android.content.Context, words: Words, tree: String?): String =
    if (tree == null) words.get(Str.saves_app_storage) else try { FolderNames.of(context, tree.toUri()).folders.lastOrNull() ?: FolderNames.of(context, tree.toUri()).place } catch (e: Exception) { words.get(Str.saves_picked_folder) }

/** The Data folder row's value after a move. A file that couldn't be moved stays where it was, and the row says how many. */
private fun moveText(words: Words, o: DataFolderMove.Outcome): String = when (o) {
    is DataFolderMove.Outcome.InPlay -> words.get(Str.saves_move_in_play)
    is DataFolderMove.Outcome.Unchanged -> words.get(Str.saves_move_unchanged)
    is DataFolderMove.Outcome.Failed -> words.get(Str.saves_move_failed)
    is DataFolderMove.Outcome.OldUnreadable -> words.get(Str.saves_move_switched)
    is DataFolderMove.Outcome.Moved -> {
        val r = o.result
        val left = r.conflicts.size + r.failed.size
        when {
            left > 0 -> words.get(Str.saves_move_left_behind, left)
            r.keptAside > 0 -> words.plural(Plurals.saves_move_kept_aside, r.keptAside, r.keptAside)
            else -> words.get(Str.saves_move_moved, r.moved + r.alreadyThere)
        }
    }
}

/** What the row's value leaves out, for the description line: saves kept aside (code audit 3, H1), an old folder that couldn't be read (M4). */
private fun moveNote(words: Words, o: DataFolderMove.Outcome): String? = when (o) {
    is DataFolderMove.Outcome.OldUnreadable -> words.get(Str.saves_move_old_unreadable_note)
    is DataFolderMove.Outcome.Moved -> o.result.keptAside.takeIf { it > 0 }?.let { n -> words.plural(Plurals.saves_move_kept_aside_note, n, n) }
    else -> null
}

private fun describe(words: Words, row: String, o: SavesOptions): Pair<String, String> = when (row) {
    "quit" -> words.get(Str.saves_row_auto_state) to words.get(if (o.saveOnQuit) Str.saves_auto_state_on_help else Str.saves_auto_state_off_help)
    "cont" -> words.get(Str.saves_row_continue) to words.get(Str.saves_continue_help)
    "cfrom" -> words.get(Str.saves_row_continue_from) to words.get(Str.saves_continue_from_help)
    "keep" -> words.get(Str.saves_row_keep) to words.get(Str.saves_keep_help)
    "inc" -> words.get(Str.saves_row_increment) to words.get(if (o.increment) Str.saves_increment_on_help else Str.saves_increment_off_help)
    "inckeep" -> words.get(Str.saves_row_increment_keep) to when {
        !o.increment -> words.get(Str.saves_increment_keep_help) + "\n\n" + words.get(Str.saves_increment_keep_off)
        o.incrementKeep == 0 -> words.get(Str.saves_increment_keep_help)
        else -> words.get(Str.saves_increment_keep_n_help, o.incrementKeep)
    }
    "bk" -> words.get(Str.saves_row_back_up_saves) to words.get(Str.saves_back_up_saves_help, o.backupsKeep)
    "backup" -> words.get(Str.saves_row_back_up_joey64) to words.get(Str.saves_back_up_joey64_help)
    "restore" -> words.get(Str.saves_row_restore) to words.get(Str.saves_restore_help)
    "import" -> words.get(Str.saves_row_import_ra) to words.get(Str.saves_import_ra_help)
    "fzimport" -> words.get(Str.saves_row_import_fz) to words.get(Str.saves_import_fz_help)
    "folder" -> words.get(Str.saves_row_data_folder) to words.get(Str.saves_data_folder_help)
    else -> words.get(Str.saves_row_recovery) to words.get(Str.saves_recovery_help)
}

/** The FZ import panel's lines (approved mockup 2026-11-13 screen 7): when the last one was and what it copied; none before one. */
private fun fzLastImport(context: android.content.Context, words: Words): List<Pair<String, String>> {
    val last = com.joeysretro.joey64.launcher.FzImportModel.lastImport(com.joeysretro.joey64.platform.AndroidJoeyPlatform(context)) ?: return emptyList()
    val when_ = com.joeysretro.joey64.launcher.library.ImportText.date(words, last.at, System.currentTimeMillis(), java.time.ZoneId.systemDefault(),
        android.text.format.DateFormat.is24HourFormat(context), false)
    return listOf(words.get(Str.saves_line_last_import) to when_,
        words.get(Str.saves_line_copied) to com.joeysretro.joey64.launcher.library.ImportText.counts(words, last.saves, last.states).ifEmpty { words.get(Str.saves_nothing) })
}

/** Back up saves (mockup screen 6): On start, Daily, Off, then Copies to keep. */
@Composable
private fun BackupsPopup(o: SavesOptions, fromKeep: Boolean, onDismiss: () -> Unit, onPick: (BackupWhen) -> Unit, onKeep: () -> Unit) {
    JoeyDialog(onDismiss = onDismiss, hints = listOf(Hint("A", resString(Str.hint_select)), Hint("B", resString(Str.hint_close))), width = 470.dp) {
        Column {
            PopupTitle(resString(Str.saves_row_back_up_saves), resString(Str.saves_backups_popup_note))
            for (w in BackupWhen.entries) JoeyRow(resString(w.label), Modifier.initialFocus(!fromKeep && w == o.backups), detail = resString(w.detail).ifEmpty { null },
                trailing = if (w == o.backups) { _ -> PickerTick() } else null) { onPick(w) }
            PopupDivider()
            JoeyRow(resString(Str.saves_copies_to_keep), Modifier.initialFocus(fromKeep), value = resString(Str.saves_value_more, "${o.backupsKeep}"),
                detail = resString(Str.saves_copies_detail), onClick = onKeep)
        }
    }
}

/** Restore a backup (mockup screen 8): what's in it, then Everything in it / Saves only / Settings only (the parts it has). */
@Composable
private fun RestorePopup(info: BackupInfo, onDismiss: () -> Unit, onPick: (Set<BackupPart>) -> Unit) {
    val made = java.text.SimpleDateFormat("yyyy-MM-dd HHmm", java.util.Locale.US).format(java.util.Date(info.madeAt))
    val words = rememberWords()
    val has = buildList {
        if (BackupPart.Saves in info.parts) {
            add(words.plural(Plurals.saves_restore_saves, info.saves, info.saves))
            add(words.plural(Plurals.saves_restore_states, info.states, info.states))
        }
        if (BackupPart.Screenshots in info.parts) add(words.plural(Plurals.saves_restore_screenshots, info.screenshots, info.screenshots))
        if (BackupPart.Settings in info.parts) add(words.get(Str.saves_restore_settings))
    }.joinToString(words.get(Str.saves_list_separator))
    JoeyDialog(onDismiss = onDismiss, hints = listOf(Hint("A", resString(Str.hint_select)), Hint("B", resString(Str.hint_close))), width = 470.dp) {
        Column {
            PopupTitle(resString(Str.saves_row_restore), resString(Str.saves_restore_popup_note, made, has))
            JoeyRow(resString(Str.saves_restore_everything), Modifier.initialFocus()) { onPick(info.parts) }
            // A backup of one part has only "Everything in it".
            val mixed = BackupPart.Settings in info.parts && BackupPart.Saves in info.parts
            // Saves only: in-game saves and states (mockup screen 7), not screenshots.
            if (mixed) JoeyRow(resString(Str.saves_restore_saves_only)) { onPick(setOf(BackupPart.Saves)) }
            if (mixed) JoeyRow(resString(Str.saves_restore_settings_only)) { onPick(setOf(BackupPart.Settings)) }
            PopupWarnNote(resString(Str.saves_restore_warn))
        }
    }
}

/** Data folder (mockup screen 10): Joey64's own, or Pick a folder (Android's folder picker). [onPick] true = Pick a folder. */
@Composable
private fun FolderPopup(own: Boolean, onDismiss: () -> Unit, onPick: (Boolean) -> Unit) {
    JoeyDialog(onDismiss = onDismiss, hints = listOf(Hint("A", resString(Str.hint_select)), Hint("B", resString(Str.hint_close))), width = 470.dp) {
        Column {
            PopupTitle(resString(Str.saves_row_data_folder), resString(Str.saves_folder_popup_note))
            JoeyRow(resString(Str.saves_app_storage), Modifier.initialFocus(own), detail = resString(Str.saves_app_storage_detail),
                trailing = if (own) { _ -> PickerTick() } else null) { onPick(false) }
            JoeyRow(resString(Str.saves_pick_a_folder), Modifier.initialFocus(!own), value = resString(Str.saves_value_opens), detail = resString(Str.saves_pick_a_folder_detail),
                trailing = if (!own) { _ -> PickerTick() } else null) { onPick(true) }
        }
    }
}

private fun incKeepLabel(words: Words, n: Int) = if (n == 0) words.get(Str.saves_increment_unlimited) else "$n"

/**
 * Save states to keep's picker (approved slotinc mockup 2026-12-14, screen 3): 0-999, ◀ ▶ by 1, L1 / R1 by 10 (held keeps
 * going: key repeats), A done. Each step is saved as it changes.
 */
@Composable
private fun IncrementKeepPopup(start: Int, onDone: () -> Unit, onSet: (Int) -> Unit) {
    val words = rememberWords()
    var n by remember { mutableStateOf(start) }
    fun step(by: Int) { n = (n + by).coerceIn(0, SavesOptions.INCREMENT_KEEP_MAX); onSet(n) }
    JoeyDialog(onDismiss = onDone, hints = listOf(Hint("◀▶", resString(Str.hint_change)), Hint("L1 R1", resString(Str.hint_by_ten)),
        Hint("A", resString(Str.hint_done)), Hint("B", resString(Str.hint_back))), width = 470.dp) {
        Column {
            PopupTitle(resString(Str.saves_row_increment_keep), resString(Str.saves_increment_keep_sub))
            JoeyRow(resString(Str.saves_row_increment_keep), Modifier.initialFocus().onPreviewKeyEvent { e ->
                val k = e.nativeKeyEvent
                val by = when (k.keyCode) {
                    android.view.KeyEvent.KEYCODE_DPAD_LEFT -> -1; android.view.KeyEvent.KEYCODE_DPAD_RIGHT -> 1
                    android.view.KeyEvent.KEYCODE_BUTTON_L1 -> -10; android.view.KeyEvent.KEYCODE_BUTTON_R1 -> 10
                    else -> 0
                }
                if (by == 0) return@onPreviewKeyEvent false
                if (k.action == android.view.KeyEvent.ACTION_DOWN) step(by)
                true
            }, value = "◀ " + incKeepLabel(words, n) + " ▶", sideways = true) { onDone() }
            androidx.compose.material3.Text(if (n == 0) words.get(Str.saves_increment_keep_note_all) else words.get(Str.saves_increment_keep_note_n, n),
                Modifier.padding(start = 12.dp, end = 12.dp, top = 8.dp, bottom = 4.dp),
                style = com.joeysretro.joey64.launcher.theme.JoeyTheme.type.label, color = com.joeysretro.joey64.launcher.theme.JoeyTheme.colors.textDim)
        }
    }
}
