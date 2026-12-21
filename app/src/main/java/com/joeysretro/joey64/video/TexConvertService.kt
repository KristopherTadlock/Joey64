package com.joeysretro.joey64.video

import com.joeysretro.joey64.launcher.text.strText
import com.joeysretro.joey64.Drawables
import com.joeysretro.joey64.ResTable
import com.joeysretro.joey64.Str

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.Build
import android.os.IBinder
import android.os.PowerManager
import com.joeysretro.joey64.JLog
import com.joeysretro.joey64.R
import java.io.File

/**
 * Android's host for [TexConvertRunner] (item 11 section 8): a foreground
 * service in its own process (:texconv), so conversion goes on after the
 * user leaves Joey64 and a crash in it never takes a game down; its
 * notification shows how far it is, result notifications say when a pack is
 * ready or waits for room, and it waits while a game is played. Started by
 * TexConvert.kick from Joey64's screens.
 */
class TexConvertService : Service(), TexConvHost {
    override fun attachBaseContext(base: android.content.Context) {
        super.attachBaseContext(com.joeysretro.joey64.launcher.text.AppLanguage.wrap(base))
        com.joeysretro.joey64.AndroidShell.install(base)
    }

    private var worker: Thread? = null
    private lateinit var nm: NotificationManager
    private var wake: PowerManager.WakeLock? = null
    private var runner: TexConvertRunner? = null
    private var lastNote = 0L
    /** The newest start command, and the one the worker had seen when it last read the list (audit 0.2.9). */
    private var lastStart = 0
    @Volatile private var startSeen = 0
    @Volatile private var timedOut = false
    @Volatile private var building = false

    override fun onBind(intent: Intent?): IBinder? = null

    /**
     * Android 15+: a dataSync foreground service has 6 hours a day. It stops
     * here: the copy picks up where it left off and Joey64's screens start it
     * again when there's time. The core's build can't be stopped from inside,
     * so this process ends then; the unfinished .hts is made again next run.
     */
    override fun onTimeout(startId: Int, fgsType: Int) {
        JLog.w(TAG, "texture packs: Android's background time for today ran out, stopping (goes on later)")
        timedOut = true
        wake?.let { if (it.isHeld) it.release() }
        stopForeground(STOP_FOREGROUND_REMOVE)
        stopSelf()
        if (building) {
            JLog.w(TAG, "texture packs: the pack file was being made; this process ends so it stops")
            android.os.Process.killProcess(android.os.Process.myPid())
        }
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        TexBuild.load(null)
        nm = getSystemService(NotificationManager::class.java)
        channel()
        val first = note(strText(Str.texpack_model_note_converting), strText(Str.texpack_model_note_getting_ready), null, ongoing = true)
        try {
            if (Build.VERSION.SDK_INT >= 29) startForeground(RUNNING_ID, first, ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC)
            else startForeground(RUNNING_ID, first)
        } catch (e: Exception) {
            JLog.e(TAG, "texture packs: can't run in the background: $e"); stopSelf(); return START_NOT_STICKY
        }
        synchronized(this) {
            lastStart = startId
            if (worker == null) worker = Thread({ runAll() }, "texconv").apply { priority = Thread.MIN_PRIORITY; start() }
        }
        return START_NOT_STICKY
    }

    private fun runAll() {
        android.os.Process.setThreadPriority(android.os.Process.THREAD_PRIORITY_BACKGROUND)
        synchronized(this) { startSeen = lastStart }
        val r = TexConvertRunner(this).also { runner = it }
        r.runAll()
        stopForeground(STOP_FOREGROUND_REMOVE)
        // A start that came after the list was last read (a pack added as this run ended) gets a run of its own.
        synchronized(this) {
            if (lastStart != startSeen && !timedOut) {
                JLog.i(TAG, "texture packs: asked again as the run ended, going on")
                try {
                    val n = note(strText(Str.texpack_model_note_converting), strText(Str.texpack_model_note_getting_ready), null, ongoing = true)
                    if (Build.VERSION.SDK_INT >= 29) startForeground(RUNNING_ID, n, ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC)
                    else startForeground(RUNNING_ID, n)
                    worker = Thread({ runAll() }, "texconv").apply { priority = Thread.MIN_PRIORITY; start() }
                } catch (e: Exception) { JLog.e(TAG, "texture packs: can't go on: $e"); worker = null; stopSelfResult(lastStart) }
            } else { worker = null; stopSelfResult(lastStart) }
        }
    }

    // ---- TexConvHost ----

    override val platform: com.joeysretro.joey64.launcher.host.JoeyPlatform
        get() = com.joeysretro.joey64.platform.AndroidJoeyPlatform(applicationContext)
    override fun corePath(): String = TexBuild.corePath(applicationContext)
    override fun pending(store: TexPackStore): List<TexJob> = TexConvert.pending(applicationContext, store)
    override fun jobFor(id: String): TexJob? = TexConvert.jobFor(applicationContext, id)
    override fun stopAsked(): Boolean = false // Android waits beside a game
    override fun timedOut(): Boolean = timedOut
    override fun onBuilding(on: Boolean) { building = on }
    override fun removedWhileBuilding() { android.os.Process.killProcess(android.os.Process.myPid()) }
    override fun cancelResult(packId: String) { nm.cancel(resultId(packId)) }
    override fun destinationRoot(): File = noBackupFilesDir

