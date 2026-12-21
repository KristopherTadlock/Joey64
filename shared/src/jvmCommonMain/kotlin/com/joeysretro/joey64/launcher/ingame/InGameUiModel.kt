package com.joeysretro.joey64.launcher.ingame

import androidx.compose.runtime.State
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import com.joeysretro.joey64.achievements.PopupSpot
import com.joeysretro.joey64.achievements.RaOptions
import com.joeysretro.joey64.game.InGameUi
import com.joeysretro.joey64.game.Ticker
import com.joeysretro.joey64.netplay.NetPlayer
import com.joeysretro.joey64.onscreen.OnScreen
import com.joeysretro.joey64.onscreen.StatsRow
import com.joeysretro.joey64.touch.TouchControls
import com.joeysretro.joey64.touch.TouchFrame
import java.io.File

/** Screen reader for pop-ups: TalkBack on Android, nothing on a KMS handheld (item 10 section 2). */
fun interface Announcer {
    fun announce(words: String)
    companion object { val None = Announcer { } }
}

/** Challenge badges and leaderboard timers at Badge place. */
data class Badges(val ids: List<Int> = emptyList(), val files: List<File?> = emptyList(), val timers: List<String> = emptyList()) {
    val shown: Boolean get() = files.isNotEmpty() || timers.isNotEmpty()
}

/**
 * The observable state behind every in-game layer (item 10 section 2), one per game session, written
 * on the session thread and read by the composables. Android's GameOverlay hosts it in its panel
 * windows; Linux's InGameScene hosts it in one scene over item 3's overlay texture. The pop-up
 * queue timing, On-screen filtering, stats-corner move, tap boxes and announce throttling are
 * GameOverlay's rules, moved here unchanged.
 *
 * [clock] is a monotonic millisecond clock (SystemClock.uptimeMillis on Android); [ticker] schedules
 * the queue's advance and the announcer's repeat; [raOptions] reads Settings › RetroAchievements
 * (Pop-up place, Badge place, stay time) at each show, as GameOverlay did.
 * [allowGpuTrial] is false on Linux: the driver trial cards are Android-only (D6) and never show.
 */
