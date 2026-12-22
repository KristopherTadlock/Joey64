package com.joeysretro.joey64.linux.video

import com.joeysretro.joey64.platform.KeyValueStore

/**
 * Whether games start on this [driver], from how the starts on it ended.
 *
 * A start that ended without a picture says little by itself: the driver may have taken the process down, but so may a
 * broken ROM, the memory, or the power key. The next start is GLideN64's, so nobody meets the same end twice in a row,
 * and then Vulkan has one more try, unless GLideN64 showed no picture either: then it wasn't Vulkan. A second end
 * without a picture, or an answer from the driver itself that it can't ([failed]), stands until the driver is another
 * or the player picks parallel-RDP in Settings, which is one more try too.
 *
 * Every step is written at once: what comes next may take the process with it.
 */
class VulkanTrial(private val kv: KeyValueStore, private val driver: String) {
    private enum class Step {
        /** Nothing against it. */
        CLEAR,
        /** A start on it has shown no picture yet; found at a start, it is one that never did. */
        FIRST,
        /** The GLideN64 start after that, no picture yet. */
        INSTEAD,
        /** GLideN64 played: the next start is Vulkan's again. */
        AGAIN,
        /** That start, as [FIRST]. */
        SECOND,
        FAILED,
        /** It failed with parallel-RDP picked: that same pick is no reason to try again. */
        FAILED_PICKED,
    }

    private var step: Step
        get() = kv.getString(KEY, null)?.split('|', limit = 2)?.takeIf { it.size == 2 && it[1] == driver }
            ?.let { (s, _) -> Step.entries.firstOrNull { it.name == s } } ?: Step.CLEAR
        set(s) { kv.edit().apply { if (s == Step.CLEAR) remove(KEY) else putString(KEY, "$s|$driver") }.commit() }

    /** What this process's start goes back to when it ends in good order before a picture; null: no start is under way. */
    private var before: Step? = null
    private var onVulkan = false

    /** The next start is GLideN64's. [picked]: Settings says parallel-RDP. */
    @Synchronized fun avoids(picked: Boolean): Boolean = when (step) {
        Step.FIRST, Step.SECOND, Step.FAILED_PICKED -> true
        Step.FAILED -> !picked
        Step.CLEAR, Step.INSTEAD, Step.AGAIN -> false
    }

    /** A game starts, on Vulkan or not. */
    @Synchronized fun starts(vulkan: Boolean, picked: Boolean) {
        val was = step
        onVulkan = vulkan
        before = if (vulkan && was == Step.INSTEAD) Step.CLEAR else was
        step = when {
            vulkan -> if (was == Step.AGAIN || was == Step.FAILED) Step.SECOND else Step.FIRST
            was == Step.FIRST -> Step.INSTEAD
            was == Step.SECOND -> (if (picked) Step.FAILED_PICKED else Step.FAILED).also { before = it }
            // Another pick meanwhile: parallel-RDP picked after it is a new one.
            was == Step.FAILED_PICKED && !picked -> Step.FAILED.also { before = it }
            else -> return
        }
    }

    /** Vulkan was started on, and has shown nothing yet. */
    @get:Synchronized val open: Boolean get() = onVulkan && before != null

    /** The game is on the screen. */
    @Synchronized fun shows() {
        if (before == null) return
        before = null
        if (onVulkan) step = Step.CLEAR else if (step == Step.INSTEAD) step = Step.AGAIN
    }

    /** The start ended in good order before a picture: it says nothing about the driver. */
    @Synchronized fun ends() {
        val b = before ?: return
        before = null
        if (step != b) step = b
    }

    /** The driver said it can't: no device, no window, no swapchain. */
    @Synchronized fun failed(picked: Boolean) {
        before = null
        onVulkan = false
        step = if (picked) Step.FAILED_PICKED else Step.FAILED
    }

    companion object {
        /** In the `device` store: the step and the driver it is about. */
        const val KEY = "vk_trial"
    }
}
