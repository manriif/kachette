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
package kachette.pressure

import kachette.pressure.internal.HeapSignals
import kachette.pressure.internal.Pause
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.time.TestTimeSource

/**
 * The pressures that a heap tells, from what the tests say that its collections left.
 */
class HeapSignalsTest {

    private val time = TestTimeSource()
    private val reported = ArrayList<MemoryPressure>()
    private val signals = HeapSignals(report = { reported += it }, timeSource = time)

    @Test
    fun heapUnderItsSharesIsNoPressure() {
        signals.collected(used = 79, max = 100)

        assertEquals(emptyList(), reported)
    }

    @Test
    fun eachShareIsALevel() {
        signals.collected(used = 80, max = 100)
        time += Pause
        signals.collected(used = 90, max = 100)

        assertEquals(listOf(MemoryPressure.Moderate, MemoryPressure.Critical), reported)
    }

    @Test
    fun levelThatLastsPassesAgainAfterThePause() {
        signals.collected(used = 85, max = 100)
        signals.collected(used = 85, max = 100)

        assertEquals(listOf(MemoryPressure.Moderate), reported)

        time += Pause
        signals.collected(used = 85, max = 100)

        assertEquals(listOf(MemoryPressure.Moderate, MemoryPressure.Moderate), reported)
    }

    @Test
    fun moreSevereLevelPassesAtOnce() {
        signals.collected(used = 85, max = 100)
        signals.collected(used = 95, max = 100)
        signals.collected(used = 95, max = 100)
        signals.collected(used = 85, max = 100)

        assertEquals(listOf(MemoryPressure.Moderate, MemoryPressure.Critical), reported)
    }
}
