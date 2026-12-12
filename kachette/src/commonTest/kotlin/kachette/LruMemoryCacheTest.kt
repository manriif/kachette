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

class LruMemoryCacheTest : BoundedMemoryCacheContractTest() {

    override fun newBoundedCache(
        capacity: Long,
        weightOf: (key: String, value: Int) -> Int,
        timeToLive: Duration,
        timeToIdle: Duration,
        timeSource: TimeSource,
        onRelease: ((key: String, value: Int, cause: ReleaseCause) -> Unit)?,
    ): BoundedMemoryCache<String, Int> = LruMemoryCache(
        capacity = capacity,
        weightOf = weightOf,
        timeToLive = timeToLive,
        timeToIdle = timeToIdle,
        timeSource = timeSource,
        onRelease = onRelease,
    )

    @Test
    fun evictsTheEntryUsedTheLongestAgo() {
        val cache = newBoundedCache(capacity = 3)
        cache["a"] = 1
        cache["b"] = 2
        cache["c"] = 3
        val _ = cache["a"]
        cache["d"] = 4

        assertEquals(setOf("a", "c", "d"), cache.toMap().keys)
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
    fun containsKeyIsNoUse() {
        val cache = newBoundedCache(capacity = 2)
        cache["a"] = 1
        cache["b"] = 2
        val _ = "a" in cache
        cache["c"] = 3

        assertEquals(setOf("b", "c"), cache.toMap().keys)
    }
}
