package com.joeysretro.joey64.linux.game

/**
 * The KMS pace deadline (design 03 section 7): there is no compositor and no
 * frame deadline to publish, so this logs the same header shape as Android's
 * PaceDeadline -- refresh, "no compositor" -- and publishes nothing. The
 * renderer paces from the panel refresh and vblank instead.
 */
object PaceDeadlineKms {
    fun header(refreshHz: Double): String =
        "pace deadline: refresh %.2f Hz, no compositor (KMS): no deadline published"
            .format(refreshHz)

    fun log(refreshHz: Double, log: (String) -> Unit) {
        log(header(refreshHz))
    }
}
