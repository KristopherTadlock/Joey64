package com.joeysretro.joey64.launcher.layout

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp
import com.joeysretro.joey64.launcher.host.LocalUiTraits

/** Android TV's overscan-safe margins: 5% in from each edge of a 960 x 540 dp screen. */
val TV_SAFE_SIDES = 48.dp
val TV_SAFE_ENDS = 27.dp

/**
 * On a TV, [content] inside the safe area, the edges [edge] (mockup screen
 * 4); elsewhere just [content]. Reads [LocalUiTraits] (item 6 section 2.8)
 * in place of Tv.isTv(context).
 */
@Composable
fun TvSafeArea(edge: Color, content: @Composable () -> Unit) {
    if (!LocalUiTraits.current.isTv) return content()
    Box(Modifier.fillMaxSize().background(edge).padding(horizontal = TV_SAFE_SIDES, vertical = TV_SAFE_ENDS)) { content() }
}
