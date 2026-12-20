package com.joeysretro.joey64.launcher.storage

/** Recognising a 64DD IPL dump by size and first bytes, in any byte order. */
object IplDump {
    /** Every 64DD IPL is 4 MiB, in each byte order. */
    const val IPL_SIZE = 4L * 1024 * 1024

    private val Z64 = byteArrayOf(0x80.toByte(), 0x27, 0x07, 0x40)
    private val V64 = byteArrayOf(0x27, 0x80.toByte(), 0x40, 0x07)
    private val N64 = byteArrayOf(0x40, 0x07, 0x27, 0x80.toByte())

    private fun starts(b: ByteArray, m: ByteArray) = b.size >= 4 && (0 until 4).all { b[it] == m[it] }

    /** True when [head] (at least its first 4 bytes) starts like an IPL in any byte order. */
    fun isIplStart(head: ByteArray): Boolean = head.size >= 4 && (starts(head, Z64) || starts(head, V64) || starts(head, N64))

    /** A 64DD IPL dump by its size and first bytes (a file in a ROM folder the scan didn't take as a game). */
    fun isIplDump(head: ByteArray, size: Long): Boolean = size == IPL_SIZE && isIplStart(head)
}
