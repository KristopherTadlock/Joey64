package com.joeysretro.joey64.launcher.screens

import com.joeysretro.joey64.platform.PlatformCaps

/**
 * Item 8 section 3: one visibility gate per Settings row that a platform
 * can hide, used by the tabs and by settings search alike, so the two
 * cannot drift. A tab writes `if (RowGate.X.shown(caps))` around its row
 * and the search row carries the same gate; SettingsSearchTest checks
 * every gated search row's gate is named beside the row in its tab.
 * Hidden rows keep their stored values untouched (D7).
 */
enum class RowGate { Always, Turn, Cutout, UpdateCheck, Drivers, AudioFocus, Thermal, NotificationAsk,
    // Item 11 section 4 (VideoCaps): Renderer + parallel-RDP-only rows, the GL/Vulkan picture
    // passes, texture packs, RetroArch presets.
    VulkanRenderer, RendererPick, GlPasses, TexturePacks, SlangPresets,
    // The fork's core only: the one that reads G64N_ASYNC.
    AsyncShaders }

fun RowGate.shown(c: PlatformCaps): Boolean = when (this) {
    RowGate.Always -> true
    RowGate.Turn -> c.screenTurn
    RowGate.Cutout -> c.displayCutout
    RowGate.UpdateCheck -> c.updateCheck
    RowGate.Drivers -> c.userDrivers
    RowGate.AudioFocus -> c.audioFocus
    RowGate.Thermal -> c.thermalGovernor
    RowGate.NotificationAsk -> c.notificationAsk
    RowGate.VulkanRenderer -> c.video.vulkanRenderer
    RowGate.RendererPick -> c.video.vulkanRenderer || c.video.glide64
    RowGate.GlPasses -> c.video.glPasses
    RowGate.TexturePacks -> c.video.texturePacks
    RowGate.SlangPresets -> c.video.slangPresets
    RowGate.AsyncShaders -> c.video.glide64
}
