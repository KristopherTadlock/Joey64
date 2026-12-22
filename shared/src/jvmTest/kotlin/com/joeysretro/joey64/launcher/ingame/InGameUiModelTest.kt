package com.joeysretro.joey64.launcher.ingame

import androidx.compose.ui.geometry.Rect
import com.joeysretro.joey64.achievements.PopupSpot
import com.joeysretro.joey64.achievements.RaOptions
import com.joeysretro.joey64.game.Ticker
import com.joeysretro.joey64.onscreen.OnScreen
import com.joeysretro.joey64.onscreen.StatsCorner
import com.joeysretro.joey64.onscreen.StatsMode
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** A manual clock + ticker: time only moves when the test moves it. */
class ManualTicker(var now: Long = 0) : Ticker {
    private class Job(val at: Long, val run: () -> Unit) { var cancelled = false }
    private val jobs = mutableListOf<Job>()
    override fun after(delayMs: Long, run: () -> Unit): Ticker.Handle {
        val job = Job(now + delayMs, run)
        jobs += job
        return object : Ticker.Handle { override fun cancel() { job.cancelled = true } }
    }
    fun advanceTo(t: Long) {
        now = t
        while (true) {
            val job = jobs.filter { !it.cancelled && it.at <= now }.minByOrNull { it.at } ?: break
            jobs.remove(job)
            job.run()
        }
    }
}

class InGameUiModelTest {
    private fun model(
        ticker: ManualTicker = ManualTicker(),
        said: MutableList<String> = mutableListOf(),
        options: RaOptions = RaOptions(),
        allowGpuTrial: Boolean = true,
    ) = InGameUiModel(
        clock = { ticker.now },
        ticker = ticker,
        announcer = Announcer { said += it },
        raOptions = { options },
        allowGpuTrial = allowGpuTrial,
    )

    private fun pop(key: String, kind: InGamePopup.Kind = InGamePopup.Kind.Saved, stayMs: Long? = null) =
        InGamePopup(key, kind, "Label", key, "line", stayMs = stayMs)

    @Test fun `nothing shown costs nothing`() {
        val m = model()
        assertFalse(m.anythingShown.value)
        assertNull(m.popup.value)
        m.show(pop("a"))
        assertTrue(m.anythingShown.value)
    }

    @Test fun `queue advances on the ticker and same key replaces`() {
        val ticker = ManualTicker()
        val m = model(ticker)
        m.show(pop("a"))
        m.show(pop("b"))
        assertEquals("a", m.popup.value?.key)
        ticker.advanceTo(4_999)
        assertEquals("a", m.popup.value?.key)
        ticker.advanceTo(5_000)
        assertEquals("b", m.popup.value?.key)
        ticker.advanceTo(10_000)
        assertNull(m.popup.value)
        assertFalse(m.anythingShown.value)
        m.show(pop("slot"))
        ticker.advanceTo(13_000)
        m.show(InGamePopup("slot", InGamePopup.Kind.Slot, "Save state", "Slot 3", ""))
        assertEquals("Slot 3", m.popup.value?.name)
        ticker.advanceTo(17_999)
        assertEquals("slot", m.popup.value?.key)
        ticker.advanceTo(18_000)
        assertNull(m.popup.value)
    }

    @Test fun `until-hidden lets newer show and comes back, hide waiting drops it`() {
        val ticker = ManualTicker()
        val m = model(ticker)
        m.show(pop("paused", InGamePopup.Kind.Paused, stayMs = PopupQueue.UNTIL_HIDDEN))
        m.show(pop("volume", InGamePopup.Kind.Volume))
        assertEquals("volume", m.popup.value?.key)
        ticker.advanceTo(5_000)
        assertEquals("paused", m.popup.value?.key)
        m.show(pop("volume", InGamePopup.Kind.Volume))
        m.hide("paused", waiting = true)
        ticker.advanceTo(10_000)
        assertNull(m.popup.value)
    }

    @Test fun `hide of a waiting pop-up without waiting keeps it`() {
        val ticker = ManualTicker()
        val m = model(ticker)
        m.show(pop("a"))
        m.show(pop("progress", InGamePopup.Kind.Progress))
        m.hide("progress")
        ticker.advanceTo(5_000)
        assertEquals("progress", m.popup.value?.key)
        m.hide("progress")
        assertNull(m.popup.value)
    }

    @Test fun `on-screen switches filter and the stats corner moves pop-ups`() {
        val m = model(options = RaOptions(popPlace = PopupSpot.TopRight, popSeconds = 3))
        m.onScreen = OnScreen(stats = StatsMode.Simple, corner = StatsCorner.TopRight, popStates = false)
        m.show(pop("saved"))
        assertNull(m.popup.value)
        // An answer to a press shows with its switch off.
        m.show(InGamePopup("undo", InGamePopup.Kind.Undo, "", "Nothing to undo", "", answer = true))
        assertEquals("undo", m.popup.value?.key)
        assertEquals(PopupSpot.TopLeft, m.popupSpot)
        // Problems always show.
        val m2 = model()
        m2.onScreen = OnScreen(popStates = false, popScreenshots = false, popReset = false)
        m2.show(pop("problem", InGamePopup.Kind.Problem))
        assertEquals("problem", m2.popup.value?.key)
        assertEquals(PopupSpot.TopLeft, m2.popupSpot)
    }

