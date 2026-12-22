package com.joeysretro.joey64.netplay

import com.joeysretro.joey64.platform.OnlineEnv

/**
 * The router's address for a hosted room's NAT-PMP (upnp.cpp reads
 * N64_NETPLAY_GW): the network's default route, from the NetworkState
 * seam (Android's ConnectivityManager, since Android's main route table
 * that libnatpmp reads has none; Linux's /proc/net/route). Set before
 * the room asks the router for its port, both on the room screen
 * (PlayTogether.host) and when a game starts; a dev env override wins
 * there.
 */
object RouterAddress {
    fun set(env: OnlineEnv) {
        runCatching {
            env.setEnv("N64_NETPLAY_GW", env.network.gateway())
        }
    }
}
