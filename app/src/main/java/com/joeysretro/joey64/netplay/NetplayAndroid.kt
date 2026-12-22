package com.joeysretro.joey64.netplay

import android.content.Context
import com.joeysretro.joey64.platform.androidOnlineEnv

/** Android's Context entry points over the shared env-based objects (item 12). */
fun PlayTogether.browse(context: Context) = browse(androidOnlineEnv(context))
fun PlayTogether.host(context: Context, me: PlayTogether.Me, game: PlayTogether.Game): Boolean =
    host(androidOnlineEnv(context), me, game)
fun RoomList.init(context: Context) = init(androidOnlineEnv(context))
fun RouterAddress.set(context: Context) = set(androidOnlineEnv(context))
