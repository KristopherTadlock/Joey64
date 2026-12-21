package com.joeysretro.joey64.achievements

import android.content.Context
import com.joeysretro.joey64.platform.androidOnlineEnv
import java.io.File

/** Android's Context entry points over the shared env-based objects (item 12). */
fun RaBridge.init(context: Context) = init(androidOnlineEnv(context))
fun RaBridge.proxyNudge(context: Context, host: String?, done: () -> Unit) {
    androidOnlineEnv(context)
    proxyNudge(host, done)
}
fun RaBadges.kept(context: Context, url: String): File? = kept(androidOnlineEnv(context), url)
fun RaBadges.await(context: Context, url: String, timeoutMs: Long): File? =
    await(androidOnlineEnv(context), url, timeoutMs)
fun RaGameList.hashes(context: Context): Set<String>? = hashes(androidOnlineEnv(context))
fun RaGameList.refreshIfOld(context: Context, userAgent: String): Boolean =
    refreshIfOld(androidOnlineEnv(context), userAgent)
fun RaHardcore.available(context: Context): Boolean = available(androidOnlineEnv(context))
fun RaHardcore.wanted(context: Context): Boolean = wanted(androidOnlineEnv(context))
fun RaHardcore.startPlay(context: Context, casualState: Boolean, netplay: Boolean, asked: Boolean?) =
    startPlay(androidOnlineEnv(context), casualState, netplay, asked == true)
suspend fun RaLibraryFetch.fetchMissing(context: Context, userAgent: String): Int =
    fetchMissing(androidOnlineEnv(context), userAgent)
fun UnlockSound.ownFile(context: Context): File = ownFile(androidOnlineEnv(context))
fun UnlockSound.play(context: Context, choice: UnlockSoundChoice, volume: Int) =
    play(androidOnlineEnv(context), choice, volume)
fun UnlockSound.importOwn(context: Context, uri: android.net.Uri): String? =
    importOwn(androidOnlineEnv(context), uri.toString())
