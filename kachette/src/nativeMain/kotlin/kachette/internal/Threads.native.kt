/**
 * Copyright (C) 2026 Maanrifa Bacar Ali
 *
 * Permission is hereby granted, free of charge, to any person obtaining a copy
 * of this software and associated documentation files (the "Software"), to deal
 * in the Software without restriction, including without limitation the rights
 * to use, copy, modify, merge, publish, distribute, sublicense, and/or sell
 * copies of the Software, and to permit persons to whom the Software is
 * furnished to do so, subject to the following conditions:
 *
 * The above copyright notice and this permission notice shall be included in all
 * copies or substantial portions of the Software.
 *
 * THE SOFTWARE IS PROVIDED "AS IS", WITHOUT WARRANTY OF ANY KIND, EXPRESS OR
 * IMPLIED, INCLUDING BUT NOT LIMITED TO THE WARRANTIES OF MERCHANTABILITY,
 * FITNESS FOR A PARTICULAR PURPOSE AND NONINFRINGEMENT. IN NO EVENT SHALL THE
 * AUTHORS OR COPYRIGHT HOLDERS BE LIABLE FOR ANY CLAIM, DAMAGES OR OTHER
 * LIABILITY, WHETHER IN AN ACTION OF CONTRACT, TORT OR OTHERWISE, ARISING FROM,
 * OUT OF OR IN CONNECTION WITH THE SOFTWARE OR THE USE OR OTHER DEALINGS IN THE
 * SOFTWARE.
 */

@file:OptIn(ObsoleteWorkersApi::class)

package kachette.internal

import koncurrent.sleep
import kotlin.concurrent.atomics.AtomicIntArray
import kotlin.native.concurrent.ObsoleteWorkersApi
import kotlin.native.concurrent.Worker
import kotlin.time.Duration.Companion.microseconds

// What is left of a hash once shifted is one of the 4 096 monitors
private const val MONITOR_SHIFT = 20

// How many times a thread tries to take a monitor before it sleeps between two tries
private const val TRIES = 128
private val Pause = 50.microseconds

/**
 * What a monitor of [Monitors] holds while no thread has it.
 */
internal const val MONITOR_FREE = 0

/**
 * What a monitor of [Monitors] holds while a thread has it.
 */
internal const val MONITOR_TAKEN = 1

/**
 * The monitors of the entries. Kotlin/Native gives no monitor to an object. The entries of every
 * cache share these numbers instead, so that an entry needs no field for its own.
 *
 * A number does less than a lock, and costs less: a thread does not get in twice, and a thread
 * that waits sleeps instead of being woken up. The cache asks for nothing more. See
 * [exclusively].
 */
internal val Monitors = AtomicIntArray(1 shl (Int.SIZE_BITS - MONITOR_SHIFT))

// Kotlin gives a worker to every thread that runs Kotlin code, foreign threads included
internal actual fun currentThreadId(): Int = Worker.current.id

internal actual inline fun <T> exclusively(entry: Entry<*, *>, action: () -> T): T {
    val monitor = monitorOf(entry)

    if (!Monitors.compareAndSetAt(monitor, MONITOR_FREE, MONITOR_TAKEN)) {
        awaitMonitor(monitor)
    }

    try {
        return action()
    } finally {
        Monitors.storeAt(monitor, MONITOR_FREE)
    }
}

/**
 * Returns the place of the monitor of [entry] in [Monitors].
 */
internal fun monitorOf(entry: Entry<*, *>): Int {
    // The identity hash code comes from the address, whose low bits are the same for all objects
    return (entry.hashCode() * FIBONACCI) ushr MONITOR_SHIFT
}

/**
 * Takes the monitor at the place [monitor] of [Monitors], once the thread that has it lets go.
 */
internal fun awaitMonitor(monitor: Int) {
    var tries = 0

    while (
        Monitors.loadAt(monitor) != MONITOR_FREE ||
        !Monitors.compareAndSetAt(monitor, MONITOR_FREE, MONITOR_TAKEN)
    ) {
        if (++tries > TRIES) {
            sleep(Pause)
        }
    }
}
