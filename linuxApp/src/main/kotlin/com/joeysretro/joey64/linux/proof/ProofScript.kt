package com.joeysretro.joey64.linux.proof

import com.joeysretro.joey64.platform.PadKey
import java.io.File

/**
 * Scripted pad presses for repeatable measurement runs (design section 6):
 * JOEY64_PROOF_SCRIPT=<file>, one action per line:
 *
 *   wait 5000        milliseconds
 *   press down       down|up|left|right|a|b (down+up)
 *   hold down 10000  repeated presses every 100 ms for the duration
 *   quit             leave Joey64 (exit 0)
 *
 * The shell polls [poll] each loop turn; actions come due by monotonic
 * time, so a scripted scroll is the same on every run and device.
 */
class ProofScript private constructor(private val actions: List<Action>) {
    sealed interface Action {
        data class Wait(val ms: Long) : Action
        data class Press(val padKey: Int) : Action
        data class Hold(val padKey: Int, val ms: Long) : Action
        data object Quit : Action
    }

    /** A pad press (down=true) or release the shell should inject. */
    data class Injection(val padKey: Int, val down: Boolean, val quit: Boolean = false)

    private var index = 0
    private var dueNs = 0L
    private var holdUntilNs = 0L
    private var holdKey = 0
    private var started = false

    val done: Boolean get() = index >= actions.size && holdUntilNs == 0L

    fun poll(nowNs: Long): List<Injection> {
        if (!started) {
            started = true
            dueNs = nowNs
        }
        val out = mutableListOf<Injection>()
        if (holdUntilNs != 0L) {
            if (nowNs >= holdUntilNs) {
                holdUntilNs = 0L
            } else if (nowNs >= dueNs) {
                out += Injection(holdKey, down = true)
                out += Injection(holdKey, down = false)
                dueNs = nowNs + HOLD_REPEAT_MS * 1_000_000L
            }
            return out
        }
        while (index < actions.size && nowNs >= dueNs) {
            when (val action = actions[index++]) {
                is Action.Wait -> dueNs = nowNs + action.ms * 1_000_000L
                is Action.Press -> {
                    out += Injection(action.padKey, down = true)
                    out += Injection(action.padKey, down = false)
                }
                is Action.Hold -> {
                    holdKey = action.padKey
                    holdUntilNs = nowNs + action.ms * 1_000_000L
                    dueNs = nowNs
                    out += Injection(holdKey, down = true)
                    out += Injection(holdKey, down = false)
                    dueNs = nowNs + HOLD_REPEAT_MS * 1_000_000L
                    return out
                }
                Action.Quit -> out += Injection(0, down = false, quit = true)
            }
        }
        return out
    }

    /** Milliseconds until the next action is due, for the shell's wait timeout. */
    fun nextDueInMs(nowNs: Long): Long? {
        if (done) return null
        val due = if (holdUntilNs != 0L) minOf(dueNs, holdUntilNs) else dueNs
        return maxOf(0L, (due - nowNs) / 1_000_000L)
    }

    companion object {
        const val HOLD_REPEAT_MS = 100L

        fun parse(text: String): ProofScript {
            val actions = mutableListOf<Action>()
            for (raw in text.lines()) {
                val line = raw.substringBefore('#').trim()
                if (line.isEmpty()) continue
                val parts = line.split(Regex("\\s+"))
                when (parts[0].lowercase()) {
                    "wait" -> actions += Action.Wait(parts[1].toLong())
                    "press" -> actions += Action.Press(padKey(parts[1]))
                    "hold" -> actions += Action.Hold(padKey(parts[1]), parts[2].toLong())
                    "quit" -> actions += Action.Quit
                    else -> error("unknown proof script action: $line")
                }
            }
            return ProofScript(actions)
        }

        fun fromEnvironment(mode: String): ProofScript? {
            val path = System.getenv("JOEY64_PROOF_SCRIPT_$mode".uppercase())
                ?: System.getenv("JOEY64_PROOF_SCRIPT")
                ?: return null
            val file = File(path)
            if (!file.isFile) {
                System.err.println("joey64: proof script $path not found")
                return null
            }
            // Round-trip runs: each mode's script runs once, so returning
            // to the launcher does not replay the press that left it.
            if (System.getenv("JOEY64_PROOF_SCRIPT_ONCE") == "1") {
                val marker = File(
                    com.joeysretro.joey64.linux.run.RunContract.runDir(),
                    "proof-script-$mode.done")
                if (marker.exists()) return null
                marker.parentFile?.mkdirs()
                marker.writeText("done\n")
            }
            return parse(file.readText())
        }

        private fun padKey(name: String): Int = when (name.lowercase()) {
            "up" -> PadKey.DPAD_UP
            "down" -> PadKey.DPAD_DOWN
            "left" -> PadKey.DPAD_LEFT
            "right" -> PadKey.DPAD_RIGHT
            "a" -> PadKey.BUTTON_A
            "b" -> PadKey.BUTTON_B
            else -> error("unknown proof script key: $name")
        }
    }
}
