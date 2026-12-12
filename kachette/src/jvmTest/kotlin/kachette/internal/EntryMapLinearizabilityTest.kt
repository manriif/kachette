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
package kachette.internal

import org.jetbrains.lincheck.Lincheck
import org.jetbrains.lincheck.LincheckSettings
import org.jetbrains.lincheck.datastructures.IntGen
import org.jetbrains.lincheck.datastructures.Operation
import org.jetbrains.lincheck.datastructures.Param
import java.util.concurrent.atomic.AtomicBoolean
import kotlin.test.Test

private const val KEY = "key"

/**
 * Checks with Lincheck that the table of entries is linearizable while it grows. The keys share
 * one bin, which splits in two when the table grows, so the threads meet in the same lists.
 *
 * The table grows once, from 16 bins to 32. The model checker takes a longer loop over the bins
 * of a table for a thread that never ends. One thread at a time removes: a cache removes an
 * entry that it retired, which no other thread then removes.
 */
@Param(name = KEY, gen = IntGen::class, conf = "0:3")
class EntryMapLinearizabilityTest {

    private val map = EntryMap<CrowdedKey, Int>()
    private val grown = AtomicBoolean()
    private val removing = Any()

    @Operation
    fun contains(@Param(name = KEY) key: Int): Boolean = map[CrowdedKey(key)] != null

    @Operation
    fun putIfAbsent(@Param(name = KEY) key: Int): Boolean =
        map.putIfAbsent(PlainEntry(CrowdedKey(key))) == null

    @Operation
    fun remove(@Param(name = KEY) key: Int): Boolean = synchronized(removing) {
        val entry = map[CrowdedKey(key)]

        if (entry != null) {
            map.remove(entry)
        }

        entry != null
    }

    @Operation
    fun grow() {
        if (!grown.getAndSet(true)) {
            map.grow()
        }
    }

    @Test
    fun modelChecking() {
        val settings = LincheckSettings().apply {
            scenarioGeneration {
                randomScenarios = 100
                invocationsPerScenario = 2_000
            }

            modelChecking()
        }

        Lincheck.runConcurrentTest(settings, this::class)
    }

    @Test
    fun stress() {
        val settings = LincheckSettings().apply {
            scenarioGeneration {
                randomScenarios = 100
                invocationsPerScenario = 5_000
            }
        }

        Lincheck.runConcurrentTest(settings, this::class)
    }
}
