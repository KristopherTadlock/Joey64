package com.joeysretro.joey64.controls

/**
 * When the new controller card shows, and what its answer does (approved
 * newpad3 mockup 2026-11-17), as decisions over given inputs (item 5 design
 * section 4): whether the pad was seen before and where answers are saved
 * are the controller binding work's; callers pass [seen] in and persist the
 * outcome. Android's wrapper keeps today's store behaviour exactly.
 */
object NewPads {
    /** How long a controller that just connected is left to settle before it's asked about (AYN adds a short-lived copy). */
    const val SETTLE_MS = 400L

    /**
     * The card for [d], or null when nothing is asked: not a controller, this device's own, Don't ask, a controller seen before
     * (unless Ask every time and it connected just now, [event]), or a phone's first controller (no built-in controls here:
     * it plays as the built-in player, as before).
     */
    fun cardFor(
        rules: PadRules, d: PadInfo, event: Boolean, seen: Boolean,
        settings: ConnectSettings, all: ControlsSet, builtInPresent: Boolean,
    ): NewPadCard? {
        if (!rules.isPad(d) || rules.isBuiltIn(d)) return null
        if (settings.ask == AskWhen.Never) return null
        if (seen && !(settings.ask == AskWhen.Every && event)) return null
        if (!builtInPresent && all.players.any { it.device == DeviceChoice.BuiltIn }) return null
        return NewPadCard(all, DeviceChoice.Pad(d.identity, d.name), seen,
            rules.layouts(d).firstOrNull()?.name, settings)
    }

    /** What answering the card means: save [set] (a pick), or mark [markSeen] seen (Not now). */
    class Answer(val set: ControlsSet?, val markSeen: String?)

    /**
     * The card's answer: [player] 0-3 gives it that player (Auto map's setup, the pak kept);
     * -1 is Not now (seen, so Ask once doesn't ask again). [settings] is read again at answer
     * time: the rows at the card's foot may have changed while it was up.
     */
    fun answer(rules: PadRules, shown: NewPadCard, d: PadInfo?, player: Int, settings: ConnectSettings): Answer {
        if (player < 0) return Answer(null, shown.pad.descriptor)
        val card = NewPadCard(shown.set, shown.pad, shown.seen, shown.layout, settings)
        val old = card.set.players[player]
        val fresh = rules.autoSetup(d, card.pad).copy(pak = old.pak, gbGame = old.gbGame, gbSave = old.gbSave)
        return Answer(card.pick(player, fresh), null)
    }
}
