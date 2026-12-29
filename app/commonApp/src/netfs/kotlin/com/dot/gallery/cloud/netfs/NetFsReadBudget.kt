/*
 * SPDX-FileCopyrightText: 2023-2026 IacobIacob01
 * SPDX-License-Identifier: Apache-2.0
 */

package com.dot.gallery.cloud.netfs

import java.io.ByteArrayOutputStream
import java.io.InputStream
import java.util.concurrent.Semaphore

/**
 * Caps how many bytes of network originals may sit in the Java heap at once. The loopback server
 * generates every grid thumbnail on its own thread and a thumbnail cache miss buffers the whole
 * original, so a folder of 20 MB JPEG XL files could exhaust a 512 MB heap (#1587). A caller that
 * asks for more than the whole budget takes all of it and runs alone.
 */
internal class NetFsReadBudget(capacityBytes: Long) {

    private val capacityUnits = (capacityBytes / UNIT_BYTES).coerceIn(1L, Int.MAX_VALUE.toLong()).toInt()
    private val permits = Semaphore(capacityUnits, true)

    /** Units reserved for [bytes]; unknown sizes (`<= 0`) reserve the whole budget. */
    fun unitsFor(bytes: Long): Int =
        if (bytes <= 0L) capacityUnits
        else ((bytes + UNIT_BYTES - 1) / UNIT_BYTES).coerceIn(1L, capacityUnits.toLong()).toInt()

    fun <T> withReservation(bytes: Long, block: () -> T): T {
        val units = unitsFor(bytes)
        permits.acquire(units)
        try {
            return block()
        } finally {
            permits.release(units)
        }
    }

    internal fun availableUnits(): Int = permits.availablePermits()

    companion object {
        private const val UNIT_BYTES = 1024L
        private const val MIN_CAPACITY_BYTES = 32L * 1024 * 1024

        /** An eighth of the heap, so other work and the decoded bitmaps keep the rest. */
        fun forHeap(maxHeapBytes: Long = Runtime.getRuntime().maxMemory()): NetFsReadBudget =
            NetFsReadBudget(maxOf(MIN_CAPACITY_BYTES, maxHeapBytes / 8))
    }
}

/**
 * Reads [input] to the end. When [expectedSize] is known the array is allocated once at that size,
 * instead of letting a [ByteArrayOutputStream] double past it and then copy (a 20.8 MB file peaked at
 * a 32 MB buffer plus the 20.8 MB copy). Falls back to growing if the stream is longer than expected.
 */
internal fun readFully(input: InputStream, expectedSize: Long, bufferBytes: Int): ByteArray {
    if (expectedSize !in 1L..MAX_ARRAY_BYTES) {
        return ByteArrayOutputStream().use { out ->
            input.copyTo(out, bufferBytes)
            out.toByteArray()
        }
    }
    val buffer = ByteArray(expectedSize.toInt())
    var filled = 0
    while (filled < buffer.size) {
        val read = input.read(buffer, filled, buffer.size - filled)
        if (read < 0) return buffer.copyOf(filled)
        filled += read
    }
    val next = input.read()
    if (next < 0) return buffer
    return ByteArrayOutputStream(buffer.size + bufferBytes).use { out ->
        out.write(buffer)
        out.write(next)
        input.copyTo(out, bufferBytes)
        out.toByteArray()
    }
}

private const val MAX_ARRAY_BYTES = Int.MAX_VALUE - 8L
