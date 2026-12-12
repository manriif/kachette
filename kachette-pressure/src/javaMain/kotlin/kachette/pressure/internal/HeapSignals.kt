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

import kachette.pressure.MemoryPressure
import kotlin.time.TimeSource

/**
 * The share of its maximum that a heap holds after a collection, from which it is at
 * [MemoryPressure.Moderate].
 */
internal const val MODERATE_SHARE = 0.8

private const val CRITICAL_SHARE = 0.9

/**
 * Turns what a heap holds after its collections into memory pressures, and passes them to
 * [report]: `Moderate` from 80% of the maximum of the heap, `Critical` from 90%.
 *
 * A heap tells a state at each collection, not an event. So a level passes once, then waits for
 * [Pause] before it passes again. A level more severe than the last one passes at once.
 *
 * One thread calls [collected], the one that hears of the collections, so nothing guards the
 * state.
 */
internal class HeapSignals(
    private val report: (MemoryPressure) -> Unit,
    private val timeSource: TimeSource = TimeSource.Monotonic,
) {

    // The last level that passed, and when. They let the first level pass at once.
    private var last = MemoryPressure.Moderate
    private var mark = timeSource.markNow() - Pause

    /**
     * Tells that a collection left [used] bytes in a heap that holds [max] at most.
     */
    fun collected(used: Long, max: Long) {
        val pressure: MemoryPressure = when {
            used >= max * CRITICAL_SHARE -> Critical
            used >= max * MODERATE_SHARE -> Moderate
            else -> return
        }

        if (pressure <= last && mark.elapsedNow() < Pause) {
            return
        }

        last = pressure
        mark = timeSource.markNow()
        report(pressure)
    }
}