class InGameUiModel(
    private val clock: () -> Long,
    private val ticker: Ticker,
    private val announcer: Announcer = Announcer.None,
    private val raOptions: () -> RaOptions = { RaOptions() },
    private val allowGpuTrial: Boolean = true,
) : InGameUi {
    private val _screen = mutableStateOf<PauseScreen?>(null)
    var screen: PauseScreen?
        get() = _screen.value
        set(v) {
            if (!allowGpuTrial && (v is PauseScreen.GpuTry || v is PauseScreen.GpuNone)) return
            _screen.value = v
        }
    var title by mutableStateOf("")
    var saveSlotName by mutableStateOf("Slot 1")
    /** Settings › On screen: pop-ups keep out of the stats' corner. */
    var onScreen: OnScreen by mutableStateOf(OnScreen())

    private val popups = PopupQueue()
    private val _popup = mutableStateOf<InGamePopup?>(null)
    val popup: State<InGamePopup?> = _popup
    var popupSpot by mutableStateOf<PopupSpot?>(null)
        private set

    private val _badges = mutableStateOf(Badges())
    val badges: State<Badges> = _badges
    var badgeSpot by mutableStateOf<PopupSpot?>(null)
        private set

    private val _stats = mutableStateOf<StatsFrame?>(null)
    val stats: State<StatsFrame?> = _stats

    private val _netPlayers = mutableStateOf<List<NetPlayer>>(emptyList())
    val netPlayers: State<List<NetPlayer>> = _netPlayers
    var statsTopRight by mutableStateOf(false)
        private set

    private val _held = mutableStateOf<HeldPictureFrame?>(null)
    val held: State<HeldPictureFrame?> = _held

    /** The touch layer's rules/state, owned by the host; its frame shows when it is showing. */
    var touchControls: TouchControls? by mutableStateOf(null)
    val touch: State<TouchFrame?> = derivedStateOf { touchControls?.frame }

    /** Anything over the game at all; drives the Linux scene's no-render-when-nothing rule. */
    val anythingShown: State<Boolean> = derivedStateOf {
        _screen.value != null || _popup.value != null || _badges.value.shown || _stats.value != null ||
            _netPlayers.value.isNotEmpty() || _held.value != null || touchControls?.showing == true
    }

    // Where the pop-up card, badge box and timer are, in panel/screen pixels, for taps (the layers
    // themselves take no touches, as their Android windows are not touchable).
    var popupBox: Rect? = null
    var badgeBox: Rect? = null
    var timerBox: Rect? = null

    /** What a tap opens (tap to open). */
    sealed interface Tap {
        data class Popup(val popup: InGamePopup) : Tap
        data class Badges(val newest: Int?) : Tap
        /** The leaderboard timer: the Leaderboards tab. */
        data object Timer : Tap
    }

    /** The pop-up or the badge box under a tap at [x], [y], or null. */
    fun tapAt(x: Float, y: Float): Tap? {
        val at = Offset(x, y)
        val p = _popup.value
        if (p != null && popupBox?.contains(at) == true) return Tap.Popup(p)
        val b = _badges.value
        if (b.timers.isNotEmpty() && timerBox?.contains(at) == true) return Tap.Timer
        if (b.files.isNotEmpty() && badgeBox?.contains(at) == true) return Tap.Badges(b.ids.lastOrNull())
        if (b.timers.isNotEmpty() && badgeBox?.contains(at) == true) return Tap.Timer
        return null
    }

    private var tickHandle: Ticker.Handle? = null

    /** Shows [p] at Pop-up place (after the one showing, unless it's about the same thing). */
    /** True when [p] was taken (not filtered out by Settings › On screen). */
    fun show(p: InGamePopup): Boolean {
        // Settings › On screen › Pop-ups: every pop-up goes through here.
        if (!onScreen.shows(p)) return false
        val o = raOptions()
        popups.stayMs = o.popSeconds * 1_000L
        popupSpot = onScreen.popupSpot(o.popPlace)
        popups.add(p, clock())
        announce(p)
        _popup.value = popups.current
        scheduleTick()
        return true
    }

    /**
     * Ends the pop-up with [key] now if it's the one showing. One still waiting behind an unlock
     * stays, unless [waiting] (Paused, under a volume pop-up).
     */
    fun hide(key: String, waiting: Boolean = false) {
        if (popups.current?.key != key) {
            if (waiting) popups.remove(key, clock())
            return
        }
        popups.remove(key, clock())
        if (key == saidKey) { sayHandle?.cancel(); sayHandle = null; toSay = null }
        _popup.value = popups.current
        scheduleTick()
    }

    private fun scheduleTick() {
        tickHandle?.cancel(); tickHandle = null
        if (popups.current != null) {
            val delay = (popups.until - clock()).coerceAtLeast(0)
            tickHandle = ticker.after(delay) {
                popups.tick(clock())
                _popup.value = popups.current
                scheduleTick()
            }
        }
    }

    // Screen reader: Android lists no window that can't be touched, so the game's own window says
    // each pop-up (the Announcer). One that changes while it shows is said at most once a second,
    // its newest words last.
    private var saidKey: String? = null
    private var saidAt = 0L
    private var toSay: String? = null
    private var sayHandle: Ticker.Handle? = null

    private fun announce(p: InGamePopup) {
        val words = listOf(p.label.replace("*", ""), p.name, p.line, p.extra.orEmpty())
            .filter { it.isNotBlank() }.joinToString(", ")
        if (words.isEmpty()) return
        if (p.key != saidKey) sayPending()
        val wait = if (p.key == saidKey) saidAt + 1_000 - clock() else 0L
        saidKey = p.key
        sayHandle?.cancel(); sayHandle = null
        if (wait <= 0) { toSay = null; say(words) } else {
            toSay = words
            sayHandle = ticker.after(wait) { sayPending() }
        }
    }

    private fun sayPending() {
        sayHandle?.cancel(); sayHandle = null
        toSay?.let { say(it) }
        toSay = null
    }

    private fun say(words: String) {
        saidAt = clock()
        announcer.announce(words)
    }

    /** The challenge badges at Badge place, newest last, and the leaderboard timers under them. */
    override fun setChallengeBadges(ids: List<Int>, files: List<File?>, timers: List<String>) {
        if (files.isNotEmpty() || timers.isNotEmpty()) badgeSpot = raOptions().badgePlace
        if (timers.isEmpty()) timerBox = null
        _badges.value = Badges(ids, files, timers)
    }

    override fun setStats(frame: StatsFrame?) { _stats.value = frame }

    override fun setNetPlayers(players: List<NetPlayer>, statsTopRight: Boolean) {
        _netPlayers.value = players
        this.statsTopRight = statsTopRight
    }

    override fun setHeld(frame: HeldPictureFrame?) { _held.value = frame }

    fun destroy() {
        screen = null
        tickHandle?.cancel(); tickHandle = null
        sayHandle?.cancel(); sayHandle = null
        popups.clear()
        _popup.value = null
        _badges.value = Badges()
        _stats.value = null
        _netPlayers.value = emptyList()
        _held.value = null
        popupBox = null; badgeBox = null; timerBox = null
    }

    // ---- InGameUi (item 9) ----

    override fun popup(id: String, title: String, body: String) {
        show(InGamePopup(id, InGamePopup.Kind.Stats, title, body, ""))
    }

    override fun menu(open: Boolean) { screen = if (open) PauseScreen.Menu() else null }

    override fun stats(rows: List<String>) {
        _stats.value = if (rows.isEmpty()) null else StatsFrame(rows.map { StatsRow(it) }, side = false)
    }

    override fun netChip(players: List<String>) {
        _netPlayers.value = players.mapNotNull { s ->
            val m = Regex("""P(\d)\s+(\d+)\s*ms""").find(s) ?: return@mapNotNull null
            NetPlayer(m.groupValues[1].toInt(), "", m.groupValues[2].toInt())
        }
    }

    override fun showPopup(p: InGamePopup) { show(p) }
    override fun hidePopup(key: String, waiting: Boolean) = hide(key, waiting)
}
