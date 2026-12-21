package com.joeysretro.joey64

import android.app.Activity
import android.app.ActivityManager
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.graphics.PixelFormat
import android.os.BatteryManager
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.view.Gravity
import android.view.WindowManager
import com.joeysretro.joey64.onscreen.GameSetting
import com.joeysretro.joey64.onscreen.OnScreen
import com.joeysretro.joey64.onscreen.StatsGraph
import com.joeysretro.joey64.onscreen.StatsBackground
import com.joeysretro.joey64.onscreen.StatsLine
import com.joeysretro.joey64.onscreen.StatsMode
import com.joeysretro.joey64.onscreen.StatsRow
import com.joeysretro.joey64.onscreen.StatsSample
import com.joeysretro.joey64.onscreen.StatsText
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import com.joeysretro.joey64.launcher.ingame.StatsFrame
import com.joeysretro.joey64.launcher.ingame.StatsPanel
import java.io.File
import java.io.RandomAccessFile

/**
 * Settings › On screen › Stats over the game (approved Stats overlay mockup, 2026-11-07): a
 * non-focusable, non-touchable panel window in the chosen corner, updated twice a second. Off
 * shows nothing, unless `--es env N64_BENCH=1`, which keeps the old dev counter for benchmarks.
 * [device], [driver], [renderer] are what MainActivity knows about how the game runs.
 * Stats mockup 2 (approved 2026-11-10, scratchpad build_stats2.py): a slight dark panel behind the stats, Layout
 * (down the black bar beside the picture, one stat a line, or the corner), the line graph, and THIS GAME from [game].
 * The drawing is the shared StatsPanel (item 10); this keeps the window and the sampling.
 * [sideBar]: the width in px of the black bar each side of the picture (0: the picture fills the width).
 */
class StatsOverlay(private val activity: Activity, private val wm: WindowManager) {
    var device = ""
    var driver = ""
    var renderer = ""
    var game: () -> List<GameSetting> = { emptyList() }
    var sideBar: () -> Int = { 0 }
    private val app = "Joey64 ${versionName()} (${BuildConfig.GIT_COMMIT})"
    private val bench = android.system.Os.getenv("N64_BENCH") == "1"
    private val handler = Handler(Looper.getMainLooper())
    private val dp = activity.resources.displayMetrics.density
    private val owner = OverlayOwner()
    private var frame by mutableStateOf<StatsFrame?>(null)
    private val view = activity.overlayComposeView(owner).apply {
        setContent { frame?.let { StatsPanel(it) } }
    }
    private var added = false
    private var settings = OnScreen()
    private var lastFrames = 0; private var lastDrawn = 0; private var lastTime = 0L
    private var lastCpu: LongArray? = null
    private val times = FloatArray(128)

    private fun versionName() = try { activity.packageManager.getPackageInfo(activity.packageName, 0).versionName ?: "" } catch (e: Exception) { "" }

    /** Applies [o] (game start, and the hotkey); adds, moves or hides the window. Main thread. */
    fun apply(o: OnScreen) {
        settings = o
        val show = o.stats != StatsMode.Off || bench
        if (!show) { if (added) { wm.removeView(view); added = false }; return }
        val lp = (if (added) view.layoutParams as WindowManager.LayoutParams else WindowManager.LayoutParams(
            WindowManager.LayoutParams.WRAP_CONTENT, WindowManager.LayoutParams.WRAP_CONTENT,
            WindowManager.LayoutParams.TYPE_APPLICATION_PANEL,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE or
                WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS,
            PixelFormat.TRANSLUCENT)).apply {
            gravity = (if (o.corner.top) Gravity.TOP else Gravity.BOTTOM) or (if (o.corner.left) Gravity.START else Gravity.END)
            // tucked into the corner (2026-11-04); on a TV inside the safe area (TV audit 2026-11-29)
            val safe = com.joeysretro.joey64.launcher.layout.Tv.safePx(activity)
            x = (4 * dp).toInt() + safe.first; y = (2 * dp).toInt() + safe.second
            token = activity.window.decorView.windowToken
            layoutInDisplayCutoutMode = WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_SHORT_EDGES
        }
        if (added) wm.updateViewLayout(view, lp) else { wm.addView(view, lp); added = true }
        // The new layout's rows at once, from the last speeds measured (B5: the old rows stayed until the next tick, up
        // to 500 ms, at the new size, so a change grew or shrank the panel and then changed it again).
        if (measured && o.stats != StatsMode.Off) render()
        view.requestLayout()
    }

