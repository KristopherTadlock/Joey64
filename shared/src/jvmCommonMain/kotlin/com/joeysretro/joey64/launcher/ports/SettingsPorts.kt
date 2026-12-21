package com.joeysretro.joey64.launcher.ports

import com.joeysretro.joey64.StrId
import com.joeysretro.joey64.platform.KeyValueStore

/**
 * Item 8 section 5: the seams Settings defines and later items fill.
 * Android's actuals wrap today's classes; Linux's stand-ins keep the
 * stored values until items 13/14 land.
 */

/** Appearance › Language. Applying a locale is an OS API; item 13 applies it on Linux. */
interface AppLanguageService {
    /** "", "en", then the translations in this build. */
    fun choices(): List<String>
    /** The language picked in Settings, "" for Match system. */
    fun chosen(): String
    /** Applies [tag]; may restart the UI scene. */
    fun choose(tag: String)
    /** Sets the language without a screen to recreate (a restored backup). */
    fun restore(tag: String) { choose(tag) }
    /** A language's name written in itself; "" is the caller's Match system words. */
    fun name(tag: String): String = languageName(tag)
}

/** A language's name in itself (LanguageRules, item 13 section 7). */
fun languageName(tag: String): String =
    com.joeysretro.joey64.launcher.text.LanguageRules.languageNameOf(tag)

/**
 * The stored-language service over [LanguageRules] (item 13 section 7):
 * the tag lives in the `language` prefs under `tag` (the same file and key
 * Android uses below API 33). [onApply] is the platform's apply step
 * (Linux: Locale.setDefault + scene rebuild); without one the choice takes
 * effect at the next start.
 */
open class StoredLanguage(
    kv: (String) -> KeyValueStore,
    translations: List<String>,
    private val onApply: (String) -> Unit = {},
) : AppLanguageService {
    val rules = com.joeysretro.joey64.launcher.text.LanguageRules(translations) {
        kv(com.joeysretro.joey64.launcher.text.LanguageRules.PREFS)
    }
    override fun choices(): List<String> = rules.choices()
    override fun chosen(): String = rules.storedTag()
    override fun choose(tag: String) {
        rules.storeChoice(tag)
        onApply(tag)
    }
    override fun restore(tag: String) {
        rules.restoreTag(tag, chosen())?.let(onApply)
    }
}

/**
 * One project Joey64 ships or uses, as Settings › About › Open-source
 * licences lists it. [files] are in the bundled `licenses/` assets, shown
 * one after the other. Each platform supplies its own list (Android
 * today's OSS_ENTRIES in :app; item 14 supplies Linux's).
 */
data class OssEntry(
    val group: String,
    val name: String,
    /** Short, for the list ("GPL 2.0+"). */
    val licence: String,
    /** Long, for the text popup's subtitle ("GPL 2.0 or later"). */
    val licenceLong: String,
    val url: String,
    val files: List<String>,
    /** What it's for, under its name in the list. */
    val note: StrId? = null,
)

/** Joey64's own licence, for About's "Joey64 is free software" row. */
val JOEY64_LICENCE = OssEntry("", "Joey64", "GPL 3.0+", "GPL 3.0 or later", "github.com/JoeysRetroHandhelds/joey64",
    listOf("joey64.txt", "gpl-3.0.txt"))
