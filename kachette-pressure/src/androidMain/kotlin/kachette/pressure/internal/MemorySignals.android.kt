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
package kachette.pressure.internal

import android.content.ComponentCallbacks2
import android.content.res.Configuration
import kachette.pressure.MemoryPressure
import java.lang.ref.PhantomReference
import java.lang.ref.ReferenceQueue
import kotlin.concurrent.thread

// PressureInitializer receives the trim levels, from the start of the process. Android has taken
// away the ones that tell a shortage, so the module also watches the heap of the app, which is
// what the caches fill.
internal actual fun watchMemoryPressure(report: (MemoryPressure) -> Unit) {
    val signals = HeapSignals(report)
    val runtime = Runtime.getRuntime()

    watchCollections {
        signals.collected(runtime.totalMemory() - runtime.freeMemory(), runtime.maxMemory())
    }
}

/**
 * Calls [collected] after each collection of the heap, on a daemon thread.
 *
 * Android has no management API to tell of a collection. So the thread leaves an object to the
 * collector, and waits for the reference that the collector enqueues once it took the object.
 */
internal fun watchCollections(collected: () -> Unit) {
    val _ = thread(isDaemon = true, name = "Kachette memory pressure") {
        val queue = ReferenceQueue<Any>()

        while (true) {
            val sentinel = PhantomReference(Any(), queue)

            // The collector only enqueues a reference that is still reachable. Comparing the
            // sentinel after the wait keeps it so.
            if (queue.remove() === sentinel) {
                collected()
            }
        }
    }
}

/**
 * Passes the trim levels of Android on as memory pressures.
 */
internal class TrimMemoryCallbacks(private val report: (MemoryPressure) -> Unit) :
    ComponentCallbacks2 {

    // The running levels are deprecated, since Android only sends them before version 14
    @Suppress("DEPRECATION")
    override fun onTrimMemory(level: Int) {
        when {
            level >= ComponentCallbacks2.TRIM_MEMORY_BACKGROUND -> report(Background)
            level == ComponentCallbacks2.TRIM_MEMORY_UI_HIDDEN -> {}
            level >= ComponentCallbacks2.TRIM_MEMORY_RUNNING_CRITICAL -> report(Critical)
            level >= ComponentCallbacks2.TRIM_MEMORY_RUNNING_MODERATE -> report(Moderate)
        }
    }

    override fun onConfigurationChanged(newConfig: Configuration) {}

    @Deprecated("Superseded by onTrimMemory, and never called since Android 14")
    override fun onLowMemory() {}
}
