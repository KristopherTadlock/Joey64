package com.joeysretro.joey64.launcher.components

import androidx.compose.runtime.AbstractApplier
import androidx.compose.runtime.Composition
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.MonotonicFrameClock
import androidx.compose.runtime.Recomposer
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertNotSame
import org.junit.Assert.assertSame
import org.junit.Test

/**
 * PressedFocus is keyed by the window token: every pressable in a window and
 * the window's root must see the same token, or focus restore never fires.
 * The first JVM actual remembered a fresh Any() per composable.
 */
class WindowTokenTest {
    private val frameClock = object : MonotonicFrameClock {
        override suspend fun <R> withFrameNanos(onFrame: (Long) -> R): R = onFrame(0L)
    }

    private fun compose(content: @androidx.compose.runtime.Composable () -> Unit) = runBlocking(frameClock) {
        val recomposer = Recomposer(coroutineContext)
        val job = launch(Dispatchers.Unconfined) { recomposer.runRecomposeAndApplyChanges() }
        val applier = object : AbstractApplier<Unit>(Unit) {
            override fun insertTopDown(index: Int, instance: Unit) {}
            override fun insertBottomUp(index: Int, instance: Unit) {}
            override fun remove(index: Int, count: Int) {}
            override fun move(from: Int, to: Int, count: Int) {}
            override fun onClear() {}
        }
        val composition = Composition(applier, recomposer)
        composition.setContent(content)
        composition.dispose()
        recomposer.close()
        job.cancelAndJoin()
    }

    @Test fun oneTokenPerWindow() {
        val seen = mutableListOf<Any>()
        compose {
            seen += rememberWindowToken()
            seen += rememberWindowToken()
            val other = Any()
            CompositionLocalProvider(LocalWindowToken provides other) {
                seen += rememberWindowToken()
                seen += rememberWindowToken()
            }
            seen += rememberWindowToken()
        }
        assertSame(seen[0], seen[1])
        assertSame(seen[2], seen[3])
        assertNotSame(seen[0], seen[2])
        assertSame(seen[0], seen[4])
    }
}
