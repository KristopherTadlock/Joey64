package com.joeysretro.joey64.linux.menus

import com.joeysretro.joey64.launcher.controls.UiInput
import com.joeysretro.joey64.launcher.host.BackDispatchers
import com.joeysretro.joey64.launcher.host.ScreenKeyRouter
import com.joeysretro.joey64.launcher.keyboard.SharedTextEntry
import com.joeysretro.joey64.platform.PadKey
import com.joeysretro.joey64.platform.PadKeyEvent
import com.joeysretro.joey64.platform.Scheduler
import kotlin.test.fail

/**
 * A player with a controller in one of Joey64's menus. Each press goes the way a real one does: the shared input stages,
 * the keyboard and popup rule ([ScreenKeyRouter]), then the scene. After each, the menu must still be alive: a page that
 * throws ends Compose's recomposer, and what the player sees is a picture that no key changes (Settings › Emulation,
 * RG ARC-D 2026-12-29).
 */
internal abstract class MenuWalker {
    protected val textEntry = SharedTextEntry()
    abstract val reader: SceneReader?
    /** One turn of the shell's loop; false when nothing waits to be drawn. */
    protected abstract fun turn(): Boolean
    /** A key the input stages made for the page. */
    protected abstract fun toPage(e: PadKeyEvent): Boolean
    /** A key as it came, for a popup. */
    protected abstract fun toPopup(e: PadKeyEvent): Boolean
    /** What went wrong in the menu, if anything did. */
    abstract val broken: Throwable?

    private val router = ScreenKeyRouter(keyboard = { textEntry }, backDispatcher = { BackDispatchers.top })
    private val ui = UiInput(
        scheduler = object : Scheduler { override fun postDelayed(delayMs: Long, task: () -> Unit) = Scheduler.Handle {} },
        clock = { System.nanoTime() / 1_000_000 },
        sink = { e -> toPage(e).also { if (!it) router.unconsumedBack(e) } },
    )
    init { ui.hooks.register(key = { e -> router.hook(e, ::toPopup) }) }

    private var time = 1L
    /** Where the walk is, for what a failure says. */
    var at = "start"

    /** The last presses and where each led, for what a failure says. */
    private val steps = ArrayDeque<String>()
    fun wrong(what: String, cause: Throwable? = null): Nothing = fail("$at: $what. The way there: ${steps.joinToString()}", cause)

    val page: SceneReader get() = reader ?: wrong("no menu is up", broken)

    /** Turns until the menu has nothing more to draw, and a moment for what it reads from files. */
    fun settle(least: Int = 6, most: Int = 60) {
        var quiet = 0
        var n = 0
        while (n < most && (n < least || quiet < 3)) {
            quiet = if (turn()) 0 else quiet + 1
            broken?.let { wrong("the page failed, and the menu stands still: $it", it) }
            n++
            Thread.sleep(1)
        }
    }

    /** Turns until [done], up to five seconds. */
    fun until(what: String, done: () -> Boolean) {
        val end = System.nanoTime() + 5_000_000_000L
        while (!done()) {
            if (System.nanoTime() > end) wrong("$what never came. On the screen: ${reader?.texts}")
            settle(least = 1)
        }
    }

    fun press(code: Int) {
        val since = time++
        ui.key(PadKeyEvent(device = 1, code = code, down = true, downTime = since, time = since, fromPad = true))
        settle(least = 2)
        ui.key(PadKeyEvent(device = 1, code = code, down = false, downTime = since, time = time++, fromPad = true))
        settle()
        // Something is always lit after a key: with nothing lit, A and B have nothing to act on.
        if (reader != null) until("anything lit") { reader?.focused != null }
        if (steps.size == 14) steps.removeFirst()
        steps += "${KEYS[code] ?: code}: ${reader?.let { "${it.focused?.name()}${if (it.popups > 0) " (${it.popups} up)" else ""}" }}"
    }

    /** [key] until what begins with [name] has focus. */
    fun go(key: Int, name: String) {
        repeat(20) { if (focusedName?.startsWith(name) != true) press(key) }
        if (focusedName?.startsWith(name) != true) wrong("$name isn't reached")
    }

    private val focusedName: String? get() = page.focused?.name()

    /** Down until nothing below takes focus: the names on the way, the first included. */
    private fun down(most: Int = 80, each: (String) -> Unit = {}): List<String> {
        val names = ArrayList<String>()
        var last: Int? = null
        while (names.size < most) {
            val here = page.focused ?: break
            if (here.id == last) break
            last = here.id
            names += here.name()
            each(names.last())
            press(PadKey.DPAD_DOWN)
        }
        return names
    }

    /** B until [row] has focus again with [popups] over the page, as it was before A. */
    private fun backTo(row: String, popups: Int) {
        // Out of a wide screen's choices beside the list ◀ goes back to it (in game B goes to the page before).
        if (page.popups == popups && focusedName != row) press(PadKey.DPAD_LEFT)
        repeat(12) {
            if (page.popups == popups && focusedName == row) return
            press(PadKey.BUTTON_B)
        }
        wrong("B doesn't come back to the row; focus is on $focusedName, ${page.popups - popups} popups up")
    }

    /**
     * Each row from the focused one down: A on it, then through everything that opens, then B back to it. With
     * [pickAll], A on each of its choices too. Returns the rows' names.
     */
    fun walkRows(place: String, pickAll: Boolean = false, press: (String) -> Boolean = { true }): List<String> {
        at = place
        return down { row ->
            at = "$place › $row"
            if (press(row)) tryRow(row, pickAll)
            at = place
        }
    }

    private fun tryRow(row: String, pickAll: Boolean) {
        val popups = page.popups
        press(PadKey.BUTTON_A)
        if (page.popups == popups && focusedName == row) return // a switch, or a row with nothing to choose
        val choices = down()
        backTo(row, popups)
        if (!pickAll) return
        val place = at
        for (i in choices.indices) {
            at = "$place › ${choices[i]}"
            press(PadKey.BUTTON_A)
            repeat(choices.size) { press(PadKey.DPAD_UP) }
            repeat(i) { press(PadKey.DPAD_DOWN) }
            press(PadKey.BUTTON_A)
            backTo(row, popups)
        }
        at = place
    }

    private companion object {
        val KEYS = mapOf(PadKey.BUTTON_A to "A", PadKey.BUTTON_B to "B", PadKey.DPAD_UP to "Up", PadKey.DPAD_DOWN to "Down",
            PadKey.DPAD_LEFT to "Left", PadKey.DPAD_RIGHT to "Right", PadKey.BUTTON_L1 to "L1", PadKey.BUTTON_R2 to "R2")
    }
}