    override fun running(status: TexConvStatus) {
        val c = status.cur ?: return
        val now = System.currentTimeMillis()
        if (now - lastNote < 1000) return
        lastNote = now
        val stepText = strText(when (c.step) { 1 -> Str.texpack_model_step_copying_pngs; 2 -> Str.texpack_model_step_making_file
            4 -> Str.texpack_model_step_taking_out; 5 -> Str.texpack_model_step_copying_pack; else -> Str.texpack_model_step_making_file_alone })
        val more = if (status.after > 0) strText(Str.texpack_model_note_more_after, status.after) else ""
        val n = if (c.playing != null) note(strText(Str.texpack_model_note_waits_play, c.shown),
                (if (c.step >= 3) "" else strText(Str.texpack_model_note_step_of_2, c.step)) + strText(Str.texpack_model_note_goes_on, c.percent, more), c.percent, ongoing = true)
            else note(strText(when (c.step) { 4 -> Str.texpack_model_note_taking_out; 5 -> Str.texpack_model_note_copying; else -> Str.texpack_model_note_converting_pack }, c.shown),
                strText(Str.texpack_model_note_progress, stepText, c.percent, more), c.percent, ongoing = true)
        nm.notify(RUNNING_ID, n)
    }

    override fun results(ready: List<TexJob>, room: Map<String, Pair<Long, Long>>) {
        for (j in ready) nm.notify(resultId(j.pack.id), note(strText(Str.texpack_model_note_ready, j.pack.shown), strText(Str.texpack_model_note_ready_text), null, ongoing = false, job = j))
        for ((id, r) in room) TexConvert.jobFor(applicationContext, id)?.let { j ->
            nm.notify(resultId(id), note(strText(Str.texpack_model_note_room, j.pack.shown),
                strText(Str.texpack_model_note_room_text, TexPacks.sizeLabel(r.first), TexPacks.sizeLabel(r.second)), null, ongoing = false, job = j))
        }
    }

    override fun keepAwake(on: Boolean) {
        if (on) {
            val w = wake ?: getSystemService(PowerManager::class.java).newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "joey64:texconv").also { wake = it }
            if (!w.isHeld) w.acquire(30 * 60_000L)
        } else wake?.let { if (it.isHeld) it.release() }
    }

    /** The game being played, or null (no file, or its process is gone: then the file goes too). */
    override fun gameRunning(store: TexPackStore): String? {
        val f = store.playingFile
        val lines = try { if (f.isFile) f.readLines() else return null } catch (e: Exception) { return null }
        val pid = lines.firstOrNull()?.trim()?.toIntOrNull() ?: return null
        if (!File("/proc/$pid").exists()) { f.delete(); return null }
        return lines.getOrNull(1)?.takeIf { it.isNotBlank() } ?: strText(Str.texpack_playing_a_game)
    }

    override fun openHtc(pack: TexPack, extracted: File?): TexConvHost.HtcSource? {
        val pfd = try {
            if (extracted != null) android.os.ParcelFileDescriptor.open(extracted, android.os.ParcelFileDescriptor.MODE_READ_ONLY)
            else contentResolver.openFileDescriptor(android.net.Uri.parse(pack.id), "r")
        } catch (e: Exception) { null } ?: return null
        return TexConvHost.HtcSource("/proc/self/fd/${pfd.fd}") { try { pfd.close() } catch (_: Exception) {} }
    }

    private fun channel() {
        if (nm.getNotificationChannel(CHANNEL) == null)
            nm.createNotificationChannel(NotificationChannel(CHANNEL, strText(Str.texpack_model_channel), NotificationManager.IMPORTANCE_LOW).apply {
                description = strText(Str.texpack_model_channel_text)
            })
    }

    /** A notification; tapping it opens the game's Texture pack panel, when [job] is known. */
    private fun note(title: String, text: String, percent: Int?, ongoing: Boolean, job: TexJob? = null): Notification {
        val j = job ?: runner?.curJob
        val open = Intent().setClassName(this, "com.joeysretro.joey64.launcher.LauncherActivity")
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP)
        if (j?.save != null) open.putExtra(TexConvert.EXTRA_SAVE, j.save).putExtra(TexConvert.EXTRA_TITLE, j.title)
        val pi = PendingIntent.getActivity(this, j?.pack?.id?.hashCode() ?: 0, open, PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
        return Notification.Builder(this, CHANNEL)
            .setSmallIcon(ResTable.drawable(Drawables.ic_stat_joey64))
            .setContentTitle(title)
            .setContentText(text)
            .setStyle(Notification.BigTextStyle().bigText(text))
            .setOngoing(ongoing)
            .setAutoCancel(!ongoing)
            .setOnlyAlertOnce(true)
            .setContentIntent(pi)
            .apply { if (percent != null) setProgress(100, percent, false) }
            .build()
    }

    companion object {
        private const val TAG = "Joey64TexPacks"
        const val CHANNEL = "texpacks"
        private const val RUNNING_ID = 6401
        private const val RESULT_ID = 6500

        /** The id of a pack's result note ("is ready", "waits for room"). */
        fun resultId(packId: String) = RESULT_ID + packId.hashCode()
    }
}
