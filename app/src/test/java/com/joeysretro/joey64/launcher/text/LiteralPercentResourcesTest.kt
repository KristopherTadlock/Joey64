package com.joeysretro.joey64.launcher.text

import android.content.Context
import androidx.compose.runtime.AbstractApplier
import androidx.compose.runtime.Composition
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.MonotonicFrameClock
import androidx.compose.runtime.Recomposer
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import com.joeysretro.joey64.ResTable
import com.joeysretro.joey64.Str
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

/**
 * Literal-% strings (formatted="false") through the real Android
 * resolvers, against the real compiled resources (Robolectric).
 *
 * Each resolver has a no-argument path that must not format: spreading
 * an empty vararg into the formatting overload (getString(id, *args),
 * stringResource(id, *args)) throws on a bare % -- "5% louder" is not a
 * format spec. TestWords cannot see that difference (it reads
 * strings.xml and formats in Java), so this resolves
 * hotkeys_line_volume_up through resString, ContextWords and strText
 * exactly as production does. (TestWords itself is duplicated in :app
 * and :shared jvmTest; that duplication stands -- neither copy can see
 * the other module's test source set.)
 */
@RunWith(RobolectricTestRunner::class)
// SDK 34: the SDK 35/36 sandboxes need a JDK 21 test JVM, and the
// project's unit tests run on JDK 17. Resources formatting is the same.
@Config(sdk = [34])
class LiteralPercentResourcesTest {
    private val context: Context get() = RuntimeEnvironment.getApplication()

    @Before fun installTables() {
        ResTable.install()
    }

    private val expected = "The game's sound 5% louder. Held, it keeps going."

    @Test fun strTextDoesNotFormatLiteralPercent() {
        assertEquals(expected, context.strText(Str.hotkeys_line_volume_up))
    }

    @Test fun contextWordsDoesNotFormatLiteralPercent() {
        assertEquals(expected, ContextWords(context).get(Str.hotkeys_line_volume_up))
    }

    @Test fun resStringDoesNotFormatLiteralPercent() {
        assertEquals(expected, compose { resString(Str.hotkeys_line_volume_up) })
    }

    @Test fun formattedStringsStillFormat() {
        assertEquals("50%", context.strText(Str.ingame_percent, 50))
        assertEquals("50%", ContextWords(context).get(Str.ingame_percent, 50))
        assertEquals("50%", compose { resString(Str.ingame_percent, 50) })
    }

    @Test fun literalPercentRefusesArgsAtEveryResolver() {
        assertThrows(IllegalArgumentException::class.java) {
            context.strText(Str.hotkeys_line_volume_up, 5)
        }
        assertThrows(IllegalArgumentException::class.java) {
            ContextWords(context).get(Str.hotkeys_line_volume_up, 5)
        }
        assertThrows(IllegalArgumentException::class.java) {
            compose { resString(Str.hotkeys_line_volume_up, 5) }
        }
    }

    /** One composition, as WindowTokenTest does it, with the real context. */
    private fun compose(content: @androidx.compose.runtime.Composable () -> String): String {
        var result = ""
        val frameClock = object : MonotonicFrameClock {
            override suspend fun <R> withFrameNanos(onFrame: (Long) -> R): R = onFrame(0L)
        }
        runBlocking(frameClock) {
            val recomposer = Recomposer(coroutineContext)
            val job = launch(kotlinx.coroutines.Dispatchers.Unconfined) {
                recomposer.runRecomposeAndApplyChanges()
            }
            val applier = object : AbstractApplier<Unit>(Unit) {
                override fun insertTopDown(index: Int, instance: Unit) {}
                override fun insertBottomUp(index: Int, instance: Unit) {}
                override fun remove(index: Int, count: Int) {}
                override fun move(from: Int, to: Int, count: Int) {}
                override fun onClear() {}
            }
            val composition = Composition(applier, recomposer)
            composition.setContent {
                CompositionLocalProvider(
                    LocalContext provides context,
                    LocalConfiguration provides context.resources.configuration,
                ) { result = content() }
            }
            composition.dispose()
            recomposer.close()
            job.cancelAndJoin()
        }
        return result
    }
}