    fun start() { lastTime = 0L; handler.removeCallbacks(tick); handler.post(tick) }
    fun stop() { handler.removeCallbacks(tick) }
    fun destroy() {
        stop()
        if (added) { wm.removeViewImmediate(view); added = false }   // Immediate: see GameOverlay.destroy
        owner.destroy()
    }

    private val tick = object : Runnable {
        override fun run() {
            sample()
            handler.postDelayed(this, 500)
        }
    }

    private fun sample() {
        val now = SystemClock.elapsedRealtime()
        val frames = NativeBridge.framesRun()
        val drawn = NativeBridge.framesDrawn()
        val target = NativeBridge.contentFps()
        if (lastTime != 0L && now > lastTime) {
            val vps = (frames - lastFrames) * 1000.0 / (now - lastTime)
            val fps = (drawn - lastDrawn) * 1000.0 / (now - lastTime)
            // Speed over the last 2 s (4 samples), not one 0.5 s window: a window holds whole frames and the Handler
            // stretches it a few ms, so one window wobbled about 3% and a full-speed game read 99% (RP5, 2026-12-07).
            val (oldFrames, oldTime) = speedRing[speedAt]
            val span = if (oldTime != 0L && now > oldTime) oldFrames to oldTime else lastFrames to lastTime
            val speedVps = (frames - span.first) * 1000.0 / (now - span.second)
            val speed = if (target > 0) speedVps * 100 / target else 0.0
            // Kept while hidden too, so the hotkey turning the stats on shows today's speeds at once ([apply]).
            lastVps = vps; lastFps = fps; lastSpeed = speed; lastTarget = target; measured = true
            // Read every tick, shown or not: it needs the reading before, so a layout that adds CPU has it at once (B5).
            cpuBusy = cpu()
            if (added) {
                // N64_BENCH: the dev counter as before (emulated frames, frames drawn, speed).
                if (settings.stats == StatsMode.Off) frame = StatsFrame(
                    listOf(StatsRow("%.0f FPS | %.0f DL/s | %.0f%% SPEED".format(vps, fps, speed))),
                    contentFps = target, side = false, alignRight = !settings.corner.left, textSp = settings.size.sp,
                    lineGraph = settings.graph == StatsGraph.Line)
                else render()
            }
        }
        if (lastTime == 0L) speedRing.fill(0 to 0L)
        speedRing[speedAt] = frames to now; speedAt = (speedAt + 1) % speedRing.size
        lastFrames = frames; lastDrawn = drawn; lastTime = now
    }

    /** The last 4 samples' (framesRun, time), oldest at [speedAt]; cleared when sampling starts again. */
    private val speedRing = Array(4) { 0 to 0L }
    private var speedAt = 0

    private var lastVps = 0.0; private var lastFps = 0.0; private var lastSpeed = 0.0; private var lastTarget = 0.0
    private var measured = false
    private var cpuBusy: Int? = null

