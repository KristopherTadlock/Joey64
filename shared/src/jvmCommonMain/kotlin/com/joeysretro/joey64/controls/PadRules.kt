package com.joeysretro.joey64.controls

import com.joeysretro.joey64.platform.LayoutToggle
import com.joeysretro.joey64.platform.PadAxis
import com.joeysretro.joey64.platform.PadKey

/** What a device is, as classification found it (item 5 design section 2). */
enum class PadClass { PAD, KEYBOARD, TOUCHSCREEN, SYSTEM_KEYS, MOUSE, OTHER }

/**
 * A plain description of an input device, the facts controller binding and
 * the pad rules need (item 5 design sections 2 and 4): identity string,
 * name, IDs, bus, class, built-in/external, keys and axes it has, vibrator.
 * Android builds it from InputDevice; Linux from the evdev registry. How
 * identity is stored is the separate controller binding work's, not this.
 */
class PadInfo(
    val id: Int,
    val identity: String,
    val name: String,
    val vendor: Int,
    val product: Int,
    val external: Boolean,
    val virtual: Boolean,
    val pad: Boolean,
    val hasKeys: (IntArray) -> BooleanArray,
    val axes: Set<Int>,
    val vibrator: Boolean,
    val version: Int = 0,
    /** Kernel bus type (BUS_USB 3, BUS_BLUETOOTH 5, BUS_VIRTUAL 6...); -1 on Android. */
    val bus: Int = -1,
    val deviceClass: PadClass = if (pad) PadClass.PAD else PadClass.OTHER,
) {
    fun hasKey(code: Int): Boolean = hasKeys(intArrayOf(code)).firstOrNull() == true
    override fun toString() = "PadInfo(id=$id '$name' %04x:%04x bus=$bus $deviceClass identity=$identity)"
        .format(vendor, product)
}

/**
 * The device-independent pad rules, moved from Android's PadDevices (item 5
 * design section 4): which devices are pads, which is this device's own,
 * stickless/toggle fixes, Auto map setup. [pads] supplies the connected
 * pads (Android: InputDevice; Linux: the registry via ConnectedPads).
 */
