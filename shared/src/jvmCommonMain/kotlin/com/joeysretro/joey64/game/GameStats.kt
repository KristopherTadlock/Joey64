package com.joeysretro.joey64.game

import com.joeysretro.joey64.host.GameHost
import com.joeysretro.joey64.launcher.ingame.InGameUiModel
import com.joeysretro.joey64.launcher.ingame.StatsFrame
import com.joeysretro.joey64.launcher.text.Words
import com.joeysretro.joey64.onscreen.GameSetting
import com.joeysretro.joey64.onscreen.OnScreen
import com.joeysretro.joey64.onscreen.StatsBackground
import com.joeysretro.joey64.onscreen.StatsGraph
import com.joeysretro.joey64.onscreen.StatsLine
import com.joeysretro.joey64.onscreen.StatsMode
import com.joeysretro.joey64.onscreen.StatsSample
import com.joeysretro.joey64.onscreen.StatsText
import com.joeysretro.joey64.platform.StatsReadings
import com.joeysretro.joey64.platform.SystemServices

/**
 * Settings › On screen › Stats over a running game: Android's StatsOverlay
 * with no window in it. It reads the host and the device twice a second
 * while the stats are on, and nothing at all while they are off. Session
 * thread.
 */
internal class GameStats(
    private val words: Words,
    private val ui: InGameUiModel,
    private val host: GameHost,
    private val ticker: Ticker,
    private val services: () -> SystemServices?,
    private val about: About,
    private val clockMs: () -> Long = { System.nanoTime() / 1_000_000L },
) {
    /** What the shell and the play know about how the game runs. */
    interface About {
        val device: String
        val driver: String
        val renderer: String
        val app: String
        val density: Float
        fun game(): List<GameSetting>
        /** The black bar each side of the picture in px; 0: the picture fills the width. */
        fun sideBar(): Int
    }

    private var settings = OnScreen()
    private var tick: Ticker.Handle? = null
    private var running = true
    private var lastFrames = 0
    private var lastDrawn = 0
    private var lastTime = 0L
    /** The last 4 samples' frames and time, oldest at [ringAt]: the speed is taken over 2 s. */
    private val ring = Array(4) { 0 to 0L }
    private var ringAt = 0
    private val times = FloatArray(128)

    fun apply(o: OnScreen) {
        settings = o
        if (o.stats == StatsMode.Off || !running) {
            tick?.cancel(); tick = null
            if (o.stats == StatsMode.Off) ui.setStats(null)
        } else if (tick == null) { lastTime = 0L; sample() }
    }

    /** The game is on the screen, or not: nothing is read while it isn't. */
    fun shown(on: Boolean) { if (running != on) { running = on; apply(settings) } }

    fun stop() { running = false; tick?.cancel(); tick = null; ui.setStats(null) }

    private fun sample() {
        tick = ticker.after(EVERY_MS) { sample() }
        val now = clockMs()
        val frames = host.framesRun()
        val drawn = host.framesDrawn()
        // The load is a difference from the reading before, so the first one counts too.
        val readings = services()?.stats?.read(wantLoad = true, wantRam = StatsLine.Ram in settings.lines) ?: StatsReadings()
        if (lastTime == 0L) ring.fill(0 to 0L)
        else if (now > lastTime) {
            val target = host.contentFps()
            val (oldFrames, oldTime) = ring[ringAt]
            val (fromFrames, from) = if (oldTime != 0L && now > oldTime) oldFrames to oldTime else lastFrames to lastTime
            render(
                vps = (frames - lastFrames) * 1000.0 / (now - lastTime),
                fps = (drawn - lastDrawn) * 1000.0 / (now - lastTime),
                speed = if (target > 0) (frames - fromFrames) * 1000.0 / (now - from) * 100 / target else 0.0,
                target = target, load = readings)
        }
        ring[ringAt] = frames to now
        ringAt = (ringAt + 1) % ring.size
        lastFrames = frames; lastDrawn = drawn; lastTime = now
    }

    private fun render(vps: Double, fps: Double, speed: Double, target: Double, load: StatsReadings) {
        val lines = settings.lines
        // The graph's span: the last second of frames (60 bars at 60 Hz).
        val span = if (target > 0) Math.round(target).toInt().coerceIn(1, times.size) else 60
        val bars = if (StatsLine.Graph in lines) FloatArray(span) else null
        val count = bars?.let { host.frameTimes(it) } ?: 0
        val work = bars?.let { StatsText.frameSummary(it, count) }
        val battery = if (StatsLine.Battery in lines) services()?.power?.battery() else null
        val ram = if (load.ramUsedGb != null && load.ramTotalGb != null) load else null
        val s = StatsSample(fps = fps, vps = vps, speed = speed, frameMs = work?.first, slowestMs = work?.second,
            cpu = if (StatsLine.Load in lines) load.cpuBusy else null, gpu = if (StatsLine.Load in lines) load.gpuBusy else null,
            battery = battery?.percent, heatC = battery?.tempC, ramUsedGb = ram?.ramUsedGb, ramTotalGb = ram?.ramTotalGb,
            device = about.device, driver = about.driver, renderer = about.renderer, app = about.app,
            game = if (StatsLine.Game in lines) about.game() else emptyList())
        val bar = about.sideBar()
        ui.setStats(StatsFrame(
            rows = StatsText.sideRows(words, s, lines),
            bars = bars?.toList() ?: emptyList(), barCount = count, contentFps = target,
            side = true, alignRight = !settings.corner.left, textSp = settings.size.sp,
            lineGraph = settings.graph == StatsGraph.Line, black = settings.background == StatsBackground.Black,
            sideRoomPx = if (bar > 0) bar - 6 * about.density else 0f))
    }

    private companion object { const val EVERY_MS = 500L }
}
