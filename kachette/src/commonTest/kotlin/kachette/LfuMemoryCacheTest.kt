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
import kotlin.time.TimeSource

// Enough entries for the buckets of their frequencies to outgrow their first array several times
private const val ENTRY_COUNT = 100

class LfuMemoryCacheTest : BoundedMemoryCacheContractTest() {

    override fun newBoundedCache(
        capacity: Long,
        weightOf: (key: String, value: Int) -> Int,
        timeToLive: Duration,
        timeToIdle: Duration,
        timeSource: TimeSource,
        onRelease: ((key: String, value: Int, cause: ReleaseCause) -> Unit)?,
    ): BoundedMemoryCache<String, Int> = LfuMemoryCache(
        capacity = capacity,
        weightOf = weightOf,
        timeToLive = timeToLive,
        timeToIdle = timeToIdle,
        timeSource = timeSource,
        onRelease = onRelease,
    )

    @Test
    fun evictsTheEntryUsedTheFewestTimes() {
        val cache = newBoundedCache(capacity = 3)
        cache["a"] = 1
        cache["b"] = 2
        cache["c"] = 3
        val _ = cache["a"]
        val _ = cache["a"]
        val _ = cache["b"]
        cache["d"] = 4

        assertEquals(setOf("a", "b", "d"), cache.toMap().keys)
    }

    @Test
    fun evictsTheEntryUsedTheLongestAgoAmongTheLeastUsed() {
        val cache = newBoundedCache(capacity = 3)
        cache["a"] = 1
        cache["b"] = 2
        cache["c"] = 3
        val _ = cache["c"]
        val _ = cache["b"]
        val _ = cache["a"]
        cache["d"] = 4

        assertEquals(setOf("a", "b", "d"), cache.toMap().keys)
    }

    @Test
    fun writesAndComputationsAreUses() {
        val cache = newBoundedCache(capacity = 3)
        cache["a"] = 1
        cache["b"] = 2
        cache["c"] = 3
        cache["a"] = 10
        val _ = cache.getOrPut("b") { 20 }
        cache["d"] = 4

        assertEquals(setOf("a", "b", "d"), cache.toMap().keys)
    }

    @Test
    fun removedEntriesLeaveTheirFrequency() {
        val cache = newBoundedCache(capacity = 2)
        cache["a"] = 1
        val _ = cache["a"]
        cache.remove("a")
        cache["a"] = 1
        cache["b"] = 2
        cache["c"] = 3

        assertEquals(setOf("b", "c"), cache.toMap().keys)
    }

    @Test
    fun evictsTheLeastUsedEntryWhenEachEntryHasItsOwnFrequency() {
        val cache = newBoundedCache(capacity = ENTRY_COUNT.toLong())

        for (number in 1..ENTRY_COUNT) {
            cache["$number"] = number

            repeat(number) {
                val _ = cache["$number"]
            }
        }

        // Each new entry is then used more than all the others, so the next one spares it
        for (number in ENTRY_COUNT + 1..ENTRY_COUNT + ENTRY_COUNT / 2) {
            cache["$number"] = number

            repeat(2 * ENTRY_COUNT) {
                val _ = cache["$number"]
            }
        }

        val kept = (ENTRY_COUNT / 2 + 1..ENTRY_COUNT + ENTRY_COUNT / 2).map { "$it" }.toSet()
        assertEquals(kept, cache.toMap().keys)
    }
}
