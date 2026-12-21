package com.joeysretro.joey64.launcher.screens

import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect

/** Android 17+: ACCESS_LOCAL_NETWORK for rooms On this Wi-Fi (see NetplayScreens). */
@Composable
actual fun LanPermissionAsk(asked: () -> Boolean, askedNow: () -> Unit, granted: () -> Unit) {
    if (android.os.Build.VERSION.SDK_INT < 37) return
    val ctx = androidx.compose.ui.platform.LocalContext.current
    val perm = "android.permission.ACCESS_LOCAL_NETWORK"
    val ask = androidx.activity.compose.rememberLauncherForActivityResult(
        androidx.activity.result.contract.ActivityResultContracts.RequestPermission()
    ) { ok ->
        com.joeysretro.joey64.JLog.i("Netplay", "local network permission: ${if (ok) "granted" else "refused"}")
        if (ok) granted()
    }
    LaunchedEffect(Unit) {
        if (ctx.checkSelfPermission(perm) != android.content.pm.PackageManager.PERMISSION_GRANTED && !asked()) {
            askedNow()
            ask.launch(perm)
        }
    }
}
