package com.joeysretro.joey64.platform

import com.joeysretro.joey64.launcher.settings.SignIn
import java.io.File
import java.io.InputStream

/**
 * The platform seams shared code calls through (docs/linux-port-design.md
 * section 4.4): each interface names what shared code needs, and the Android
 * actual in :app wraps today's code unchanged. Call sites convert as their
 * packages move, not in one sweep.
 */

/** Seam 13: data tables bundled with the app, read synchronously as today. */
interface BundledAssets {
    fun open(name: String): InputStream
    fun readText(name: String): String = open(name).bufferedReader().use { it.readText() }
}

/** Seam 11 (the part that is a seam): putting text on the clipboard. */
interface Clipboard {
    fun setText(text: String, label: String? = null)
}

/**
 * Seam 15: the RetroAchievements sign-in at rest. Android seals the token with
 * the Keystore (SignInStore/KeystoreBox); a handheld Linux build has no secret
 * service, so its actual is a stated design (a 0600 file in the data folder),
 * named in the parity checklist rather than discovered later.
 */
interface CredentialStore {
    suspend fun save(signIn: SignIn)
    suspend fun load(): SignIn?
    suspend fun clear()
}

/** Sealing a secret for storage; Android's actual is KeystoreBox. */
interface SecretBox {
    fun seal(plain: ByteArray): String
    fun open(sealed: String): ByteArray?
}

/** Seam 8: sharing a file through the platform's share sheet. */
interface ShareService {
    fun shareFile(file: File, mime: String, title: String)
}

/** Seam 8: opening a web page in the platform's browser. */
interface UrlOpener {
    fun open(url: String)
}

/**
 * Seam 1's picked folder as shared code sees it: an opaque id (on Android,
 * today's tree-URI string byte-for-byte, so stored values keep working) and
 * the name to show.
 */
data class PickedFolder(val id: String, val displayName: String)

/**
 * Seam 5's pad as shared code sees it: identity and shape, no platform event
 * types. The model (players, mappings, profiles, hotkeys) is common and keeps
 * Android keycodes canonical, because the controls JSON files persist them.
 */
data class PadInfo(
    val descriptor: String,
    val name: String,
    val vendorId: Int,
    val productId: Int,
    val builtIn: Boolean,
    val hasSticks: Boolean,
)
