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
@file:OptIn(ExperimentalForeignApi::class)

package kachette.pressure.internal

import kachette.pressure.MemoryPressure
import koncurrent.thread
import kotlinx.cinterop.ExperimentalForeignApi
import kotlinx.cinterop.alloc
import kotlinx.cinterop.allocArray
import kotlinx.cinterop.convert
import kotlinx.cinterop.get
import kotlinx.cinterop.memScoped
import kotlinx.cinterop.ptr
import kotlinx.cinterop.refTo
import kotlinx.cinterop.toKString
import platform.posix.EINTR
import platform.posix.O_NONBLOCK
import platform.posix.O_RDWR
import platform.posix.POLLERR
import platform.posix.POLLHUP
import platform.posix.POLLNVAL
import platform.posix.POLLPRI
import platform.posix.S_IFMT
import platform.posix.S_IFREG
import platform.posix.close
import platform.posix.errno
import platform.posix.fstat
import platform.posix.getenv
import platform.posix.open
import platform.posix.poll
import platform.posix.pollfd
import platform.posix.stat
import platform.posix.write
import kotlin.io.encoding.Base64

// The pressure of the whole machine
private const val MACHINE_FILE = "/proc/pressure/memory"

// Stall times within a window of 2 s, the shortest that an unprivileged process may watch. The
// kernel reads a trigger with its terminating zero.
private const val MODERATE_TRIGGER = "some 150000 2000000\u0000"
private const val CRITICAL_TRIGGER = "full 100000 2000000\u0000"

// Linux tells the pressure through the triggers of Pressure Stall Information, where the kernel
// has it and lets the process watch it
internal actual fun watchMemoryPressure(report: (MemoryPressure) -> Unit) {
    // A service manager like systemd names the pressure file of the control group of the
    // service, which is where its own limit shows, and the trigger that its settings ask for
    val file = getenv("MEMORY_PRESSURE_WATCH")?.toKString() ?: MACHINE_FILE
    val asked = askedTrigger() ?: MODERATE_TRIGGER.encodeToByteArray()
    val moderate = openTrigger(file, asked) ?: return
    val critical = openTrigger(file, CRITICAL_TRIGGER.encodeToByteArray())

    if (critical == null) {
        close(moderate)
        return
    }

    val _ = thread(isDaemon = true, name = "Kachette memory pressure") {
        waitForTriggers(moderate, critical, report)
        close(moderate)
        close(critical)
    }
}

private fun waitForTriggers(moderate: Int, critical: Int, report: (MemoryPressure) -> Unit) {
    memScoped {
        val triggers = allocArray<pollfd>(2)
        triggers[0].fd = moderate
        triggers[0].events = POLLPRI.toShort()
        triggers[1].fd = critical
        triggers[1].events = POLLPRI.toShort()

        while (true) {
            if (poll(triggers, 2u, -1) < 0) {
                if (errno == EINTR) {
                    continue
                }

                return
            }

            val moderateEvents = triggers[0].revents.toInt()
            val criticalEvents = triggers[1].revents.toInt()

            // A trigger fails when the source of its events goes away. Waiting on it again would
            // return at once, forever.
            if ((moderateEvents or criticalEvents) and (POLLERR or POLLHUP or POLLNVAL) != 0) {
                return
            }

            if (criticalEvents and POLLPRI != 0) {
                report(Critical)
            } else if (moderateEvents and POLLPRI != 0) {
                report(Moderate)
            }
        }
    }
}

// The trigger that the service manager asks for, which it gives in Base64
private fun askedTrigger(): ByteArray? {
    val asked = getenv("MEMORY_PRESSURE_WRITE")?.toKString() ?: return null

    return try {
        Base64.decode(asked).takeIf { it.isNotEmpty() }
    } catch (_: IllegalArgumentException) {
        null
    }
}

/**
 * Opens [file] and writes [trigger] to it. Returns the descriptor that watches the trigger, or
 * `null` when the process cannot watch it.
 */
internal fun openTrigger(file: String, trigger: ByteArray): Int? {
    val descriptor = open(file, O_RDWR or O_NONBLOCK)

    if (descriptor < 0) {
        return null
    }

    // A pressure file is a regular file. A service manager that wants no watching names
    // /dev/null, which would take the trigger and never answer.
    val watches = isRegularFile(descriptor) &&
        write(descriptor, trigger.refTo(0), trigger.size.convert()) >= 0

    if (!watches) {
        close(descriptor)
        return null
    }

    return descriptor
}

private fun isRegularFile(descriptor: Int): Boolean = memScoped {
    val status = alloc<stat>()
    fstat(descriptor, status.ptr) == 0 && status.st_mode.toInt() and S_IFMT == S_IFREG
}
