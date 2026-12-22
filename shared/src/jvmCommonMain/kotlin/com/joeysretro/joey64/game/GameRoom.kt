package com.joeysretro.joey64.game

import com.joeysretro.joey64.JLog
import com.joeysretro.joey64.host.GameHost
import com.joeysretro.joey64.launcher.ingame.InGameUiModel
import com.joeysretro.joey64.launcher.ingame.PauseScreen
import com.joeysretro.joey64.netplay.NetInfo
import com.joeysretro.joey64.netplay.NetPlayer
import com.joeysretro.joey64.netplay.NetPlayers
import com.joeysretro.joey64.netplay.NetplayWords
import com.joeysretro.joey64.onscreen.StatsMode

/**
 * A play in a netplay room: the host's room is read four times a second and
 * what the other players do is shown (another's pause, a slow player, the
 * games out of step, a player who left), as MainActivity's netWatch. Made
 * only for a play started in a room. Session thread.
 */
internal class GameRoom(
    private val host: GameHost,
    private val ui: InGameUiModel,
    private val pops: GamePops,
    private val ticker: Ticker,
    /** host:port:player this play joined, null when it hosts. */
    private val joined: () -> String?,
    private val menu: Menu,
) {
    interface Menu {
        val open: Boolean
        val quitting: Boolean
        fun open()
        /** The room's host closed it: there is nothing to carry on in. */
        fun hostClosed()
        fun touchActive(on: Boolean)
    }

    var net = NetInfo.OFF
        private set
    /** This device's player (1-4), 0 until known. */
    var me = 0
        private set
    var players = emptyList<NetPlayer>()
        private set
    /** Every name seen: a player who left isn't listed any more. */
    private val names = HashMap<Int, String>()
    private var outOfStepShown = false
    private var leftSaid = 0
    private var waitShown = 0
    private var tick: Ticker.Handle? = null

    fun start() { poll() }
    fun stop() { tick?.cancel(); tick = null; ui.setNetPlayers(emptyList(), false) }

    private fun poll() {
        tick = ticker.after(EVERY_MS) { poll() }
        val n = NetInfo.of(host.netplayInfo())
        net = n
        if (n.inRoom && me == 0) {
            me = NetplayWords.myPlayer(n.hosting, joined(), n.me)
            if (me != 0) JLog.i(TAG, "netplay: in the room as player $me" + if (n.hosting) " (hosting)" else "")
        }
        players = if (n.inRoom) NetPlayers.parse(host.netplayPlayers()) else emptyList()
        for (p in players) names[p.player] = p.name
        if (n.inRoom && !menu.quitting) show(n)
        // The players chip is top right; at the bottom right when the stats are there.
        val o = ui.onScreen
        ui.setNetPlayers(if (menu.quitting) emptyList() else players, o.stats != StatsMode.Off && o.corner.top && !o.corner.left)
    }

    private fun show(n: NetInfo) {
        // Out of step: over the paused game (pausing tells the room, so everyone stops), once a play.
        if (n.outOfStep && !outOfStepShown) {
            outOfStepShown = true
            JLog.i(TAG, "netplay: the games are out of step, asking")
            if (!menu.open) menu.open()
            ui.screen = PauseScreen.NetOutOfStep(n.hosting)
            return
        }
        val left = n.left and leftSaid.inv()
        if (left != 0) {
            leftSaid = leftSaid or n.left
            val p = n.playersIn(left).first()
            // Player 1 is the host: its room closes with it.
            if (p == 1 && !n.hosting && me != 1) {
                JLog.i(TAG, "netplay: the host closed the room")
                menu.hostClosed()
                return
            }
            JLog.i(TAG, "netplay: player $p left, asking")
            if (!menu.open) menu.open()
            if (ui.screen !is PauseScreen.NetOutOfStep) ui.screen = PauseScreen.NetLeft(p, names[p])
            return
        }
        // Another player's menu has the game stopped: shown while it's open, unless this player's own menu is.
        val other = n.pausedBy != 0 && n.pausedBy != me
        val now = ui.screen
        val card = PauseScreen.NetPaused(n.pausedBy, names[n.pausedBy])
        if (other && !menu.open && (now == null || now is PauseScreen.NetPaused && now != card)) {
            if (now == null) JLog.i(TAG, "netplay: player ${n.pausedBy} paused the game")
            ui.screen = card
            menu.touchActive(false)
        } else if (!other && now is PauseScreen.NetPaused) {
            JLog.i(TAG, "netplay: player ${now.player} is back")
            ui.screen = null
            menu.touchActive(true)
        }
        // Waiting for a slow player (the core says so after a second's wait), while nobody has paused.
        val slow = if (n.pausedBy == 0 && n.waitingFor != me) n.waitingFor else 0
        if (slow != waitShown) { waitShown = slow; pops.netWait(slow, names[slow]) }
    }

    /** The menu's line: who waits for this player. */
    fun waiting(pops: GamePops): String? = if (!net.inRoom) null
        else pops.waitingForYou(players.map { it.player }.ifEmpty { net.playersIn(net.joined) }.filter { it != me })

    private companion object {
        const val EVERY_MS = 250L
        const val TAG = "Joey64Play"
    }
}
