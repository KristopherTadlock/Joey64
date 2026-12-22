package com.joeysretro.joey64.game

/**
 * Item 9 section 9: which pad is which player (MainActivity playerFor,
 * claimFreePlayer, padGone, padBack, padConnected, connectAtStart), over
 * item 5's [PadRef]. Where bindings are kept is platform-local (decided
 * 2026-12-21, item 5 section 5): the shell answers [PadIdentity]; this
 * router only routes. Cards are raised through [Events] for the UI
 * (PauseScreen.Disconnected / NewPad, item 10).
 */
class PlayerRouter(
    private val identity: PadIdentity?,
    private val events: Events,
    val players: Int = 4,
) {
    interface Events {
        fun disconnected(player: Int, pad: PadRef) {}
        fun newPad(pad: PadRef) {}
        fun padBack(player: Int, pad: PadRef) {}
    }

    private val byDevice = HashMap<Int, Int>()
    private val byPlayer = arrayOfNulls<PadRef>(players)
    private val disconnectedQueue = ArrayDeque<Pair<Int, PadRef>>()
    private val newPadQueue = ArrayDeque<PadRef>()

    fun playerOf(device: Int): Int = byDevice[device] ?: -1
    fun padOf(player: Int): PadRef? = byPlayer.getOrNull(player)

    /** The built-in pad is player 1; a saved choice claims its player; a seen pad stays unused until claimed. */
    fun connectAtStart(pads: List<PadRef>) {
        for (pad in pads.sortedBy { if (it.builtIn) 0 else 1 }) {
            when {
                pad.builtIn -> claim(pad, 0)
                else -> {
                    val saved = (0 until players).firstOrNull { identity?.savedChoice(it) == pad.identityKey }
                    if (saved != null && byPlayer[saved] == null) claim(pad, saved)
                }
            }
        }
    }

    fun padConnected(pad: PadRef): Int {
        playerOf(pad.id).takeIf { it >= 0 }?.let { return it }
        // A disconnected player's pad coming back takes its player again.
        val back = disconnectedQueue.firstOrNull { it.second.identityKey == pad.identityKey }
        if (back != null) {
            disconnectedQueue.remove(back)
            claim(pad, back.first)
            events.padBack(back.first, pad)
            return back.first
        }
        if (pad.builtIn) { claim(pad, 0); return 0 }
        val saved = (0 until players).firstOrNull { identity?.savedChoice(it) == pad.identityKey }
        if (saved != null && byPlayer[saved] == null) { claim(pad, saved); return saved }
        if (identity?.seenBefore(pad) == true) return -1 // seen before: stays unused until the user claims it
        newPadQueue.addLast(pad)
        events.newPad(pad)
        return -1
    }

    /** The user answered the new-pad card: claim the first free player (or [player]). */
    fun claimFreePlayer(pad: PadRef, player: Int = -1): Int {
        identity?.markSeen(pad)
        newPadQueue.remove(pad)
        val target = if (player in 0 until players) player
            else (0 until players).firstOrNull { byPlayer[it] == null } ?: return -1
        claim(pad, target)
        return target
    }

    fun dismissNewPad(pad: PadRef) {
        identity?.markSeen(pad)
        newPadQueue.remove(pad)
    }

    fun padGone(device: Int) {
        val player = byDevice.remove(device) ?: return
        val pad = byPlayer[player] ?: return
        byPlayer[player] = null
        if (!pad.builtIn) {
            disconnectedQueue.addLast(player to pad)
            events.disconnected(player, pad)
        }
    }

    /** The next card to show, disconnected first (MainActivity showNextCard). */
    fun nextCard(): Card? = when {
        disconnectedQueue.isNotEmpty() -> disconnectedQueue.first().let { Card.Disconnected(it.first, it.second) }
        newPadQueue.isNotEmpty() -> Card.NewPad(newPadQueue.first())
        else -> null
    }

    sealed interface Card {
        data class Disconnected(val player: Int, val pad: PadRef) : Card
        data class NewPad(val pad: PadRef) : Card
    }

    private fun claim(pad: PadRef, player: Int) {
        byPlayer[player]?.let { byDevice.remove(it.id) }
        byPlayer[player] = pad
        byDevice[pad.id] = player
    }
}
