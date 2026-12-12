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

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.time.Duration
import kotlin.time.Duration.Companion.minutes
import kotlin.time.Duration.Companion.seconds
import kotlin.time.TestTimeSource
import kotlin.time.TimeSource

class FifoMemoryCacheTest : BoundedMemoryCacheContractTest() {

    override fun newBoundedCache(
        capacity: Long,
        weightOf: (key: String, value: Int) -> Int,
        timeToLive: Duration,
        timeToIdle: Duration,
        timeSource: TimeSource,
        onRelease: ((key: String, value: Int, cause: ReleaseCause) -> Unit)?,
    ): BoundedMemoryCache<String, Int> = FifoMemoryCache(
        capacity = capacity,
        weightOf = weightOf,
        timeToLive = timeToLive,
        timeToIdle = timeToIdle,
        timeSource = timeSource,
        onRelease = onRelease,
    )

    @Test
    fun evictsTheEntryThatArrivedTheLongestAgo() {
        val cache = newBoundedCache(capacity = 3)
        cache["a"] = 1
        cache["b"] = 2
        cache["c"] = 3
        val _ = cache["a"]
        cache["d"] = 4

        assertEquals(setOf("b", "c", "d"), cache.toMap().keys)
    }

    @Test
    fun writeLeavesAnEntryInItsPlace() {
        val cache = newBoundedCache(capacity = 3)
        cache["a"] = 1
        cache["b"] = 2
        cache["c"] = 3
        cache["a"] = 10
        cache["d"] = 4

        assertEquals(setOf("b", "c", "d"), cache.toMap().keys)
    }

    @Test
    fun writeOfAnExpiredKeyArrivesAgain() {
        val time = TestTimeSource()
        val cache = newBoundedCache(capacity = 2, timeToLive = 1.minutes, timeSource = time)
        cache["a"] = 1
        time += 30.seconds
        cache["b"] = 2
        time += 30.seconds
        cache["a"] = 3
        cache["c"] = 4

        assertEquals(mapOf("a" to 3, "c" to 4), cache.toMap())
    }
}
