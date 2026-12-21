package com.joeysretro.joey64.linux.system

import com.joeysretro.joey64.JLog
import com.joeysretro.joey64.launcher.ports.StoredLanguage
import com.joeysretro.joey64.launcher.text.LanguageRules
import com.joeysretro.joey64.platform.KeyValueStore
import java.util.Locale

/**
 * Item 13 section 7: Linux's language actual. The stored tag and rules are
 * shared ([LanguageRules] through [StoredLanguage]); Match system reads
 * LC_ALL > LC_MESSAGES > LANG, an untranslated language resolves as
 * English (plurals and digits too), and applying is Locale.setDefault
 * before the scene is built. A pick in Settings writes the tag and the
 * reopen flag, applies the locale, and rebuilds the scene, which opens on
 * Settings again through the reopen flag — Android's recreate, in shell
 * terms.
 */
class LinuxAppLanguage(
    kv: (String) -> KeyValueStore,
    translations: List<String>,
    private val env: Map<String, String> = System.getenv(),
    /** Rebuild the scene in the new language; set by Main once it is up. */
    var rebuild: () -> Unit = {},
) : StoredLanguage(kv, translations, onApply = {}) {

    @Volatile private var appliedTag: String? = null

    /** The tag the text is in now (resolved, never ""). */
    fun currentTag(): String =
        appliedTag ?: rules.resolveTag(chosen(), LanguageRules.systemTag(env))

    /**
     * Apply the stored choice before the scene is built (or again after a
     * restore). Returns the resolved tag. Does not rebuild: the caller is
     * about to build, or rebuilds itself.
     */
    fun applyAtStart(): String {
        val systemTag = LanguageRules.systemTag(env)
        val tag = rules.resolveTag(chosen(), systemTag)
        Locale.setDefault(Locale.forLanguageTag(tag))
        appliedTag = tag
        JLog.i(TAG, rules.logLine(systemTag, chosen(), tag, english = tag == "en" &&
            chosen().ifEmpty { systemTag } != "en"))
        return tag
    }

    override fun choose(tag: String) {
        rules.storeChoice(tag)
        applyAtStart()
        rebuild()
    }

    override fun restore(tag: String) {
        rules.restoreTag(tag, chosen()) ?: return
        applyAtStart()
        rebuild()
    }

    companion object {
        private const val TAG = "Joey64Language"
    }
}