    /** The rows for the settings in use, from the last speeds measured and fresh readings of the rest. */
    private fun render() {
        val vps = lastVps; val fps = lastFps; val speed = lastSpeed; val target = lastTarget
        val lines = settings.lines
        // The graph's span: the last second of frames (60 bars at 60 Hz).
        val span = if (target > 0) Math.round(target).toInt().coerceIn(1, times.size) else 60
        var count = 0
        var bars: FloatArray? = null
        if (StatsLine.Graph in lines) { bars = FloatArray(span); count = NativeBridge.frameTimes(bars) }
        val summary = bars?.let { StatsText.frameSummary(it, count) }
        val bat = if (StatsLine.Battery in lines) battery() else null to null
        val mem = ram()
        val s = StatsSample(fps = fps, vps = vps, speed = speed, frameMs = summary?.first, slowestMs = summary?.second,
            cpu = if (StatsLine.Load in lines) cpuBusy else null, gpu = if (StatsLine.Load in lines) gpu() else null,
            battery = bat.first, heatC = bat.second, ramUsedGb = mem?.first, ramTotalGb = mem?.second,
            device = device, driver = driver, renderer = renderer, app = app,
            game = if (StatsLine.Game in lines) game() else emptyList())
        val words = com.joeysretro.joey64.launcher.text.ContextWords(activity)
        val sideRows = StatsText.sideRows(words, s, lines)
        // Always one stat a line (approved statsbg mockup 2026-12-14: no Layout row). With a black bar the text is made
        // smaller to fit it and its gap to the edge (the window sits 4 dp in), down to Small's; without one the rows sit
        // over the picture at Position's corner. AMOLED black: no panel while they fit in the bar.
        val bar = sideBar()
        frame = StatsFrame(
            rows = sideRows,
            bars = bars?.toList() ?: emptyList(),
            barCount = count,
            contentFps = target,
            side = true,
            alignRight = !settings.corner.left,
            textSp = settings.size.sp,
            lineGraph = settings.graph == StatsGraph.Line,
            // AMOLED black: no panel while they fit in the bar (StatsPanel decides the fit).
            black = settings.background == StatsBackground.Black,
            sideRoomPx = if (bar > 0) bar - 6 * dp else 0f,
        )
    }

    // ---- readings ---------------------------------------------------------------------------

    private fun cpu(): Int? {
        val line = try { RandomAccessFile("/proc/stat", "r").use { it.readLine() } } catch (e: Exception) { null }
        val cur = StatsText.parseCpuLine(line) ?: return null
        val busy = lastCpu?.let { StatsText.cpuBusy(it, cur) }
        lastCpu = cur
        return busy
    }

    /** Adreno (kgsl, read on the Thor); the Mali path is the common one, not checked on a device yet. */
    private fun gpu(): Int? = GPU_FILES.firstNotNullOfOrNull { f ->
        try { if (File(f).canRead()) StatsText.parsePercent(File(f).readText()) else null } catch (e: Exception) { null }
    }

    private fun battery(): Pair<Int?, Double?> {
        val i: Intent = activity.registerReceiver(null, IntentFilter(Intent.ACTION_BATTERY_CHANGED)) ?: return null to null
        val level = i.getIntExtra(BatteryManager.EXTRA_LEVEL, -1); val scale = i.getIntExtra(BatteryManager.EXTRA_SCALE, -1)
        val temp = i.getIntExtra(BatteryManager.EXTRA_TEMPERATURE, Int.MIN_VALUE)
        return (if (level >= 0 && scale > 0) level * 100 / scale else null) to (if (temp != Int.MIN_VALUE) temp / 10.0 else null)
    }

    private fun ram(): Pair<Double, Double>? {
        if (StatsLine.Ram !in settings.lines) return null
        val am = activity.getSystemService(Context.ACTIVITY_SERVICE) as ActivityManager
        val mi = ActivityManager.MemoryInfo().also { am.getMemoryInfo(it) }
        val gb = 1024.0 * 1024 * 1024
        return (mi.totalMem - mi.availMem) / gb to mi.totalMem / gb
    }

    private companion object {
        val GPU_FILES = listOf("/sys/class/kgsl/kgsl-3d0/gpu_busy_percentage", "/sys/kernel/gpu/gpu_busy")
    }
}
