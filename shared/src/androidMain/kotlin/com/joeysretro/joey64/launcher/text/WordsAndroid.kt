package com.joeysretro.joey64.launcher.text

import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import com.joeysretro.joey64.PluralId
import com.joeysretro.joey64.StrId

/**
 * Words over a context's resources through the installed ResIds table.
 * ScreenHost provides the app's ContextWords (with AppLanguage's English
 * fallback) through LocalWords; this is the fallback outside it, where
 * the composition's context is already the activity's overridden one.
 */
class ResIdsWords(private val context: android.content.Context) : Words {
    override fun get(id: StrId, vararg args: Any): String {
        checkResArgs(id, args)
        val r = ResIds.lookup(ResIds.stringKeys, ResIds.strings, id.value)
        return if (args.isEmpty()) context.getString(r) else context.getString(r, *args)
    }
    override fun plural(id: PluralId, count: Int, vararg args: Any): String {
        val r = ResIds.lookup(ResIds.pluralKeys, ResIds.plurals, id.value)
        return if (args.isEmpty()) context.resources.getQuantityString(r, count)
        else context.resources.getQuantityString(r, count, *args)
    }
}

@Composable
actual fun rememberWords(): Words {
    LocalWords.current?.let { return it }
    val context = LocalContext.current
    val conf = LocalConfiguration.current
    return remember(context, conf) { ResIdsWords(context) }
}
