package com.joeysretro.joey64.launcher.ports

import com.joeysretro.joey64.StrId
import com.joeysretro.joey64.platform.KeyValueStore
import java.util.Locale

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

/** A language's name in itself, as AppLanguage.name has always given it. */
fun languageName(tag: String): String = when (tag) {
    "en" -> "English"
    "zh-CN" -> "简体中文"
    "zh-TW" -> "繁體中文"
    else -> Locale.forLanguageTag(tag).let { l -> l.getDisplayName(l).replaceFirstChar { it.titlecase(l) } }
}

/**
 * Linux until item 13: the tag is stored in the `language` prefs under
 * `tag` (the same file and key Android uses below API 33), taking effect
 * at the next start.
 */
class StoredLanguage(
    private val kv: (String) -> KeyValueStore,
    private val translations: List<String>,
) : AppLanguageService {
    override fun choices(): List<String> = listOf("", "en") + translations
    override fun chosen(): String = kv("language").getString("tag", "") ?: ""
    override fun choose(tag: String) {
        kv("language").edit().putString("tag", tag).putBoolean("reopen_settings", true).commit()
    }
    override fun restore(tag: String) {
        if (tag.isNotEmpty() && tag != "en" && tag !in translations) return
        if (tag == chosen()) return
        kv("language").edit().putString("tag", tag).commit()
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
