package com.joeysretro.joey64.launcher.text

import com.joeysretro.joey64.platform.KeyValueStore
import java.util.Locale

/**
 * Item 13 section 7: the language rules both platforms call, lifted out of
 * Android's AppLanguage. The choices, names, the `language` key-value file
 * (`tag`, `reopen_settings`), the restore guard, the
 * English-where-no-translation rule and the log line live here; how a
 * language is applied (LocaleManager / Locale.setDefault + scene rebuild)
 * stays in each platform's actual.
 */
class LanguageRules(
    /** The translations in this build, as language tags (BuildInfo.translations). */
    val translations: List<String>,
    private val kv: () -> KeyValueStore,
) {
    fun available(): List<String> = translations

    /** The Language setting's choices: Match system (""), English, then each translation. */
    fun choices(): List<String> = listOf("", "en") + translations

    /** A language's name written in itself; "" is the caller's own Match system words. */
    fun name(tag: String): String = languageNameOf(tag)

    /** The stored tag ("" for Match system), as Android before 13 and Linux keep it. */
    fun storedTag(): String = kv().getString(KEY, "") ?: ""

    /** Store [tag] and the reopen flag (a pick in Settings). */
    fun storeChoice(tag: String) {
        kv().edit().putString(KEY, tag).putBoolean(REOPEN, true).commit()
    }

    /**
     * The restore guard: a tag this build has no translation for is left
     * alone. Returns the tag to apply, or null when nothing should change
     * ([current] is what the platform says is chosen now).
     */
    fun restoreTag(tag: String, current: String): String? {
        if (tag.isNotEmpty() && tag != "en" && tag !in translations) return null
        if (tag == current) return null
        kv().edit().putString(KEY, tag).commit()
        return tag
    }

    /** True once after a pick: the launcher that starts again opens on Settings. */
    fun takeReopen(): Boolean {
        val p = kv()
        if (!p.getBoolean(REOPEN, false)) return false
        p.edit().putBoolean(REOPEN, false).apply()
        return true
    }

    /**
     * English where there is no translation (issue #10): a language that is
     * not English, not a debug pseudo-locale and not translated resolves as
     * English, plurals and digits included.
     */
    fun needsEnglish(language: String, country: String, translated: Boolean): Boolean {
        if (language == "en") return false
        if (country == "XA" || country == "XB") return false
        return !translated
    }

    /** [needsEnglish] against this build's translation list (Linux's form). */
    fun needsEnglish(locale: Locale): Boolean {
        val tag = locale.toLanguageTag()
        val translated = tag in translations || locale.language in translations
        return needsEnglish(locale.language, locale.country, translated)
    }

    /**
     * The tag a stored choice resolves to: "" (Match system) takes
     * [systemTag]; a choice with no translation resolves as English.
     */
    fun resolveTag(chosen: String, systemTag: String): String {
        val tag = chosen.ifEmpty { systemTag }
        if (tag.isEmpty() || tag == "en") return "en"
        val locale = Locale.forLanguageTag(tag)
        return if (needsEnglish(locale)) "en" else tag
    }

    /** For the session log: the device's language, the setting, and the one the text uses. */
    fun logLine(deviceTags: String, chosen: String, usedTags: String, english: Boolean, sample: String = ""): String {
        val picked = chosen.ifEmpty { "match system" }
        return "language: $deviceTags, setting $picked, text in $usedTags" +
            (if (english) " (no translation: English plurals and digits)" else "") + sample
    }

    companion object {
        const val PREFS = "language"
        const val KEY = "tag"
        const val REOPEN = "reopen_settings"

        /** A language's name in itself, as AppLanguage.name has always given it. */
        fun languageNameOf(tag: String): String = when (tag) {
            "en" -> "English"
            "zh-CN" -> "简体中文"
            "zh-TW" -> "繁體中文"
            else -> Locale.forLanguageTag(tag).let { l ->
                l.getDisplayName(l).replaceFirstChar { it.titlecase(l) }
            }
        }

        /**
         * A POSIX locale variable's value as a language tag: "zh_TW.UTF-8"
         * to "zh-TW", "C"/"POSIX" (and unset/blank) to "en", modifiers and
         * codesets dropped ("de_DE@euro" to "de-DE").
         */
        fun posixTag(value: String?): String {
            val v = value?.trim().orEmpty()
            if (v.isEmpty() || v == "C" || v == "POSIX" ||
                v.startsWith("C.") || v.startsWith("POSIX.")
            ) return "en"
            val base = v.substringBefore('.').substringBefore('@')
            val parts = base.split('_').filter { it.isNotEmpty() }
            if (parts.isEmpty()) return "en"
            val language = parts[0].lowercase(Locale.ROOT)
            val country = parts.getOrNull(1)?.uppercase(Locale.ROOT)
            return if (country.isNullOrEmpty()) language else "$language-$country"
        }

        /** Match system on Linux: the first set of LC_ALL, LC_MESSAGES, LANG. */
        fun systemTag(env: Map<String, String>): String =
            posixTag(env["LC_ALL"]?.takeIf { it.isNotBlank() }
                ?: env["LC_MESSAGES"]?.takeIf { it.isNotBlank() }
                ?: env["LANG"])
    }
}
