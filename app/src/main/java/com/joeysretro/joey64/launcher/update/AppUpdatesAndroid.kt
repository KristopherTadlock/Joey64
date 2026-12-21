package com.joeysretro.joey64.launcher.update

import android.app.ActivityOptions
import android.content.Context
import android.content.Intent
import android.content.pm.PackageInstaller
import android.net.Uri
import android.provider.Settings
import android.util.Log
import android.view.Display
import androidx.core.content.FileProvider
import com.joeysretro.joey64.JLog
import java.io.File

/**
 * Android's half of the updater (item 12): installing the downloaded APK.
 * The check/download are shared (AppUpdates over UpdateTarget); Linux
 * never reaches these (notify-only).
 */
object AndroidUpdateInstall {
    private const val TAG = "Joey64Update"

    fun canInstall(context: Context): Boolean = context.packageManager.canRequestPackageInstalls()

    /** Opens Android's "Install unknown apps" switch for Joey64. */
    fun openInstallSetting(context: Context) {
        try {
            context.startActivity(Intent(Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES, Uri.parse("package:${context.packageName}"))
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
        } catch (e: Exception) {
            JLog.w(TAG, "can't open the install setting" + "\n" + Log.getStackTraceString(e))
        }
    }

    /**
     * Android's own install screen for [apk], opened while Joey64 is in front and you've just said
     * Update, so nothing holds it back. JoeyOS found an install session's answer often blocked as a
     * background start on the Thor (up to 10 s, or never); [install] is the fallback.
     */
    fun openInstaller(context: Context, apk: File): Boolean = try {
        val uri = FileProvider.getUriForFile(context, context.packageName + ".launch", apk)
        @Suppress("DEPRECATION")
        val intent = Intent(Intent.ACTION_INSTALL_PACKAGE).setData(uri)
            .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_ACTIVITY_NEW_TASK)
        context.startActivity(intent, ActivityOptions.makeBasic().setLaunchDisplayId(Display.DEFAULT_DISPLAY).toBundle())
        JLog.i(TAG, "opened Android's install screen for ${apk.name}")
        true
    } catch (e: Exception) {
        JLog.w(TAG, "can't open Android's install screen" + "\n" + Log.getStackTraceString(e)); false
    }

    /** Hands [apk] to a PackageInstaller session; its answer comes to [UpdateStatusActivity]. */
    fun install(context: Context, apk: File): Boolean = try {
        val installer = context.packageManager.packageInstaller
        val id = installer.createSession(PackageInstaller.SessionParams(PackageInstaller.SessionParams.MODE_FULL_INSTALL))
        installer.openSession(id).use { session ->
            session.openWrite("joey64", 0, apk.length()).use { out ->
                apk.inputStream().use { it.copyTo(out) }
                session.fsync(out)
            }
            session.commit(UpdateStatusActivity.pendingIntent(context, id).intentSender)
        }
        JLog.i(TAG, "handed ${apk.name} to an install session ($id)")
        true
    } catch (e: Exception) {
        JLog.w(TAG, "install session failed" + "\n" + Log.getStackTraceString(e)); false
    }
}
