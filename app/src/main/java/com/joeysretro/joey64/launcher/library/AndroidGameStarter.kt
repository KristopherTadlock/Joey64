package com.joeysretro.joey64.launcher.library

import android.content.Context
import android.content.Intent
import androidx.core.content.FileProvider
import androidx.core.net.toUri
import com.joeysretro.joey64.MainActivity

/**
 * Item 7 section 4: Android's [GameStarter]. Builds the Intent exactly as
 * GameLauncher.intentFor and LibraryModel built it before: MainActivity's
 * game-start class, ACTION_VIEW, the data URI (a picked file's URI, or
 * FileProvider for an unpacked copy), the read grant, and each GameStart
 * field as the extra it was, with the same names.
 */
class AndroidGameStarter(private val context: Context) : GameStarter {
    override fun start(s: GameStart) {
        context.startActivity(intentFor(s))
    }

    fun intentFor(s: GameStart): Intent {
        val uri = when (val rom = s.rom) {
            is Rom.Picked -> rom.ref.toUri()
            is Rom.Unpacked -> FileProvider.getUriForFile(context, context.packageName + ".launch", rom.file)
        }
        val intent = MainActivity.gameStart(context)
            .setAction(Intent.ACTION_VIEW)
            .setDataAndType(uri, "application/octet-stream")
            .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        s.loadState?.let { intent.putExtra(GameStart.EXTRA_LOAD_STATE, it) }
        if (s.isDisk) intent.putExtra(GameStart.EXTRA_IS_DISK, true)
        s.ddCart?.let { cart ->
            // A picked cartridge as it is; an unpacked copy through the FileProvider, as GameLauncher handed it over.
            val ref = if (cart.startsWith("content://")) cart
                else FileProvider.getUriForFile(context, context.packageName + ".launch", java.io.File(cart)).toString()
            intent.putExtra(GameStart.EXTRA_DD_CART, ref)
        }
        s.needsCart?.let { intent.putExtra(GameStart.EXTRA_NEEDS_CART, it) }
        intent.putExtra(GameStart.EXTRA_SOURCE_URI, s.sourceRef)
            .putExtra(GameStart.EXTRA_SOURCE_NAME, s.sourceName)
            .putExtra(GameStart.EXTRA_TITLE, s.title)
            .putExtra(GameStart.EXTRA_MD5, s.md5)
        s.gameCode?.let { intent.putExtra(GameStart.EXTRA_GAME_CODE, it) }
        if (s.stateRing) intent.putExtra(GameStart.EXTRA_STATE_RING, true)
        if (s.casualState) intent.putExtra(GameStart.EXTRA_CASUAL_STATE, true)
        s.playNote?.let { intent.putExtra(GameStart.EXTRA_PLAY_NOTE, it) }
        s.netplay?.let { n ->
            n.host?.let { intent.putExtra(GameStart.EXTRA_NETPLAY_HOST, it) }
            n.join?.let { intent.putExtra(GameStart.EXTRA_NETPLAY_JOIN, it) }
            n.name?.let { intent.putExtra(GameStart.EXTRA_NETPLAY_NAME, it) }
            n.keys?.let { intent.putExtra(GameStart.EXTRA_NETPLAY_KEYS, it) }
            n.key?.let { intent.putExtra(GameStart.EXTRA_NETPLAY_KEY, it) }
        }
        return intent
    }
}

/** The GameStart an Intent carries (a failed start handed back to the library). */
fun gameStartOf(intent: Intent): GameStart = GameStart(
    rom = Rom.Picked(intent.data?.toString() ?: ""),
    loadState = intent.getStringExtra(GameStart.EXTRA_LOAD_STATE),
    isDisk = intent.getBooleanExtra(GameStart.EXTRA_IS_DISK, false),
    ddCart = intent.getStringExtra(GameStart.EXTRA_DD_CART),
    needsCart = intent.getStringExtra(GameStart.EXTRA_NEEDS_CART),
    sourceRef = intent.getStringExtra(GameStart.EXTRA_SOURCE_URI) ?: "",
    sourceName = intent.getStringExtra(GameStart.EXTRA_SOURCE_NAME) ?: "",
    title = intent.getStringExtra(GameStart.EXTRA_TITLE) ?: "",
    md5 = intent.getStringExtra(GameStart.EXTRA_MD5) ?: "",
    gameCode = intent.getStringExtra(GameStart.EXTRA_GAME_CODE),
    stateRing = intent.getBooleanExtra(GameStart.EXTRA_STATE_RING, false),
    casualState = intent.getBooleanExtra(GameStart.EXTRA_CASUAL_STATE, false),
    playNote = intent.getStringExtra(GameStart.EXTRA_PLAY_NOTE),
    netplay = NetplayStart(
        host = intent.getStringExtra(GameStart.EXTRA_NETPLAY_HOST),
        join = intent.getStringExtra(GameStart.EXTRA_NETPLAY_JOIN),
        name = intent.getStringExtra(GameStart.EXTRA_NETPLAY_NAME),
        keys = intent.getStringExtra(GameStart.EXTRA_NETPLAY_KEYS),
        key = intent.getStringExtra(GameStart.EXTRA_NETPLAY_KEY),
    ).takeIf { it.host != null || it.join != null || it.name != null || it.keys != null || it.key != null },
)
