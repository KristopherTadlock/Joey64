package com.joeysretro.joey64.achievements

import java.net.URI

/**
 * RAOfflineProxy's address rules, shared (item 12 section 2): the proxy
 * itself is Android-only (D6), but RaBridge's request refusal runs the
 * same checks on both platforms. Where there is no proxy (Linux), a
 * stored OfflineBy.Proxy routes as Joey64 and is left stored.
 */
object RaProxyRules {
    /** Whether a request URL goes to the same scheme, host and port as [host]. */
    fun sameServer(url: String, host: String): Boolean {
        val a = try { URI(url.trim()) } catch (e: Exception) { return false }
        val b = try { URI(host.trim()) } catch (e: Exception) { return false }
        if (a.scheme == null || a.host == null || a.port < 0) return false
        return a.scheme.equals(b.scheme, ignoreCase = true) && a.host.equals(b.host, ignoreCase = true) && a.port == b.port
    }

    /** A request URL to an address on this device (the only place the proxy route sends to). */
    fun isLocalUrl(url: String): Boolean {
        val h = try { URI(url.trim()).host } catch (e: Exception) { return false } ?: return false
        return h == "127.0.0.1" || h.equals("localhost", ignoreCase = true) || h == "[::1]" || h == "::1"
    }

    /** A sign-in with a password (rcheevos' login2 with "p="): it only ever goes to RetroAchievements itself. */
    fun isPasswordLogin(post: String?): Boolean {
        if (post == null) return false
        val fields = post.split('&')
        return fields.any { it == "r=login2" || it == "r=login" } && fields.any { it.startsWith("p=") }
    }

    /** The route a stored choice takes where [proxyAvailable] says whether RAOfflineProxy exists here. */
    fun routeOf(by: OfflineBy, proxyHost: String?, proxyAvailable: Boolean): OfflineRoute =
        if (!proxyAvailable && by == OfflineBy.Proxy) OfflineRoute.of(OfflineBy.Joey64, null)
        else OfflineRoute.of(by, proxyHost)
}
