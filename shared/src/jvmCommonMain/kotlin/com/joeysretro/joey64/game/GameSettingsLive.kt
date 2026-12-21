package com.joeysretro.joey64.game

/**
 * Item 9 section 6: live vs at-start settings. The shell computes the
 * pending rows from the stores (VideoKey.AT_START, AudioKey.AT_START, the
 * Expansion Pak rule, Transfer Pak rows, as MainActivity.pendingAtStart
 * does); this holds the ask-once rule of askRestart: the restart card is
 * asked once per change, never in a room, and an Expansion Pak turned
 * off asks for a fresh restart.
 */
class GameSettingsLive {
    data class PendingRow(val key: String, val name: String, val valueLabel: String)

    private var askedFor: Set<String> = emptySet()

    /** Rows whose change has not been asked about yet. */
    fun unasked(pending: List<PendingRow>): List<PendingRow> =
        pending.filter { "${it.key}=${it.valueLabel}" !in askedFor }

    /**
     * Whether to show the restart card now; marks the rows asked.
     * [fresh] is set when the pending change needs a fresh start
     * (Expansion Pak off), which the card's restart then is.
     */
    fun askRestart(pending: List<PendingRow>, room: Boolean): Ask? {
        if (room || pending.isEmpty()) return null
        val fresh = pending.any { it.key == "e:ExpansionPak" }
        val rows = unasked(pending)
        if (rows.isEmpty()) return null
        askedFor = askedFor + pending.map { "${it.key}=${it.valueLabel}" }
        return Ask(rows, fresh)
    }

    data class Ask(val rows: List<PendingRow>, val fresh: Boolean)

    /** A row changed back to its at-start value: asking about it again later is a new change. */
    fun reconcile(pending: List<PendingRow>) {
        val current = pending.map { "${it.key}=${it.valueLabel}" }.toSet()
        askedFor = askedFor.intersect(current)
    }
}
