package com.joeysretro.joey64.launcher.text

import android.content.Context
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext

/** [Words] from [context]'s resources, read each time (never at class init), so they follow the locale. */
class ContextWords(private val context: Context) : Words {
    // AppLanguage: English plurals and digits where there's no translation, also from the application's context.
    override fun get(id: com.joeysretro.joey64.StrId, vararg args: Any): String {
        checkResArgs(id, args)
        return AppLanguage.resources(context).let { if (args.isEmpty()) it.getString(com.joeysretro.joey64.ResTable.string(id)) else it.getString(com.joeysretro.joey64.ResTable.string(id), *args) }
    }
    override fun plural(id: com.joeysretro.joey64.PluralId, count: Int, vararg args: Any): String =
        AppLanguage.resources(context).let { if (args.isEmpty()) it.getQuantityString(com.joeysretro.joey64.ResTable.plural(id), count) else it.getQuantityString(com.joeysretro.joey64.ResTable.plural(id), count, *args) }
}

/** [Words] for the composition's context; made again when the configuration (the locale) changes. */
@Composable
fun rememberWords(): Words {
    val context = LocalContext.current
    val conf = LocalConfiguration.current
    return remember(context, conf) { ContextWords(context) }
}

/** A Str id through this context's resources: getString of the exact R id it always was. */
fun android.content.Context.strText(id: com.joeysretro.joey64.StrId, vararg args: Any): String {
    checkResArgs(id, args)
    return if (args.isEmpty()) getString(com.joeysretro.joey64.ResTable.string(id))
    else getString(com.joeysretro.joey64.ResTable.string(id), *args)
}

/** A Plurals id through these resources; see [strText]. */
fun android.content.res.Resources.pluralText(id: com.joeysretro.joey64.PluralId, count: Int, vararg args: Any): String =
    if (args.isEmpty()) getQuantityString(com.joeysretro.joey64.ResTable.plural(id), count)
    else getQuantityString(com.joeysretro.joey64.ResTable.plural(id), count, *args)
