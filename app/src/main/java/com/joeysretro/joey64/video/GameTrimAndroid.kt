package com.joeysretro.joey64.video

import android.content.Context
import java.io.IOException

/** Android's gametrim.tsv asset into the shared [GameTrim] table. */
object GameTrimAndroid {
    fun load(ctx: Context) {
        try {
            ctx.assets.open("gametrim.tsv").bufferedReader().use { GameTrim.load(it.readText()) }
        } catch (e: IOException) { /* no table: no crop */ }
    }
}
