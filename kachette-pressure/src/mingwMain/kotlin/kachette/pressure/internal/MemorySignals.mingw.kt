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
import koncurrent.sleep
import koncurrent.thread
import kotlinx.cinterop.ExperimentalForeignApi
import platform.windows.CreateMemoryResourceNotification
import platform.windows.INFINITE
import platform.windows.WAIT_OBJECT_0
import platform.windows.WaitForSingleObject

internal actual fun watchMemoryPressure(report: (MemoryPressure) -> Unit) {
    val lowMemory = CreateMemoryResourceNotification(LowMemoryResourceNotification) ?: return

    val _ = thread(isDaemon = true, name = "Kachette memory pressure") {
        // The notification stays signaled while memory is low, so the thread pauses before it
        // waits again
        while (WaitForSingleObject(lowMemory, INFINITE) == WAIT_OBJECT_0) {
            report(Critical)
            sleep(Pause)
        }
    }
}
