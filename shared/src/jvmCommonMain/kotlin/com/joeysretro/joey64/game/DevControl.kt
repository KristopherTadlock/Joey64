package com.joeysretro.joey64.game

/**
 * Item 9 section 13: the debug controls as shared verbs. Android's debug
 * broadcast receivers (STICK, BUTTONS, DUMP, LOGS, RA_EVENT, PROBLEM,
 * HARDCORE, ENV) and Linux's debug-build Unix socket both parse into
 * these and call the same session methods. Release builds open nothing.
 *
 * Line form (Linux socket, one command per line):
 *   stick <x> <y> [ms] [stick]     buttons <press> [ms]
 *   problem <what> [player] [name] dump [name]    logs
 *   ra-event [file]                hardcore on|off
 *   env KEY=value[,KEY=value]
 */
sealed interface DevCommand {
    data class Stick(val x: Int, val y: Int, val ms: Long = 150, val stick: Int = 0) : DevCommand
    data class Buttons(val press: List<String>, val ms: Long = 150) : DevCommand
    data class Problem(val what: String, val player: Int = 0, val name: String? = null) : DevCommand
    data class Dump(val name: String = "ram") : DevCommand
    data object Logs : DevCommand
    data class RaEvent(val file: String = "ra_event.json") : DevCommand
    data class Hardcore(val on: Boolean) : DevCommand
    data class Env(val kvs: String) : DevCommand
}

object DevControl {
    /** Parse one line; null for an unknown or malformed verb (the shell logs it). */
    fun parse(line: String): DevCommand? {
        val parts = line.trim().split(Regex("\\s+")).filter { it.isNotEmpty() }
        if (parts.isEmpty()) return null
        return when (parts[0].lowercase()) {
            "stick" -> {
                val x = parts.getOrNull(1)?.toIntOrNull() ?: return null
                val y = parts.getOrNull(2)?.toIntOrNull() ?: return null
                DevCommand.Stick(x, y, parts.getOrNull(3)?.toLongOrNull() ?: 150,
                    parts.getOrNull(4)?.toIntOrNull() ?: 0)
            }
            "buttons" -> {
                val press = parts.getOrNull(1)?.split(',', ' ')?.map { it.trim() }?.filter { it.isNotEmpty() }
                    ?: return null
                if (press.isEmpty()) return null
                DevCommand.Buttons(press, parts.getOrNull(2)?.toLongOrNull() ?: 150)
            }
            "problem" -> DevCommand.Problem(
                parts.getOrNull(1) ?: return null,
                parts.getOrNull(2)?.toIntOrNull()?.coerceIn(0, 3) ?: 0,
                parts.getOrNull(3),
            )
            "dump" -> DevCommand.Dump(parts.getOrNull(1) ?: "ram")
            "logs" -> DevCommand.Logs
            "ra-event" -> DevCommand.RaEvent(parts.getOrNull(1) ?: "ra_event.json")
            "hardcore" -> when (parts.getOrNull(1)?.lowercase()) {
                "on", "true" -> DevCommand.Hardcore(true)
                "off", "false" -> DevCommand.Hardcore(false)
                else -> null
            }
            "env" -> parts.getOrNull(1)?.takeIf { it.contains('=') }?.let { DevCommand.Env(it) }
            else -> null
        }
    }
}
