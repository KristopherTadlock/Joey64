package com.joeysretro.joey64.game

import com.joeysretro.joey64.launcher.ingame.InGameUiModel
import com.joeysretro.joey64.launcher.ingame.PauseScreen
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** The card while the core builds a game's pipelines before its first picture. */
class GamePrepareTest {
    private val answers = HashMap<String, Any?>()
    private val fake = FakeGameHost(answers)
    private val ticker = FakeTicker()
    private val ui = InGameUiModel({ ticker.now }, ticker)
    private var menu = false
    private val prepare = GamePrepare(fake.host, ui, ticker, { "Game" }, { 109 }, { false }) { menu }

    private fun core(state: Int, done: Int = 0, total: Int = 0) { answers["corePrepare"] = state.toLong() shl 32 or (total.toLong() shl 16) or done.toLong() }

    @Test fun aGameWithNothingToBuildShowsNothing() {
        core(0)
        prepare.watch()
        ticker.pass(3_000)
        assertNull(ui.screen)
        answers["framesDrawn"] = 1
        ticker.pass(1_000)
        // The first picture ends the watch.
        val asked = fake.calls.size
        ticker.pass(60_000)
        assertEquals(asked, fake.calls.size)
    }

    @Test fun buildingIsSaidAfterHalfASecondWithTheTimeLeft() {
        core(2, 0, 100)
        prepare.watch()
        ticker.pass(400)
        assertNull(ui.screen)
        for (n in 1..50) { core(2, n, 100); ticker.pass(200) }
        val card = assertIs<PauseScreen.Preparing>(ui.screen)
        assertEquals(100, card.total)
        assertTrue(card.done >= 49)
        assertEquals(10, card.left) // 50 more at 5 a second
        core(0, 100, 100)
        ticker.pass(200)
        assertNull(ui.screen)
    }

    @Test fun theMenuIsNotCovered() {
        menu = true
        ui.screen = PauseScreen.Menu()
        core(2, 1, 10)
        prepare.watch()
        ticker.pass(2_000)
        assertIs<PauseScreen.Menu>(ui.screen)
    }
}
