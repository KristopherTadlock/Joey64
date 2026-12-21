package com.joeysretro.joey64.achievements

import org.json.JSONArray
import org.json.JSONObject

/** Achievements board id for the leaderboard timer: the board that's running. */
const val RUNNING_BOARD = -1

/** One of the loaded game's leaderboards (rc_client_leaderboard_t). [value] is the live time or score while [running]. */
data class RaBoard(
    val id: Int,
    val title: String,
    val description: String,
    val value: String,
    val state: Int,
    val lowerIsBetter: Boolean,
    val format: Int,
    val set: Int,
) {
    val running get() = state == TRACKING
    /** "Lowest time wins", "Highest score wins" (the detail screen's line, approved s6 2026-11-04). */
    fun rule(words: com.joeysretro.joey64.launcher.text.Words): String = words.get(
        if (format == FORMAT_TIME) (if (lowerIsBetter) com.joeysretro.joey64.Str.ach_lb_rule_lowest_time else com.joeysretro.joey64.Str.ach_lb_rule_highest_time)
        else (if (lowerIsBetter) com.joeysretro.joey64.Str.ach_lb_rule_lowest_score else com.joeysretro.joey64.Str.ach_lb_rule_highest_score))

    companion object {
        const val TRACKING = 2
        const val FORMAT_TIME = 0

        fun parseList(json: String): List<RaBoard> = try {
            val a = JSONArray(json)
            (0 until a.length()).mapNotNull { i -> a.optJSONObject(i)?.let(::parse) }
        } catch (e: Exception) { emptyList() }

        fun parse(o: JSONObject) = RaBoard(o.optInt("id"), o.optString("title"), o.optString("description"), o.optString("value"),
            o.optInt("state"), o.optBoolean("lowerIsBetter"), o.optInt("format"), o.optInt("set"))
    }
}

/** A leaderboard entry from the server (rc_client_leaderboard_entry_t): [submitted] in Unix seconds. */
data class RaEntry(val user: String, val display: String, val submitted: Long, val rank: Int, val avatar: String)

/** A page of a leaderboard's entries: [total] on the board, [userIndex] the signed-in user's place in [entries] (-1: not in it). */
data class RaEntries(val total: Int, val userIndex: Int, val entries: List<RaEntry>) {
    val you get() = entries.getOrNull(userIndex)

    companion object {
        fun parse(ev: JSONObject): RaEntries {
            val a = ev.optJSONArray("entries") ?: JSONArray()
            return RaEntries(ev.optInt("total"), ev.optInt("userIndex", -1), (0 until a.length()).mapNotNull { i ->
                a.optJSONObject(i)?.let { RaEntry(it.optString("user"), it.optString("display"), it.optLong("submitted"), it.optInt("rank"), it.optString("avatar")) }
            })
        }
    }
}

