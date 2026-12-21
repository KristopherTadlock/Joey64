package com.joeysretro.joey64.controls

import android.view.InputDevice

/**
 * The Android side of Controls: which input devices are controllers, which one is this device's own,
 * and the setup a controller gets when it's first seen (Auto map, else by position).
 *
 * The rules themselves are shared ([PadRules], item 5); this wrapper builds [PadInfo] from
 * [InputDevice] and maps results back. "Built in" can't be read from [InputDevice.isExternal]:
 * the AYN Thor's own pad sits on USB and reports external, so a pad is built in when it isn't
 * external or its ID is a known handheld's.
 */
object PadDevices {
    private val rules = PadRules(pads = {
        InputDevice.getDeviceIds().toList().mapNotNull { InputDevice.getDevice(it)?.toPadInfo() }
    })

    /** The shared rules over Android's devices, for callers already speaking [PadInfo]. */
    fun rules(): PadRules = rules

    /** Pads whose maker's system may call them external though they're the handheld's own ([isBuiltIn]). */
    internal fun builtInId(vendorId: Int, productId: Int): Boolean = PadRules.builtInId(vendorId, productId)

    fun isPad(d: InputDevice): Boolean = rules.isPad(d.toPadInfo())

    fun pads(): List<InputDevice> =
        InputDevice.getDeviceIds().toList().mapNotNull { InputDevice.getDevice(it) }.filter { isPad(it) }

    fun isBuiltIn(d: InputDevice): Boolean = rules.isBuiltIn(d.toPadInfo())

    fun builtIn(): InputDevice? = pads().firstOrNull { isBuiltIn(it) }

    fun noSticks(d: InputDevice?): Boolean = rules.noSticks(d?.toPadInfo())

    fun fixStickless(set: ControlsSet): ControlsSet? = rules.fixStickless(set)

    fun fixToggleFace(set: ControlsSet): ControlsSet? = rules.fixToggleFace(set)

    fun fixToggleFaceOnce(store: ControlsStore, log: (String) -> Unit) = rules.fixToggleFaceOnce(store, log)

    fun face(d: InputDevice?): AutoMap.FaceCodes = rules.face(d?.toPadInfo())

    fun choiceFor(d: InputDevice): DeviceChoice = rules.choiceFor(d.toPadInfo())

    fun matches(choice: DeviceChoice, d: InputDevice): Boolean = rules.matches(choice, d.toPadInfo())

    /** The device [choice] stands for, if it's connected now. */
    fun deviceFor(choice: DeviceChoice): InputDevice? = pads().firstOrNull { matches(choice, it) }

    /** Auto map's layouts for [d] (the table in `docs/n64-controllers.md`); more than one needs a press of A to pick. */
    fun layouts(d: InputDevice): List<AutoMap.Layout> = rules.layouts(d.toPadInfo())

    fun autoSetup(d: InputDevice?, choice: DeviceChoice, keep: PlayerSetup? = null,
                  face: AutoMap.FaceCodes = face(d)): PlayerSetup =
        rules.autoSetup(d?.toPadInfo(), choice, keep, face)

    fun firstSet(tv: Boolean = false): ControlsSet = rules.firstSet(tv)
}

/**
 * The new controller card, Android form: the decision is shared ([NewPads]);
 * seen/answer persistence stays with [ControlsStore] as before (controller
 * binding is platform-local, item 5 design section 5).
 */
fun NewPads.cardFor(store: ControlsStore, d: InputDevice, event: Boolean): NewPadCard? = cardFor(
    rules = PadDevices.rules(),
    d = d.toPadInfo(),
    event = event,
    seen = store.padSeen(d.descriptor),
    settings = store.connecting(),
    all = store.all(),
    builtInPresent = PadDevices.builtIn() != null,
)

/** Saves the card's answer; returns All games after a pick, or null. */
fun NewPads.answer(store: ControlsStore, shown: NewPadCard, d: InputDevice?, player: Int): ControlsSet? {
    val answer = answer(PadDevices.rules(), shown, d?.toPadInfo(), player, store.connecting())
    answer.markSeen?.let { store.markPadSeen(it) }
    answer.set?.let { store.saveAll(it) }
    return answer.set
}
