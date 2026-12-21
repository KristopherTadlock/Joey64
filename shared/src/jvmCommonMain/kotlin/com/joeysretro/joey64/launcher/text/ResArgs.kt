package com.joeysretro.joey64.launcher.text

import com.joeysretro.joey64.StrId
import com.joeysretro.joey64.literalPercentStrIds

/**
 * Guard for literal-% strings (formatted="false" in strings.xml): passing
 * format arguments would run String.format over text like "5% louder" and
 * throw or mangle it. Every resolver (resString actuals, Words, strText)
 * calls this so the mistake fails loudly at the call site in tests instead
 * of crashing a popup on device.
 */
fun checkResArgs(id: StrId, args: Array<out Any>) {
    require(args.isEmpty() || id.value !in literalPercentStrIds) {
        "Str id ${id.value} is a literal-% string (formatted=false); it takes no format arguments"
    }
}
