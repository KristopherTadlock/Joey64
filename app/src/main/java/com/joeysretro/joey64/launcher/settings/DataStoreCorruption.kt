package com.joeysretro.joey64.launcher.settings

import androidx.datastore.core.handlers.ReplaceFileCorruptionHandler
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.emptyPreferences
import com.joeysretro.joey64.JLog

/**
 * A damaged preferences file starts over from empty instead of throwing on
 * every read (the launcher would close at each start; code audit 3, M10).
 * One factory for both stores so the golden test exercises the production
 * handler, and so both log the same way.
 */
internal fun damagedPreferencesHandler(what: String): ReplaceFileCorruptionHandler<Preferences> =
    ReplaceFileCorruptionHandler {
        JLog.e("Joey64Settings", "$what were damaged: starting from empty ($it)")
        emptyPreferences()
    }
