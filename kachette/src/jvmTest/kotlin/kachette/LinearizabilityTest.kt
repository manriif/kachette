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
package kachette

import org.jetbrains.lincheck.Lincheck
import org.jetbrains.lincheck.LincheckSettings
import org.jetbrains.lincheck.datastructures.IntGen
import org.jetbrains.lincheck.datastructures.Operation
import org.jetbrains.lincheck.datastructures.Param
import kotlin.test.Test

private const val KEY = "key"
private const val VALUE = "value"

// Above the number of keys, so that no write evicts
private const val CAPACITY = 100L

/**
 * Checks with Lincheck that the calls on a key are linearizable in each cache. Lincheck runs
 * random operations from several threads. Then it looks for an order in which the same
 * operations, run one after the other, give the same results.
 *
 * The caches hold every key of the test, so that no write evicts. Which entry leaves while
 * threads write at once depends on the order in which the cache applies their writes, which a
 * run on one thread cannot tell. `size`, `toMap` and `clear` are left out. They go through the
 * keys one after the other, by design.
 */
@Param(name = KEY, gen = IntGen::class, conf = "0:3")
@Param(name = VALUE, gen = IntGen::class, conf = "1:3")
abstract class LinearizabilityTest {

    protected abstract val cache: MemoryCache<Int, Int>

    @Operation
    fun get(@Param(name = KEY) key: Int): Int? = cache[key]

    @Operation
    fun containsKey(@Param(name = KEY) key: Int): Boolean = key in cache

    @Operation
    fun put(@Param(name = KEY) key: Int, @Param(name = VALUE) value: Int): Int? =
        cache.put(key, value)

    @Operation
    fun remove(@Param(name = KEY) key: Int): Int? = cache.remove(key)

    @Operation
    fun getOrPut(@Param(name = KEY) key: Int, @Param(name = VALUE) value: Int): Int =
        cache.getOrPut(key) { value }

    @Test
    fun modelChecking() {
        val settings = LincheckSettings().apply {
            scenarioGeneration {
                randomScenarios = 50
                invocationsPerScenario = 1_000
            }

            modelChecking()
        }

        Lincheck.runConcurrentTest(settings, this::class)
    }

    @Test
    fun stress() {
        val settings = LincheckSettings().apply {
            scenarioGeneration {
                randomScenarios = 50
                invocationsPerScenario = 5_000
            }
        }

        Lincheck.runConcurrentTest(settings, this::class)
    }
}

class FifoLinearizabilityTest : LinearizabilityTest() {

    override val cache: MemoryCache<Int, Int> = FifoMemoryCache(CAPACITY)
}

class LifoLinearizabilityTest : LinearizabilityTest() {

    override val cache: MemoryCache<Int, Int> = LifoMemoryCache(CAPACITY)
}

class LruLinearizabilityTest : LinearizabilityTest() {

    override val cache: MemoryCache<Int, Int> = LruMemoryCache(CAPACITY)
}

class MruLinearizabilityTest : LinearizabilityTest() {

    override val cache: MemoryCache<Int, Int> = MruMemoryCache(CAPACITY)
}

class LfuLinearizabilityTest : LinearizabilityTest() {

    override val cache: MemoryCache<Int, Int> = LfuMemoryCache(CAPACITY)
}

class SieveLinearizabilityTest : LinearizabilityTest() {

    override val cache: MemoryCache<Int, Int> = SieveMemoryCache(CAPACITY)
}

class ExpiringLinearizabilityTest : LinearizabilityTest() {

    override val cache: MemoryCache<Int, Int> = ExpiringMemoryCache()
}
