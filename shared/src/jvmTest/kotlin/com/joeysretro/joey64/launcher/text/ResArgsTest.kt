package com.joeysretro.joey64.launcher.text

import com.joeysretro.joey64.Str
import org.junit.Assert.assertThrows
import org.junit.Test

/** Literal-% strings (formatted="false") must refuse format arguments. */
class ResArgsTest {
    @Test fun literalPercentRefusesArgs() {
        checkResArgs(Str.crop_exact_help, emptyArray())
        assertThrows(IllegalArgumentException::class.java) {
            checkResArgs(Str.crop_exact_help, arrayOf<Any>(5))
        }
    }

    @Test fun ordinaryStringsTakeArgs() {
        checkResArgs(Str.hint_ok, arrayOf<Any>(5))
    }
}
