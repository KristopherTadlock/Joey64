package com.joeysretro.joey64.game

import com.joeysretro.joey64.JLog
import com.joeysretro.joey64.controls.ControlsStore
import com.joeysretro.joey64.controls.DeviceChoice
import com.joeysretro.joey64.controls.NewPadCard
import com.joeysretro.joey64.controls.NewPads
import com.joeysretro.joey64.controls.PadInfo
import com.joeysretro.joey64.controls.PadRoster
import com.joeysretro.joey64.controls.PadRules
import com.joeysretro.joey64.launcher.ingame.DisconnectChoice
import com.joeysretro.joey64.launcher.ingame.InGameUiModel
import com.joeysretro.joey64.launcher.ingame.PauseScreen

/**
 * The cards about controllers over the paused game, one at a time: a
 * player's controller went, one that isn't there at the start, and a new
 * one ("which player is it"). MainActivity's rules; who plays on what is
 * [PadRoster]'s, asked and changed through [GameControls]. Session thread.
 */
internal class PadCards(
    private val controls: GameControls,
    private val menu: Menu,
    private val ui: InGameUiModel,
    private val store: ControlsStore,
    private val rules: PadRules,
    private val padById: (Int) -> PadInfo?,
    private val pads: () -> List<PadInfo>,
) : GameControls.Cards {
    /** What the cards need of the menu and the play. */
    interface Menu {
        /** A game runs and isn't being quit. */
        val playing: Boolean
        val open: Boolean
        val room: Boolean
        fun openForCard(): Boolean
        fun close()
        fun quit()
        fun post(run: () -> Unit)
        /** The touch controls can stand in for player 1's controller. */
        val touchReady: Boolean
        fun touchNow()
        fun reloadControls()
    }

    /** Controllers waiting for the card, with whether each connected during the game. */
    private val queue = ArrayList<Pair<Int, Boolean>>()
    private var shown: Pair<Int, NewPadCard>? = null
    /** Players whose controller wasn't connected at the start, still to ask about. */
    private val missing = ArrayList<Int>()
    private val roster get() = controls.roster

    override fun pending(id: Int) = shown?.first == id || queue.any { it.first == id }

    override fun offer(id: Int, event: Boolean) {
        if (!pending(id)) queue += id to event
        menu.post { next() }
    }

    override fun gone(id: Int) {
        queue.removeAll { it.first == id }
        if (shown?.first != id) return
        JLog.i(TAG, "controls: ${shown?.second?.pad?.name} went while its card was up")
        shown = null
        if (ui.screen is PauseScreen.NewPad) menu.close()
    }

    override fun disconnected(what: PadRoster.Gone) {
        when (what) {
            is PadRoster.Gone.Pause -> { putBack(); ask(what.player, what.name, atStart = false) }
            is PadRoster.Gone.Queued -> {
                putBack()
                JLog.i(TAG, "controls: ${what.name} (player ${what.player + 1}) disconnected too, asked about after player ${roster.waitingPlayer + 1}")
            }
            PadRoster.Gone.Nothing -> {}
        }
    }

    override fun back(player: Int) {
        if ((ui.screen as? PauseScreen.Disconnected)?.player == player) menu.close()
    }

    /** The game is up: players whose controller isn't connected, and new controllers already connected. */
    fun atStart() {
        val (without, new) = controls.atStart()
        missing += without
        for (d in new) if (!pending(d.id)) queue += d.id to false
        next()
    }

    /** Another card takes the new controller card's place: it goes back to the front of the queue. */
    fun putBack() {
        val (id, _) = shown ?: return
        shown = null
        queue.removeAll { it.first == id }
        queue.add(0, id to true)
        JLog.i(TAG, "controls: the new controller card waits behind another card")
    }

    val waiting: Boolean get() = roster.queuedGone().isNotEmpty() || missing.isNotEmpty() || queue.isNotEmpty()

    /** The next card waiting (a controller that went first, then a missing one, then a new one), when nothing else is up. */
    fun next() {
        if (!menu.playing || shown != null || roster.waitingPlayer >= 0 || menu.open || ui.screen != null) return
        roster.nextGone()?.let { ask(it.player, it.name, atStart = false); return }
        while (missing.isNotEmpty()) {
            val p = missing.removeAt(0)
            val d = controls.controls.players[p].device as? DeviceChoice.Pad ?: continue
            if (pads().any { rules.matches(d, it) }) continue
            controls.letGo(p)
            roster.waitFor(p)
            ask(p, d.name, atStart = true)
            return
        }
        while (queue.isNotEmpty() && !menu.room) {
            val (id, event) = queue.removeAt(0)
            val d = padById(id) ?: continue
            if (roster.isNotNow(d.identity)) continue
            val card = NewPads.cardFor(rules, d, event, seen = store.padSeen(d.identity), settings = store.connecting(), all = store.all(),
                builtInPresent = rules.builtIn() != null) ?: continue
            JLog.i(TAG, "controls: ${card.logTitle}, asking which player (focus Player ${card.focus + 1})")
            shown = id to card
            if (!menu.openForCard()) { shown = null; return }
            ui.screen = PauseScreen.NewPad(card)
            return
        }
    }

    private fun ask(p: Int, name: String, atStart: Boolean) {
        JLog.i(TAG, "controls: $name (player ${p + 1}) ${if (atStart) "isn't connected at the start" else "disconnected"}, the game waits for it")
        if (!menu.openForCard()) { roster.waitFor(-1); return }
        val builtIn = rules.builtIn() != null
        ui.screen = PauseScreen.Disconnected(p, name, builtIn, touch = !builtIn && p == 0 && menu.touchReady, atStart = atStart)
    }

    /** The new controller card's answer: a player (0-3), or -1 for Not now (B too). */
    fun answer(player: Int) {
        val (id, card) = shown ?: return
        shown = null
        val a = NewPads.answer(rules, card, padById(id), player, store.connecting())
        a.markSeen?.let { store.markPadSeen(it) }
        a.set?.let { store.saveAll(it) }
        if (player < 0) {
            if (card.seen) roster.notNow(card.pad.descriptor)
            roster.forget(id)
            JLog.i(TAG, "controls: ${card.pad.name} not now")
        } else {
            JLog.i(TAG, "controls: ${card.pad.name} is player ${player + 1}")
            menu.reloadControls()
        }
        menu.close()
    }

    fun choose(choice: DisconnectChoice) {
        val p = roster.waitingPlayer
        if (choice == DisconnectChoice.Quit) { roster.waitFor(-1); menu.quit(); return }
        if (p < 0) { menu.close(); return }
        when (choice) {
            DisconnectChoice.BuiltIn -> if (!controls.playOnBuiltIn(p)) return
            DisconnectChoice.Touch -> {
                menu.touchNow()
                roster.useTouch(p)
                JLog.i(TAG, "controls: player 1 on the touch controls until their controller is back")
            }
            DisconnectChoice.WithoutThem -> controls.carryOnWithout(p)
            DisconnectChoice.Quit -> {}
        }
        roster.waitFor(-1)
        menu.close()
    }

    private companion object { const val TAG = "Joey64Play" }
}
