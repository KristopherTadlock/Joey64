package com.joeysretro.joey64.netplay

data class NetPlayer(val player: Int, val name: String, val pingMs: Int)

/** The room's players as the host reports them, for the net chip (item 10). */
object NetPlayers {
    /** "1|Odin3|5;2|Odin2 Portal|118" -> players by number; "" (no list yet) -> none. */
    fun parse(s: String?): List<NetPlayer> = s.orEmpty().split(';').mapNotNull { e ->
        val f = e.split('|')
        val n = f.getOrNull(0)?.trim()?.toIntOrNull()?.takeIf { it in 1..4 } ?: return@mapNotNull null
        NetPlayer(n, f.getOrNull(1)?.trim().orEmpty().ifEmpty { "Player $n" }, f.getOrNull(2)?.trim()?.toIntOrNull() ?: 0)
    }.sortedBy { it.player }

    /** A ping the chip shows orange (the mockup: 18 and 24 ms green, 140 ms orange). */
    const val SLOW_MS = com.joeysretro.joey64.launcher.ingame.NET_CHIP_SLOW_MS
}
