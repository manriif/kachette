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
@file:OptIn(ExperimentalForeignApi::class, UnsafeNumber::class)

package kachette.pressure.internal

import kachette.pressure.MemoryPressure
import kotlinx.cinterop.ExperimentalForeignApi
import kotlinx.cinterop.UnsafeNumber
import kotlinx.cinterop.convert
import platform.Foundation.NSNotificationCenter
import platform.darwin.DISPATCH_MEMORYPRESSURE_CRITICAL
import platform.darwin.DISPATCH_MEMORYPRESSURE_WARN
import platform.darwin.DISPATCH_SOURCE_TYPE_MEMORYPRESSURE
import platform.darwin.dispatch_get_global_queue
import platform.darwin.dispatch_resume
import platform.darwin.dispatch_source_create
import platform.darwin.dispatch_source_get_data
import platform.darwin.dispatch_source_set_event_handler
import platform.darwin.dispatch_source_t
import platform.posix.QOS_CLASS_UTILITY

/**
 * The name of the notification that UIKit posts when an app enters the background, on iOS and
 * tvOS. It is written by its value, since the other Apple platforms have no UIKit to take it
 * from. The notification never comes there.
 */
internal const val ENTERED_BACKGROUND = "UIApplicationDidEnterBackgroundNotification"

// A source stops once released, so this one stays referenced for the life of the process
private var Source: dispatch_source_t = null

internal actual fun watchMemoryPressure(report: (MemoryPressure) -> Unit) {
    // A suspended app runs no code, and the system stops it without a warning. So the caches
    // respond when the app enters the background, on the main thread, before the app is
    // suspended. The notification center keeps the observer.
    val _ = NSNotificationCenter.defaultCenter.addObserverForName(
        name = ENTERED_BACKGROUND,
        `object` = null,
        queue = null,
        usingBlock = { report(Background) },
    )

    val source = dispatch_source_create(
        DISPATCH_SOURCE_TYPE_MEMORYPRESSURE,
        0.convert(),
        (DISPATCH_MEMORYPRESSURE_WARN or DISPATCH_MEMORYPRESSURE_CRITICAL).convert(),
        dispatch_get_global_queue(QOS_CLASS_UTILITY.convert(), 0.convert()),
    ) ?: return

    dispatch_source_set_event_handler(source) {
        val events: Int = dispatch_source_get_data(source).convert()

        if (events and DISPATCH_MEMORYPRESSURE_CRITICAL != 0) {
            report(Critical)
        } else if (events and DISPATCH_MEMORYPRESSURE_WARN != 0) {
            report(Moderate)
        }
    }

    dispatch_resume(source)
    Source = source
}
