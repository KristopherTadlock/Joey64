package com.joeysretro.joey64.launcher.text

import com.joeysretro.joey64.platform.JvmKeyValueStore
import java.util.Locale
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

/** Item 13 section 7: the shared language rules and POSIX locale parsing. */
class LanguageRulesTest {
    @get:Rule val tmp = TemporaryFolder()

    // One store instance, as the platforms' kv factories cache theirs.
    private val store by lazy { JvmKeyValueStore(tmp.root, LanguageRules.PREFS) }
    private fun rules(translations: List<String> = listOf("zh-CN", "zh-TW", "de")) =
        LanguageRules(translations) { store }

    @Test fun choicesAndNames() {
        val r = rules()
        assertEquals(listOf("", "en", "zh-CN", "zh-TW", "de"), r.choices())
        assertEquals("English", r.name("en"))
        assertEquals("简体中文", r.name("zh-CN"))
        assertEquals("繁體中文", r.name("zh-TW"))
    }

    @Test fun storeChoiceAndTakeReopenOnce() {
        val r = rules()
        assertEquals("", r.storedTag())
        assertFalse(r.takeReopen())
        r.storeChoice("zh-TW")
        assertEquals("zh-TW", r.storedTag())
        assertTrue(r.takeReopen())
        assertFalse(r.takeReopen())
    }

    @Test fun restoreGuard() {
        val r = rules()
        // No translation in this build: left alone.
        assertNull(r.restoreTag("fr", ""))
        assertEquals("", r.storedTag())
        // Same as current: nothing to do.
        assertNull(r.restoreTag("", ""))
        // A real change applies and stores.
        assertEquals("de", r.restoreTag("de", ""))
        assertEquals("de", r.storedTag())
        assertEquals("", r.restoreTag("", "de"))
    }

    @Test fun needsEnglish() {
        val r = rules()
        assertFalse(r.needsEnglish("en", "US", translated = false))
        assertFalse(r.needsEnglish("en", "XA", translated = false)) // pseudo-locale
        assertFalse(r.needsEnglish("zh", "CN", translated = true))
        assertTrue(r.needsEnglish("fr", "FR", translated = false))
        assertFalse(r.needsEnglish(Locale.forLanguageTag("zh-TW")))
        assertFalse(r.needsEnglish(Locale.forLanguageTag("de-DE"))) // language-only entry
        assertTrue(r.needsEnglish(Locale.forLanguageTag("fr-FR")))
    }

    @Test fun resolveTag() {
        val r = rules()
        assertEquals("en", r.resolveTag("", "en"))
        assertEquals("zh-TW", r.resolveTag("", "zh-TW"))
        assertEquals("en", r.resolveTag("", "fr-FR")) // untranslated system: English
        assertEquals("zh-CN", r.resolveTag("zh-CN", "en"))
        assertEquals("en", r.resolveTag("fr", "zh-CN")) // untranslated choice: English
    }

    @Test fun posixTag() {
        assertEquals("zh-TW", LanguageRules.posixTag("zh_TW.UTF-8"))
        assertEquals("de-DE", LanguageRules.posixTag("de_DE@euro"))
        assertEquals("en", LanguageRules.posixTag("C"))
        assertEquals("en", LanguageRules.posixTag("POSIX"))
        assertEquals("en", LanguageRules.posixTag("C.UTF-8"))
        assertEquals("en", LanguageRules.posixTag(null))
        assertEquals("en", LanguageRules.posixTag(""))
        assertEquals("en-US", LanguageRules.posixTag("en_US.UTF-8"))
    }

    @Test fun systemTagPrecedence() {
        assertEquals("zh-CN", LanguageRules.systemTag(
            mapOf("LC_ALL" to "zh_CN.UTF-8", "LC_MESSAGES" to "de_DE", "LANG" to "fr_FR")))
        assertEquals("de-DE", LanguageRules.systemTag(
            mapOf("LC_MESSAGES" to "de_DE.UTF-8", "LANG" to "fr_FR")))
        assertEquals("fr-FR", LanguageRules.systemTag(mapOf("LANG" to "fr_FR.UTF-8")))
        assertEquals("en", LanguageRules.systemTag(emptyMap()))
        // A blank LC_ALL does not shadow LANG.
        assertEquals("fr-FR", LanguageRules.systemTag(
            mapOf("LC_ALL" to " ", "LANG" to "fr_FR.UTF-8")))
    }
}
