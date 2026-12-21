package com.joeysretro.joey64.launcher.text

import com.joeysretro.joey64.PluralId
import com.joeysretro.joey64.StrId

/**
 * UI words from the string resources (issue #10), for code outside composition that builds text (helpers, models).
 * Plain JVM tests give their own, which reads res/values/strings.xml (test TestWords), so they keep checking the English.
 *
 * The ids are the typed Str/Plurals ids (see ResId.kt) — names, not Android
 * R ids; the value classes keep them out of stringResource/getString. Each
 * platform's Words actual resolves them its own way (Android through
 * ResTable). With no format arguments the text is not formatted, so
 * literal-% strings render as written.
 */
interface Words {
    fun get(id: StrId, vararg args: Any): String
    fun plural(id: PluralId, count: Int, vararg args: Any): String
}
