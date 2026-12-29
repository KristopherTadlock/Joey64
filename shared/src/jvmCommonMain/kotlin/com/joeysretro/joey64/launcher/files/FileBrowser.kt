package com.joeysretro.joey64.launcher.files

import androidx.compose.foundation.gestures.animateScrollBy
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.dp
import com.joeysretro.joey64.Str
import com.joeysretro.joey64.launcher.components.ControllerTextField
import com.joeysretro.joey64.launcher.components.Hint
import com.joeysretro.joey64.launcher.components.JoeyDialog
import com.joeysretro.joey64.launcher.components.JoeyRow
import com.joeysretro.joey64.launcher.components.LocalFocusLanding
import com.joeysretro.joey64.launcher.components.PopupNote
import com.joeysretro.joey64.launcher.components.PopupTitle
import com.joeysretro.joey64.launcher.components.PopupWarnNote
import com.joeysretro.joey64.launcher.components.RowTag
import com.joeysretro.joey64.launcher.components.initialFocus
import com.joeysretro.joey64.launcher.text.resString
import com.joeysretro.joey64.launcher.theme.JoeyTheme
import com.joeysretro.joey64.platform.PadKey
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * Item 6 section 7.5: the folder and file browser, a full-screen
 * [JoeyDialog] so it is its own layer with its own card host, contains
 * focus, and B steps out of it like any page. Listing runs on
 * Dispatchers.IO and is cancelled when the user moves on; a slow card
 * shows "Looking..." after 300 ms.
 */
@Composable
fun FileBrowser(request: PickRequest, roots: List<StorageRoot>, startFolder: String?) {
    val scope = rememberCoroutineScope()
    val model = remember(request) {
        BrowserModel(request.mode, request.needWrite, request.filter, roots, start = startFolder)
    }
    var revision by remember { mutableIntStateOf(0) }
    var looking by remember { mutableStateOf(false) }
    var saveName by remember { mutableStateOf(request.suggestedName ?: "") }
    var replaceAsk by remember { mutableStateOf<BrowserModel.SaveTarget?>(null) }
    val scroll = rememberScrollState()
    val pagePx = with(LocalDensity.current) { 320.dp.toPx() }

    var refreshJob by remember { mutableStateOf<kotlinx.coroutines.Job?>(null) }
    fun refresh() {
        refreshJob?.cancel()
        refreshJob = scope.launch {
            val slow = launch { delay(300); looking = true }
            withContext(Dispatchers.IO) { model.refresh() }
            slow.cancel()
            looking = false
            revision++
        }
    }
    LaunchedEffect(request) { refresh() }

    fun done(ref: PickedRef?) = request.onResult(ref)
    fun useFolder() {
        when (val state = model.useFolderState()) {
            is BrowserModel.UseState.Enabled -> done(state.ref)
            is BrowserModel.UseState.Disabled -> Unit
        }
    }
    fun back() {
        if (!model.up()) done(null) else refresh()
    }

    val title = request.title ?: resString(
        when (request.mode) {
            PickMode.Folder -> Str.browser_choose_folder
            PickMode.File -> Str.browser_choose_file
            PickMode.Save -> Str.browser_save_here_title
        },
    )
    JoeyDialog(
        onDismiss = { back() },
        hints = listOf(
            Hint("A", resString(Str.hint_pick)),
            Hint("B", resString(Str.hint_back)),
        ),
        fullScreen = true,
        onOptions = if (request.mode == PickMode.Folder) ({ useFolder() }) else null,
        onPadButton = { code ->
            when (code) {
                PadKey.BUTTON_L2 -> scope.launch { scroll.animateScrollBy(-pagePx) }
                PadKey.BUTTON_R2 -> scope.launch { scroll.animateScrollBy(pagePx) }
            }
        },
    ) {
        revision // read: redraw after each listing
        // Another folder's rows: the one that had focus may be gone, so focus lands on the first again.
        val landing = LocalFocusLanding.current
        LaunchedEffect(revision) { if (revision > 1) landing?.arm() }
        Column(Modifier.fillMaxSize().padding(horizontal = 12.dp, vertical = 8.dp)) {
            PopupTitle(title, model.breadcrumb().joinToString(" › ").ifEmpty { null })
            Column(Modifier.weight(1f).verticalScroll(scroll)) {
                if (looking) PopupNote(resString(Str.library_tab_looking))
                if (model.unreadable) PopupWarnNote(resString(Str.browser_unreadable))
                if (request.mode == PickMode.Folder && !model.atRoots) {
                    val state = model.useFolderState()
                    JoeyRow(
                        resString(Str.browser_use_folder),
                        Modifier.initialFocus(true),
                        enabled = state is BrowserModel.UseState.Enabled,
                    ) { useFolder() }
                    if (state is BrowserModel.UseState.Disabled &&
                        state.reason == BrowserModel.Reason.ReadOnly
                    ) {
                        PopupWarnNote(resString(Str.browser_read_only_note))
                    }
                }
                if (!model.atRoots) {
                    JoeyRow("..", Modifier.initialFocus(request.mode != PickMode.Folder)) { back() }
                }
                for ((index, entry) in model.entries.withIndex()) {
                    val dimmed = !entry.readable || (request.mode == PickMode.Folder && !entry.isFolder)
                    JoeyRow(
                        entry.name,
                        Modifier.initialFocus(model.atRoots && index == 0),
                        enabled = !dimmed,
                        trailing = if (!entry.writable) {
                            { _ -> RowTag(resString(Str.browser_read_only), JoeyTheme.colors.warn, JoeyTheme.colors.warnBg) }
                        } else null,
                    ) {
                        when {
                            entry.isFolder -> if (model.open(entry)) refresh()
                            request.mode == PickMode.File -> model.pickFile(entry)?.let { done(it) }
                            else -> Unit
                        }
                    }
                }
                if (request.mode == PickMode.Save) {
                    ControllerTextField(
                        saveName, { saveName = it }, resString(Str.browser_save_name),
                        Modifier.padding(horizontal = 4.dp, vertical = 6.dp),
                    )
                    JoeyRow(resString(Str.browser_save_here), enabled = !model.atRoots) {
                        val target = model.saveTarget(saveName)
                        if (target != null) {
                            if (target.replaces) replaceAsk = target else done(target.ref)
                        }
                    }
                }
            }
        }
    }

    replaceAsk?.let { target ->
        JoeyDialog(
            onDismiss = { replaceAsk = null },
            hints = listOf(Hint("A", resString(Str.hint_select)), Hint("B", resString(Str.hint_close))),
        ) {
            Column {
                PopupTitle(resString(Str.browser_replace_title, target.ref.name))
                JoeyRow(resString(Str.picture_replace), Modifier.initialFocus(true)) {
                    replaceAsk = null
                    done(target.ref)
                }
                JoeyRow(resString(Str.hint_cancel)) { replaceAsk = null }
            }
        }
    }
}
