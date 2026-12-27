package com.joeysretro.joey64.controls

/**
 * Player assignment as decisions without side effects (item 5 design
 * section 4), moved from MainActivity's playerFor/claimFreePlayer/padGone/
 * padBack/padConnected/connectAtStart. Item 9 wires the game controller to
 * it and shows the cards; this item only moves the logic. Whether a pad was
 * seen before ([seen]) and which pad a player's saved choice names (the
 * [Context.set] passed in) are inputs, not stored here: where they are kept
 * is the controller binding work's. Persisting a claimed player's setup,
 * marking a pad seen, pausing and showing cards are the caller's, driven by
 * the returned decisions.
 */
class PadRoster(
    private val rules: PadRules,
    private val seen: (identity: String) -> Boolean,
) {
    /** What MainActivity reads when deciding. [set] is the controls in force. */
    class Context(
        val set: ControlsSet,
        val gameLoaded: Boolean = false,
        val quitting: Boolean = false,
        val overlayUp: Boolean = false,
        val netRoom: Boolean = false,
        val cardsOffAtStart: Boolean = false,
        val ask: AskWhen = AskWhen.Every,
        val builtInPresent: Boolean = true,
    )

    sealed interface Claim {
        /** Plays as [player]; [claimed] non-null when newly given to a free player (caller saves its setup). */
        data class Player(val player: Int, val claimed: DeviceChoice.Pad? = null) : Claim
        /** Ask with the new controller card first. */
        data object AskCard : Claim
        data object NoPlayer : Claim
    }

    sealed interface Gone {
        data object Nothing : Gone
        /** Another disconnect card is up; this one waits its turn. */
        data class Queued(val player: Int, val name: String) : Gone
        /** Pause and ask about [player]'s controller [name]. */
        data class Pause(val player: Int, val name: String) : Gone
    }

    sealed interface Connected {
        /** A player's own controller came back; they play on it again. */
        data class Back(val player: Int) : Connected
        data object AskCard : Connected
        data class Plays(val player: Int, val claimed: DeviceChoice.Pad? = null) : Connected
        data object Ignored : Connected
    }

    private val playerOfDevice = HashMap<Int, Int>()
    private val padNames = HashMap<Int, String>()
    private val notNowThisPlay = HashSet<String>()
    private val onBuiltIn = HashSet<Int>()
    private val leftOut = HashSet<Int>()
    private val onTouch = HashSet<Int>()
    private val goneQueue = ArrayList<Pair<Int, String>>()
    private val unplugged = HashSet<Int>()
    var waitingPlayer = -1
        private set
    private var builtInFor = -1

    fun playerOf(id: Int): Int? = playerOfDevice[id]
    fun assignments(): Map<Int, Int> = playerOfDevice.toMap()
    fun isOnBuiltIn(p: Int) = p in onBuiltIn
    fun isLeftOut(p: Int) = p in leftOut
    fun isOnTouch(p: Int) = p in onTouch
    fun wasUnplugged(p: Int) = p in unplugged
    fun queuedGone(): List<Pair<Int, String>> = goneQueue.toList()

    /** Controls changed under the game: assignments are re-decided from the next press. */
    fun clearAssignments() {
        playerOfDevice.clear()
    }

    /** Not now on the new controller card for a pad seen before: unused until it connects again. */
    fun notNow(identity: String) {
        notNowThisPlay += identity
    }

    /** Use built-in controls for [p] for now (Controller disconnected's answer). */
    fun useBuiltIn(p: Int, builtInIds: Collection<Int> = emptyList()) {
        for (id in builtInIds) playerOfDevice[id] = p
        onBuiltIn += p
        builtInFor = p
        if (waitingPlayer == p) waitingPlayer = -1
    }

    /** Forget one device's assignment (the new controller card's Not now). */
    fun forget(id: Int) {
        playerOfDevice.remove(id)
    }

    /** Carry on without [p]'s controller; [unplug] when their port was plugged and now isn't. */
    fun carryOnWithout(p: Int, unplug: Boolean) {
        leftOut += p
        if (unplug) unplugged += p
        if (waitingPlayer == p) waitingPlayer = -1
    }

    fun useTouch(p: Int) {
        onTouch += p
        if (waitingPlayer == p) waitingPlayer = -1
    }

    /** [p]'s own controller ([id]) is back: the for-now arrangements end. */
    fun playerBack(p: Int, id: Int? = null) {
        if (onBuiltIn.remove(p)) {
            // The built-in controls go back to whoever they belong to.
            playerOfDevice.entries.removeAll { (d, q) -> q == p && d != id }
        }
        if (p == builtInFor) builtInFor = -1
        leftOut -= p
        onTouch -= p
        unplugged -= p
        goneQueue.removeAll { it.first == p }
        if (waitingPlayer == p) waitingPlayer = -1
    }

    /** The player [info] plays as, or -1. A controller seen for the first time may be given to a free player. */
    fun playerFor(info: PadInfo?, id: Int, ctx: Context): Claim {
        playerOfDevice[id]?.let { return if (it >= 0) Claim.Player(it) else Claim.NoPlayer }
        // Keyboards and virtual keys play as player 1.
        if (info == null || !rules.isPad(info)) return Claim.Player(0)
        if (builtInFor in onBuiltIn && rules.isBuiltIn(info)) {
            playerOfDevice[id] = builtInFor
            return Claim.Player(builtInFor)
        }
        if (info.identity in notNowThisPlay) {
            playerOfDevice[id] = -1
            return Claim.NoPlayer
        }
        var p = ctx.set.players.indexOfFirst { it.device is DeviceChoice.Pad && rules.matches(it.device, info) }
        val builtIn = rules.isBuiltIn(info)
        var claimed: DeviceChoice.Pad? = null
        if (p < 0 && builtIn) {
            p = ctx.set.players.indexOfFirst { it.device == DeviceChoice.BuiltIn }
        } else if (p < 0) {
            return when (val c = claimFreePlayer(info, ctx)) {
                is Claim.Player -> {
                    playerOfDevice[id] = c.player
                    if (!builtIn) padNames[id] = info.name
                    c
                }
                Claim.AskCard -> {
                    playerOfDevice[id] = -1
                    if (!builtIn) padNames[id] = info.name
                    c
                }
                Claim.NoPlayer -> {
                    playerOfDevice[id] = -1
                    if (!builtIn) padNames[id] = info.name
                    c
                }
            }
        }
        playerOfDevice[id] = p
        if (!builtIn) padNames[id] = info.name
        return if (p >= 0) Claim.Player(p, claimed) else Claim.NoPlayer
    }

    /**
     * A controller no player has: with no built-in pad here (a phone), it plays as the built-in
     * player; else, the first time Joey64 sees it, the first player with None gets it. One seen
     * before whose player was set to None stays unused. Ask settings and the netplay room
     * decide card vs silent claim, as MainActivity did.
     */
    fun claimFreePlayer(info: PadInfo, ctx: Context): Claim {
        val builtInPlayer = ctx.set.players.indexOfFirst { it.device == DeviceChoice.BuiltIn }
        if (builtInPlayer >= 0 && !ctx.builtInPresent &&
            playerOfDevice.values.none { it == builtInPlayer }) return Claim.Player(builtInPlayer)
        if (seen(info.identity)) return Claim.NoPlayer
        if (ctx.gameLoaded && ctx.overlayUp && !ctx.netRoom && ctx.ask != AskWhen.Never) return Claim.AskCard
        if (!ctx.gameLoaded && !ctx.quitting && !ctx.netRoom && !ctx.cardsOffAtStart &&
            ctx.ask != AskWhen.Never) return Claim.AskCard
        val free = ctx.set.players.indexOfFirst { it.device == DeviceChoice.None }
        if (free < 0) return Claim.NoPlayer
        return Claim.Player(free, DeviceChoice.Pad(info.identity, info.name))
    }

    /** A device went away. The caller releases the player's inputs on [Gone.Pause]/[Gone.Queued]. */
    fun gone(id: Int, ctx: Context): Gone {
        val p = playerOfDevice.remove(id) ?: return Gone.Nothing
        val name = padNames.remove(id) ?: return Gone.Nothing
        if (p < 0 || playerOfDevice.values.any { it == p }) return Gone.Nothing
        if (!ctx.gameLoaded || ctx.quitting || !ctx.overlayUp || p in leftOut) return Gone.Nothing
        if (waitingPlayer >= 0 && waitingPlayer != p) {
            if (goneQueue.none { it.first == p }) goneQueue += p to name
            return Gone.Queued(p, name)
        }
        waitingPlayer = p
        return Gone.Pause(p, name)
    }

    /** The game waits for [p]'s controller, which wasn't here when it started; -1: for no one. */
    fun waitFor(p: Int) { waitingPlayer = p }

    /** [identity] was put aside with Not now in this play. */
    fun isNotNow(identity: String) = identity in notNowThisPlay

    /** The next queued disconnect to ask about, skipping players since provided for. */
    fun nextGone(): Gone.Pause? {
        while (goneQueue.isNotEmpty()) {
            val (p, name) = goneQueue.removeAt(0)
            if (p in onBuiltIn || p in leftOut || p in onTouch || playerOfDevice.values.any { it == p }) continue
            waitingPlayer = p
            return Gone.Pause(p, name)
        }
        return null
    }

    /** The player whose own controller [info] is, without giving it to a free player. */
    fun ownerOf(info: PadInfo, ctx: Context): Int {
        val p = ctx.set.players.indexOfFirst { it.device is DeviceChoice.Pad && rules.matches(it.device, info) }
        if (p >= 0) return p
        val b = ctx.set.players.indexOfFirst { it.device == DeviceChoice.BuiltIn }
        return if (b >= 0 && !ctx.builtInPresent && (b == waitingPlayer || forNow(b))) b else -1
    }

    private fun forNow(p: Int) = p in onBuiltIn || p in leftOut || p in onTouch || goneQueue.any { it.first == p }

    /**
     * The player whose own controller [info] is and who was without it, or -1. One of the device's own counts too when a
     * player has it by name: a firmware may give each player a controller of its making (Thimsy's four), built in like the
     * device's, and a game that waits for one of them has to go on when it comes.
     */
    fun back(info: PadInfo, ctx: Context): Int {
        if (!rules.isPad(info)) return -1
        val p = ownerOf(info, ctx)
        if (p < 0 || (p != waitingPlayer && !forNow(p))) return -1
        goneQueue.removeAll { it.first == p }
        playerOfDevice[info.id] = p
        if (!rules.isBuiltIn(info)) padNames[info.id] = info.name
        playerBack(p, info.id)
        return p
    }

    /** A pad connected during a game (after the settle): back, card, plays, or ignored. */
    fun connected(info: PadInfo, ctx: Context, settings: ConnectSettings): Connected {
        val back = back(info, ctx)
        if (back >= 0) return Connected.Back(back)
        if (!ctx.gameLoaded || ctx.quitting || !ctx.overlayUp) return Connected.Ignored
        if (!rules.isPad(info) || rules.isBuiltIn(info)) return Connected.Ignored
        notNowThisPlay.remove(info.identity)
        if (!ctx.netRoom && NewPads.cardFor(rules, info, event = true, seen = seen(info.identity),
                settings = settings, all = ctx.set, builtInPresent = ctx.builtInPresent) != null) {
            return Connected.AskCard
        }
        playerOfDevice.remove(info.id)
        return when (val c = playerFor(info, info.id, ctx)) {
            is Claim.Player -> Connected.Plays(c.player, c.claimed)
            Claim.AskCard -> Connected.AskCard
            Claim.NoPlayer -> Connected.Plays(-1)
        }
    }

    /** At game start: players whose controller isn't connected, and new pads to offer cards for. */
    fun atStart(pads: List<PadInfo>, ctx: Context): Pair<List<Int>, List<PadInfo>> {
        if (!ctx.gameLoaded || ctx.quitting || !ctx.overlayUp || ctx.cardsOffAtStart) {
            return emptyList<Int>() to emptyList()
        }
        val missing = ArrayList<Int>()
        for (p in 0..3) {
            val d = ctx.set.players[p].device
            if (d is DeviceChoice.Pad && pads.none { rules.matches(d, it) }) missing += p
        }
        val offer = pads.filter { !rules.isBuiltIn(it) && playerOfDevice[it.id] == null }
        return missing to offer
    }
}