    @Test fun `tapAt hits reported boxes in order`() {
        val m = model()
        m.show(pop("ach-7", InGamePopup.Kind.Achievement))
        m.popupBox = Rect(0f, 0f, 100f, 50f)
        m.setChallengeBadges(listOf(3, 7), listOf(null, null), listOf("0:12"))
        m.badgeBox = Rect(500f, 400f, 640f, 480f)
        m.timerBox = Rect(500f, 440f, 640f, 480f)
        assertEquals(InGameUiModel.Tap.Popup(m.popup.value!!), m.tapAt(50f, 25f))
        assertEquals(InGameUiModel.Tap.Timer, m.tapAt(550f, 460f))
        assertEquals(InGameUiModel.Tap.Badges(7), m.tapAt(550f, 410f))
        assertNull(m.tapAt(300f, 240f))
        m.setChallengeBadges(emptyList(), emptyList(), emptyList())
        assertNull(m.tapAt(550f, 460f))
        assertFalse(m.badges.value.shown)
    }

    @Test fun `announcer says each pop-up once and throttles repeats`() {
        val ticker = ManualTicker()
        val said = mutableListOf<String>()
        val m = model(ticker, said)
        m.show(InGamePopup("volume", InGamePopup.Kind.Volume, "", "50%", ""))
        m.show(InGamePopup("volume", InGamePopup.Kind.Volume, "", "60%", ""))
        m.show(InGamePopup("volume", InGamePopup.Kind.Volume, "", "70%", ""))
        assertEquals(listOf("50%"), said)
        ticker.advanceTo(1_000)
        assertEquals(listOf("50%", "70%"), said)
        m.show(InGamePopup("saved", InGamePopup.Kind.Saved, "*Slot 1* saved", "", ""))
        assertEquals(listOf("50%", "70%", "Slot 1 saved"), said)
    }

    @Test fun `stats net chip and held drive anythingShown`() {
        val m = model()
        m.setStats(StatsFrame(emptyList()))
        assertTrue(m.anythingShown.value)
        m.setStats(null)
        m.setNetPlayers(listOf(com.joeysretro.joey64.netplay.NetPlayer(1, "a", 5)), statsTopRight = true)
        assertTrue(m.anythingShown.value)
        assertTrue(m.statsTopRight)
        m.setNetPlayers(emptyList(), statsTopRight = false)
        assertFalse(m.anythingShown.value)
        m.screen = PauseScreen.Menu()
        assertTrue(m.anythingShown.value)
        m.destroy()
        assertFalse(m.anythingShown.value)
    }

    @Test fun `gpu trial cards never show where they are not allowed`() {
        val linux = model(allowGpuTrial = false)
        linux.screen = PauseScreen.GpuTry("a", "b", false, emptyList(), 0.5f)
        assertNull(linux.screen)
        linux.screen = PauseScreen.GpuNone(emptyList(), reportsOn = true)
        assertNull(linux.screen)
        linux.screen = PauseScreen.Menu()
        assertTrue(linux.screen is PauseScreen.Menu)
        val android = model(allowGpuTrial = true)
        android.screen = PauseScreen.GpuNone(emptyList(), reportsOn = true)
        assertTrue(android.screen is PauseScreen.GpuNone)
    }
}

class PauseMenuRowsTest {
    private fun ids(hardcore: Boolean?, inRoom: Boolean, hasSet: Boolean) =
        pauseMenuRows(hardcore, inRoom, hasSet).map { it.id }

    @Test fun `casual order without a set`() {
        assertEquals(
            listOf(
                PauseMenuRowId.Resume, PauseMenuRowId.Save, PauseMenuRowId.Load,
                PauseMenuRowId.GameSettings, PauseMenuRowId.Paks, PauseMenuRowId.Cheats,
                PauseMenuRowId.Reset, PauseMenuRowId.Quit,
            ),
            ids(hardcore = null, inRoom = false, hasSet = false),
        )
    }

    @Test fun `hardcore locks load and cheats and achievements joins`() {
        val rows = pauseMenuRows(hardcore = true, inRoom = false, hasAchievements = true)
        assertEquals(
            listOf(
                PauseMenuRowId.Resume, PauseMenuRowId.Save, PauseMenuRowId.Load,
                PauseMenuRowId.GameSettings, PauseMenuRowId.Paks, PauseMenuRowId.Cheats,
                PauseMenuRowId.Hardcore, PauseMenuRowId.Achievements,
                PauseMenuRowId.Reset, PauseMenuRowId.Quit,
            ),
            rows.map { it.id },
        )
        assertTrue(rows.single { it.id == PauseMenuRowId.Load }.locked)
        assertTrue(rows.single { it.id == PauseMenuRowId.Cheats }.locked)
        assertFalse(rows.single { it.id == PauseMenuRowId.Save }.locked)
    }

    @Test fun `casual with hardcore offered is unlocked`() {
        val rows = pauseMenuRows(hardcore = false, inRoom = false, hasAchievements = false)
        assertTrue(PauseMenuRowId.Hardcore in rows.map { it.id })
        assertTrue(rows.none { it.locked })
    }

    @Test fun `a room greys save load cheats reset and quit leaves`() {
        val rows = pauseMenuRows(hardcore = null, inRoom = true, hasAchievements = true)
        assertEquals(PauseMenuRowId.LeaveRoom, rows.last().id)
        assertTrue(PauseMenuRowId.Quit !in rows.map { it.id })
        for (id in listOf(PauseMenuRowId.Save, PauseMenuRowId.Load, PauseMenuRowId.Cheats, PauseMenuRowId.Reset)) {
            assertTrue(rows.single { it.id == id }.blocked, "$id blocked in a room")
        }
        assertTrue(rows.none { it.locked })
    }
}
