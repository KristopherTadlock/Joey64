package com.joeysretro.joey64.launcher.ingame

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.joeysretro.joey64.launcher.theme.Rubik
import com.joeysretro.joey64.netplay.NetPlayer

/** A ping the chip shows orange (the mockup: 18 and 24 ms green, 140 ms orange). */
const val NET_CHIP_SLOW_MS = 100

/** The chip's parts per player: "P<n> " to "<ms> ms" (ChipView.parts). */
fun netChipParts(players: List<NetPlayer>): List<Pair<String, String>> =
    players.map { "P${it.player} " to "${it.pingMs} ms" }

/**
 * The players chip (approved netplay mockups, 2026-11-05 and 2026-11-10): "P1 18 ms  P2 24 ms" in a
 * small dark panel, pings green, orange from [NET_CHIP_SLOW_MS]. Shared Compose replacing ChipView's
 * Canvas on both platforms (item 10); placement (top right, bottom right when the stats are top
 * right) is the host's.
 */
@Composable
fun NetChipView(players: List<NetPlayer>, modifier: Modifier = Modifier) {
    if (players.isEmpty()) return
    val label = TextStyle(fontFamily = Rubik, fontSize = 11.5.sp, color = LABEL)
    Row(modifier.background(BG, RoundedCornerShape(8.dp)).padding(horizontal = 8.dp, vertical = 4.dp)) {
        players.forEachIndexed { i, p ->
            if (i > 0) Spacer(Modifier.width(8.dp))
            val (a, b) = netChipParts(listOf(p)).single()
            Text(buildAnnotatedString {
                append(a)
                withStyle(SpanStyle(color = if (p.pingMs >= NET_CHIP_SLOW_MS) SLOW else OK, fontWeight = FontWeight.SemiBold)) { append(b) }
            }, style = label, maxLines = 1, softWrap = false)
        }
    }
}

private val BG = Color(11, 17, 40, 217)
private val LABEL = Color(0xC9, 0xCF, 0xE4)
private val OK = Color(0x5F, 0xC2, 0x7E)
private val SLOW = Color(0xF0, 0xA0, 0x4B)
