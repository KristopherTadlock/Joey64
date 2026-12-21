package com.joeysretro.joey64.launcher.screens

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.relocation.bringIntoViewRequester
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.unit.dp
import com.joeysretro.joey64.Str
import com.joeysretro.joey64.launcher.components.tabScroll
import com.joeysretro.joey64.launcher.text.resString
import com.joeysretro.joey64.launcher.theme.JoeyTheme
import kotlinx.coroutines.launch

/**
 * Settings' tab row, also Game settings' Video, Emulation and Audio and a game's achievement sets: L1 / R1 move along
 * it, a tap picks one, and the D-pad reaches it ([TabRow]: Up from the page, ◀ ▶, A opens). [onFocused]: a tab has focus.
 */
@Composable
fun SettingsTabs(
    labels: List<String>, on: Int,
    /** A count after each label, dimmer (a game's set tabs: "Bonus 48"). */
    counts: List<Int?> = emptyList(),
    /** Tabs with a dot after the label (a set with an active challenge). */
    dots: Set<Int> = emptySet(),
    onFocused: ((Boolean) -> Unit)? = null,
    /** The tab that has focus, for the panel's help (F5). */
    onTabFocused: ((Int) -> Unit)? = null,
    /** Focuses the tab in use: a chip above the row points its Down here. */
    entry: androidx.compose.ui.focus.FocusRequester? = null,
    /** Where Up from a tab goes (chips above the row that Compose's search passes over). */
    up: androidx.compose.ui.focus.FocusRequester? = null,
    onTap: (Int) -> Unit,
) {
    val c = JoeyTheme.colors
    // More tabs than the width holds (eight since Library): the row scrolls, keeping the one in use
    // in view, and a label never wraps or shrinks.
    val bring = remember(labels.size) { List(labels.size) { androidx.compose.foundation.relocation.BringIntoViewRequester() } }
    // A tab comes into view with 12 dp to spare each side, so its focus outline shows at the row's ends.
    val sizes = remember(labels.size) { IntArray(labels.size) }
    val spare = with(androidx.compose.ui.platform.LocalDensity.current) { 12.dp.toPx() } // light mode's outline reaches ~10 dp past a tab
    suspend fun show(i: Int) {
        val w = sizes.getOrNull(i) ?: return
        bring[i].bringIntoView(androidx.compose.ui.geometry.Rect(-spare, 0f, w + spare, 1f))
    }
    val scope = rememberCoroutineScope()
    val activeChallenge = resString(Str.settings_tabs_active_challenge)
    LaunchedEffect(on) { if (on in labels.indices) show(on) }
    com.joeysretro.joey64.launcher.components.TabRow(labels.size, on,
        Modifier.fillMaxWidth().tabScroll(rememberScrollState()).padding(top = 6.dp, bottom = 8.dp), onFocused, entry, up, onTap) { i, m ->
            val label = labels[i]
            Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier
                .bringIntoViewRequester(bring[i])
                .onSizeChanged { sizes[i] = it.width }
                .onFocusChanged { if (it.isFocused) { onTabFocused?.invoke(i); scope.launch { show(i) } } }
                .then(m)
                .then(if (i in dots) Modifier.semantics { stateDescription = activeChallenge } else Modifier)
                .then(if (com.joeysretro.joey64.launcher.components.LocalTabFocused.current) Modifier.background(c.buttonPrimary, RoundedCornerShape(6.dp))
                    else if (i == on) Modifier.background(c.chip, RoundedCornerShape(6.dp)) else Modifier)
                .padding(horizontal = 12.dp, vertical = 4.dp)) {
                val count = counts.getOrNull(i)
                val text = if (count == null) androidx.compose.ui.text.AnnotatedString(label) else androidx.compose.ui.text.buildAnnotatedString {
                    append(label)
                    pushStyle(androidx.compose.ui.text.SpanStyle(color = if (i == on) c.textSecondary else c.textDim, fontWeight = androidx.compose.ui.text.font.FontWeight.Normal))
                    append("  $count")
                    pop()
                }
                Text(text, style = JoeyTheme.type.tab, color = if (i == on) c.text else c.textSecondary, maxLines = 1, softWrap = false)
                if (i in dots) Box(Modifier.padding(start = 6.dp).size(7.dp).background(c.tagChallenge, androidx.compose.foundation.shape.CircleShape))
            }
    }
}

