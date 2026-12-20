package com.joeysretro.joey64.launcher.text

/**
 * UI words from the string resources (issue #10), for code outside composition that builds text (helpers, models).
 * Plain JVM tests give their own, which reads res/values/strings.xml (test TestWords), so they keep checking the English.
 *
 * The ids are the Str/Plurals names' ids (see Res.kt): on Android they are the R ids
 * unchanged today, and each platform's Words actual resolves them its own way.
 */
interface Words {
    fun get(id: Int, vararg args: Any): String
    fun plural(id: Int, count: Int, vararg args: Any): String
}