class PadRules(
    pads: () -> List<PadInfo>,
    private val toggle: LayoutToggle = LayoutToggle.NEVER,
) {
    // Not named as [pads]: inside that function its own name came first, and it called itself without end.
    private val connected = pads

    fun isPad(d: PadInfo): Boolean = d.pad && !d.virtual

    fun pads(): List<PadInfo> = connected().filter { isPad(it) }

    fun isBuiltIn(d: PadInfo): Boolean = !d.external ||
        builtInId(d.vendor, d.product) && !AutoMap.passedOn(d.vendor, d.product, d.name)

    fun builtIn(): PadInfo? = pads().firstOrNull { isBuiltIn(it) }

    /**
     * A built-in pad with no stick buttons (no L3 / R3) has no sticks (approved stickless mockup 2026-11-13). The axes it
     * reports can't tell: the KONKR Pocket Block's "AYANEO Controller" reports two sticks that never move.
     */
    fun noSticks(d: PadInfo?): Boolean = d != null && isBuiltIn(d) &&
        d.hasKeys(intArrayOf(PadKey.BUTTON_THUMBL, PadKey.BUTTON_THUMBR)).none { it }

    /** See PadDevices.fixStickless: sets made before stickless pads were known move to the stickless setup. */
    fun fixStickless(set: ControlsSet): ControlsSet? {
        val d = builtIn() ?: return null
        if (!noSticks(d)) return null
        val s = AutoMap.stickless(DeviceChoice.BuiltIn, face(d))
        var out = set
        for (i in 0..3) {
            val p = set.players[i]
            if (p.device != DeviceChoice.BuiltIn || p.cHold != null || p.stick != StickSource.LeftStick) continue
            if (!N64Button.C.all { p.buttons[it] == PadInput.RIGHT_STICK[it] }) continue
            out = out.with(i, p.copy(stick = s.stick, cHold = s.cHold, buttons = p.buttons + N64Button.C.associateWith { s.buttons[it] }))
        }
        return out.takeIf { it != set }
    }

    /** See PadDevices.fixToggleFace: pre-toggle sets move off the by-position Auto map. */
    fun fixToggleFace(set: ControlsSet): ControlsSet? {
        val d = builtIn() ?: return null
        if (PadProfiles.profile(d).faceCodes != PadProfiles.FaceCodes.NINTENDO_LABELS) return null
        val old = autoSetup(d, DeviceChoice.BuiltIn, face = AutoMap.FaceCodes.POSITION)
        val faceKeys = setOf(PadKey.BUTTON_A, PadKey.BUTTON_B, PadKey.BUTTON_X, PadKey.BUTTON_Y)
        fun faceOf(s: PlayerSetup) = s.buttons.filterValues { it is PadInput.Key && it.code in faceKeys }
        val swap = mapOf(PadKey.BUTTON_A to PadKey.BUTTON_B, PadKey.BUTTON_B to PadKey.BUTTON_A,
            PadKey.BUTTON_X to PadKey.BUTTON_Y, PadKey.BUTTON_Y to PadKey.BUTTON_X)
        var out = set
        for (i in 0..3) {
            val p = set.players[i]
            if (p.device != DeviceChoice.BuiltIn || faceOf(p) != faceOf(old) || faceOf(p).isEmpty()) continue
            val moved = p.buttons.mapValues { (_, v) -> if (v is PadInput.Key && v.code in swap) PadInput.Key(swap.getValue(v.code)) else v }
            out = out.with(i, p.copy(buttons = moved))
        }
        return out.takeIf { it != set }
    }

    /** [fixToggleFace] on All games and every game's own controls, once per install (see PadDevices). */
    fun fixToggleFaceOnce(store: ControlsStore, log: (String) -> Unit) {
        if (store.toggleFaceDone() || !store.hasAll()) return
        builtIn() ?: return
        val all = store.all()
        fixToggleFace(all)?.let { store.saveAll(it); log("controls: this pad's layout toggle is read now, All games' old Auto map moved") }
        for (name in store.gamesWithOwn()) {
            val own = store.game(name) ?: continue
            val withPads = ControlsSet(List(4) { i -> own.players[i].copy(device = all.players[i].device) })
            val fixed = fixToggleFace(withPads) ?: continue
            store.saveGame(name, ControlsSet(List(4) { i -> fixed.players[i].copy(device = own.players[i].device) }))
            log("controls: $name's own controls moved for this pad's layout toggle")
        }
        store.markToggleFaceDone()
    }

    fun face(d: PadInfo?): AutoMap.FaceCodes =
        if (PadProfiles.profile(d).faceCodes == PadProfiles.FaceCodes.NINTENDO_LABELS) AutoMap.FaceCodes.NINTENDO_LABELS
        else AutoMap.FaceCodes.POSITION

    fun choiceFor(d: PadInfo): DeviceChoice =
        if (isBuiltIn(d)) DeviceChoice.BuiltIn else DeviceChoice.Pad(d.identity, d.name)

    fun matches(choice: DeviceChoice, d: PadInfo): Boolean = when (choice) {
        DeviceChoice.BuiltIn -> isBuiltIn(d)
        DeviceChoice.None -> false
        is DeviceChoice.Pad -> choice.descriptor == d.identity
    }

    /** The device [choice] stands for, if it's connected now. */
    fun deviceFor(choice: DeviceChoice): PadInfo? = pads().firstOrNull { matches(choice, it) }

    /** Auto map's layouts for [d]; more than one needs a press of A to pick. */
    fun layouts(d: PadInfo): List<AutoMap.Layout> =
        AutoMap.layoutsFor(d.vendor, d.product, d.name, d.hasKeys, PadAxis.RX in d.axes)

    /** The setup [d] gets as [choice]: Auto map layout, else by position; stick/dead zone/pak stay [keep]'s. */
    fun autoSetup(d: PadInfo?, choice: DeviceChoice, keep: PlayerSetup? = null, face: AutoMap.FaceCodes = face(d)): PlayerSetup {
        if (noSticks(d)) {
            val s = AutoMap.stickless(choice, face)
            return if (keep == null) s else s.copy(deadZone = keep.deadZone, pak = keep.pak, feel = keep.feel)
        }
        val s = d?.let { layouts(it).firstOrNull() }?.let { AutoMap.fromLayout(choice, it, face) } ?: AutoMap.byPosition(choice, face)
        return if (keep == null) s else s.copy(stick = keep.stick, deadZone = keep.deadZone, pak = keep.pak, feel = keep.feel)
    }

    /** The first-run set: player 1 on this device's own pad (a TV has none: player 1 starts with None). */
    fun firstSet(tv: Boolean = false): ControlsSet {
        val d = ControlsSet.defaults()
        if (tv && builtIn() == null) return d.with(0, AutoMap.byPosition(DeviceChoice.None, AutoMap.FaceCodes.POSITION))
        return d.with(0, autoSetup(builtIn(), DeviceChoice.BuiltIn))
    }

    /** [code] from [d] as its layout toggle's Nintendo position sends it (capture saves that). */
    fun faceKey(d: PadInfo?, code: Int): Int = PadProfiles.faceKey(d, code, toggle)

    /** The input a captured key names, with this rules' toggle read (PadCaptureLogic.keyInput). */
    fun captureKey(e: com.joeysretro.joey64.platform.PadKeyEvent, d: PadInfo?): PadInput? =
        PadCaptureLogic.keyInput(e, d, toggle)

    /** Whether [d] is in its Xbox position now (PadProfiles over this rules' toggle seam). */
    fun xboxLetters(d: PadInfo?): Boolean = PadProfiles.xboxLetters(d, toggle)

    companion object {
        /** Handhelds' own pads that report external (AYN, Retroid, Anbernic; see PadDevices' history). */
        private val BUILT_IN_IDS = setOf(0x2020 shl 16 or 0x0111,
            0x2020 shl 16 or 0x0112,
            0x2022 shl 16 or 0x3001,
            0x2022 shl 16 or 0x3002,
            0x484b shl 16 or 0x1101)

        /** Pads whose maker's system may call them external though they're the handheld's own. */
        fun builtInId(vendorId: Int, productId: Int): Boolean = (vendorId shl 16 or productId) in BUILT_IN_IDS
    }
}
