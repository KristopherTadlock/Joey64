package com.joeysretro.joey64.launcher.settings

import androidx.datastore.core.handlers.ReplaceFileCorruptionHandler
import androidx.datastore.preferences.core.Preferences

/** Shared handler (item 4); kept name for the golden test. */
internal fun damagedPreferencesHandler(what: String): ReplaceFileCorruptionHandler<Preferences> =
    com.joeysretro.joey64.platform.damagedPreferencesHandler(what)
