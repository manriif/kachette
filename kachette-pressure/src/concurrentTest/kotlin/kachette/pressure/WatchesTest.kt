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

import kachette.ExpiringMemoryCache
import kachette.LruMemoryCache
import kachette.pressure.internal.Watches
import kachette.set
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.time.Duration.Companion.minutes
import kotlin.time.TestTimeSource

/**
 * The responses of the caches to the memory signals, which the tests send themselves.
 */
class WatchesTest {

    @Test
    fun cacheKeepsTheShareOfEachPressure() {
        val time = TestTimeSource()
        val cache = LruMemoryCache<Int, Int>(capacity = 8, timeSource = time)
        cache.backOffOnMemoryPressure()

        repeat(8) { cache[it] = it }
        Watches.report(MemoryPressure.Moderate)

        assertEquals(6, cache.weight)
        assertEquals(6, cache.limit)

        Watches.report(MemoryPressure.Critical)

        assertEquals(3, cache.weight)
        assertEquals(3, cache.limit)

        Watches.report(MemoryPressure.Background)

        assertEquals(0, cache.weight)
        assertEquals(3, cache.limit)
    }

    @Test
    fun limitGrowsBackOverTheRecovery() {
        val time = TestTimeSource()
        val cache = LruMemoryCache<Int, Int>(capacity = 8, timeSource = time)
        cache.backOffOnMemoryPressure(recovery = 2.minutes)

        repeat(8) { cache[it] = it }
        Watches.report(MemoryPressure.Critical)
        time += 1.minutes

        assertEquals(6, cache.limit)

        time += 1.minutes

        assertEquals(8, cache.limit)
    }

    @Test
    fun backgroundLeavesTheLimit() {
        val cache = LruMemoryCache<Int, Int>(capacity = 8).backOffOnMemoryPressure()

        repeat(8) { cache[it] = it }
        Watches.report(MemoryPressure.Background)

        assertEquals(0, cache.weight)
        assertEquals(8, cache.limit)
    }

    @Test
    fun cacheEvictsInItsOwnOrder() {
        val cache = LruMemoryCache<Int, Int>(capacity = 8).backOffOnMemoryPressure()

        repeat(8) { cache[it] = it }
        repeat(4) { val _ = cache[it] }
        Watches.report(MemoryPressure.Critical)

        assertEquals(setOf(0, 1, 2, 3), cache.toMap().keys)
    }

    @Test
    fun shareOfOneLeavesTheCacheAsItIs() {
        val cache = LruMemoryCache<Int, Int>(capacity = 8).backOffOnMemoryPressure(moderate = 1.0)

        repeat(8) { cache[it] = it }
        Watches.report(MemoryPressure.Moderate)

        assertEquals(8, cache.size)
        assertEquals(8, cache.limit)
    }

    @Test
    fun clearRespondsFromCriticalByDefault() {
        val cache = ExpiringMemoryCache<Int, Int>().clearOnMemoryPressure()
        cache[1] = 1
        Watches.report(MemoryPressure.Moderate)

        assertEquals(1, cache.size)

        Watches.report(MemoryPressure.Critical)

        assertEquals(0, cache.size)
    }

    @Test
    fun clearRespondsFromItsPressureOn() {
        val cache = ExpiringMemoryCache<Int, Int>().clearOnMemoryPressure(MemoryPressure.Background)
        cache[1] = 1
        Watches.report(MemoryPressure.Critical)

        assertEquals(1, cache.size)

        Watches.report(MemoryPressure.Background)

        assertEquals(0, cache.size)
    }

    @Test
    fun failingListenerLeavesTheOtherCachesToRespond() {
        val failing = LruMemoryCache<Int, Int>(capacity = 2) { _, _, _ ->
            throw IllegalStateException()
        }

        val other = LruMemoryCache<Int, Int>(capacity = 2)

        failing.backOffOnMemoryPressure()
        other.backOffOnMemoryPressure()
        failing[1] = 1
        other[1] = 1
        Watches.report(MemoryPressure.Background)

        assertEquals(0, failing.size)
        assertEquals(0, other.size)
    }
}
