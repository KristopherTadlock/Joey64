package com.joeysretro.joey64.launcher

import android.os.Build
import android.view.InputDevice
import android.view.KeyEvent
import android.view.MotionEvent

/** Android's key/touch formatting for the shared [InputTrace] ring (item 7). */
private fun dev(d: InputDevice?): String {
    if (d == null) return "no device"
    val ext = if (android.os.Build.VERSION.SDK_INT >= 29 && d.isExternal) " ext" else ""
    // the name kept out of format(): a '%' in it would be read as a format
    return "'${d.name}' id ${d.id} " + "%04x:%04x src 0x%x".format(d.vendorId, d.productId, d.sources) + ext
}

fun InputTrace.key(e: KeyEvent, where: String = "library") {
    val act = when (e.action) { KeyEvent.ACTION_DOWN -> "down"; KeyEvent.ACTION_UP -> "up"; else -> "multiple" }
    // held: how long since its press (a key-up whose press came before the sleep shows a long one)
    val held = e.eventTime - e.downTime
    // a typing key (a letter, digit or symbol) is never named: it may be part of a password (release audit 2026-11-22)
    val typing = e.isPrintingKey && !KeyEvent.isGamepadButton(e.keyCode)
    val name = if (typing) "a typing key" else KeyEvent.keyCodeToString(e.keyCode)
    val scan = if (typing) "-" else "${e.scanCode}"
    add("$where key $act $name rep ${e.repeatCount} scan $scan held ${held} ms" +
        "${if (e.isCanceled) " canceled" else ""} flags 0x${Integer.toHexString(e.flags)}, ${dev(e.device)}")
}

fun InputTrace.touch(e: MotionEvent) {
    val a = e.actionMasked
    if (a != MotionEvent.ACTION_DOWN && a != MotionEvent.ACTION_UP && a != MotionEvent.ACTION_CANCEL &&
        a != MotionEvent.ACTION_POINTER_DOWN) return
    val act = when (a) { MotionEvent.ACTION_DOWN -> "down"; MotionEvent.ACTION_UP -> "up"
        MotionEvent.ACTION_CANCEL -> "cancel"; else -> "pointer down" }
    add("touch $act at ${e.x.toInt()},${e.y.toInt()} pointers ${e.pointerCount},${dev(e.device)}")
}

