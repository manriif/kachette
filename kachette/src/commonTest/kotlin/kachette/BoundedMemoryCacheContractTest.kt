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

import kotlin.random.Random
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlin.time.Duration
import kotlin.time.Duration.Companion.minutes
import kotlin.time.Duration.Companion.seconds
import kotlin.time.TestTimeSource
import kotlin.time.TimeSource

/**
 * The contract of the caches that evict to stay within a capacity, run on each of them by a
 * subclass.
 */
abstract class BoundedMemoryCacheContractTest : MemoryCacheContractTest() {

    /**
     * Creates the cache under test.
     */
    protected abstract fun newBoundedCache(
        capacity: Long,
        weightOf: (key: String, value: Int) -> Int = { _, _ -> 1 },
        timeToLive: Duration = Duration.INFINITE,
        timeToIdle: Duration = Duration.INFINITE,
        timeSource: TimeSource = TimeSource.Monotonic,
        onRelease: ((key: String, value: Int, cause: ReleaseCause) -> Unit)? = null,
    ): BoundedMemoryCache<String, Int>

    override fun newCache(
        timeToLive: Duration,
        timeToIdle: Duration,
        timeSource: TimeSource,
        onRelease: ((key: String, value: Int, cause: ReleaseCause) -> Unit)?,
    ): MemoryCache<String, Int> = newBoundedCache(
        capacity = 1_000,
        timeToLive = timeToLive,
        timeToIdle = timeToIdle,
        timeSource = timeSource,
        onRelease = onRelease,
    )

    @Test
    fun capacityIsTheNumberOfEntriesByDefault() {
        val recorder = Recorder()
        val cache = newBoundedCache(capacity = 3, onRelease = recorder.listener)

        repeat(10) { cache["$it"] = it }

        assertEquals(3, cache.capacity)
        assertEquals(3, cache.size)
        assertEquals(3, cache.weight)
        assertEquals(7, recorder.notifications.size)
        assertTrue(recorder.notifications.all { it.cause == ReleaseCause.Evicted })
    }

    @Test
    fun weightNeverExceedsTheCapacity() {
        val random = Random(42)
        val cache = newBoundedCache(capacity = 100, weightOf = { _, value -> value })

        repeat(10_000) {
            cache["${random.nextInt(50)}"] = random.nextInt(40)

            if (random.nextInt(10) == 0) {
                cache.remove("${random.nextInt(50)}")
            }

            val weight = cache.weight

            assertTrue(weight <= 100, "The weight is $weight")
            assertEquals(cache.toMap().values.sum().toLong(), weight)
        }
    }

    @Test
    fun writtenEntryIsNeverItsOwnVictim() {
        val cache = newBoundedCache(capacity = 1)
        cache["a"] = 1
        cache["b"] = 2

        assertEquals(mapOf("b" to 2), cache.toMap())

        cache["b"] = 3

        assertEquals(mapOf("b" to 3), cache.toMap())
    }

    @Test
    fun growingAnEntryEvictsAnother() {
        val recorder = Recorder()

        val cache = newBoundedCache(
            capacity = 10,
            weightOf = { _, value -> value },
            onRelease = recorder.listener,
        )

        cache["a"] = 4
        cache["b"] = 4
        cache["a"] = 8

        assertEquals(mapOf("a" to 8), cache.toMap())
        assertEquals(8, cache.weight)

        assertEquals(
            listOf(
                Notification("a", 4, ReleaseCause.Replaced),
                Notification("b", 4, ReleaseCause.Evicted),
            ),
            recorder.notifications,
        )
    }

    @Test
    fun valueHeavierThanTheCapacityIsEvictedAlone() {
        val recorder = Recorder()

        val cache = newBoundedCache(
            capacity = 10,
            weightOf = { _, value -> value },
            onRelease = recorder.listener,
        )

        cache["a"] = 5

        assertNull(cache.put("b", 11))
        assertEquals(11, cache.getOrPut("c") { 11 })
        assertEquals(mapOf("a" to 5), cache.toMap())

        assertEquals(
            listOf(
                Notification("b", 11, ReleaseCause.Evicted),
                Notification("c", 11, ReleaseCause.Evicted),
            ),
            recorder.notifications,
        )
    }

    @Test
    fun replacingWithAValueHeavierThanTheCapacityRemovesTheKey() {
        val recorder = Recorder()

        val cache = newBoundedCache(
            capacity = 10,
            weightOf = { _, value -> value },
            onRelease = recorder.listener,
        )

        cache["a"] = 5

        assertEquals(5, cache.put("a", 11))
        assertNull(cache["a"])
        assertEquals(0, cache.weight)

        assertEquals(
            listOf(
                Notification("a", 5, ReleaseCause.Replaced),
                Notification("a", 11, ReleaseCause.Evicted),
            ),
            recorder.notifications,
        )
    }

    @Test
    fun zeroCapacityKeepsOnlyEntriesWithoutWeight() {
        val cache = newBoundedCache(capacity = 0, weightOf = { _, value -> value })
        cache["a"] = 1
        cache["b"] = 0

        assertEquals(mapOf("b" to 0), cache.toMap())
    }

    @Test
    fun negativeWeightIsRejected() {
        val cache = newBoundedCache(capacity = 10, weightOf = { _, value -> value })
        cache["a"] = 1

        assertFailsWith<IllegalArgumentException> { cache["a"] = -1 }
        assertFailsWith<IllegalArgumentException> { cache.getOrPut("b") { -1 } }
        assertEquals(mapOf("a" to 1), cache.toMap())
        assertEquals(1, cache.getOrPut("b") { 1 })
    }

    @Test
    fun negativeCapacityIsRejected() {
        assertFailsWith<IllegalArgumentException> { newBoundedCache(capacity = -1) }
    }

    @Test
    fun backOffKeepsAShareOfWhatTheCacheHolds() {
        val recorder = Recorder()

        val cache = newBoundedCache(
            capacity = 10,
            weightOf = { _, value -> value },
            onRelease = recorder.listener,
        )

        cache["a"] = 3
        cache["b"] = 3
        cache["c"] = 3
        cache.backOff(0.5)

        assertEquals(3, cache.weight)
        assertEquals(10, cache.limit)
        assertEquals(2, recorder.notifications.size)
        assertTrue(recorder.notifications.all { it.cause == ReleaseCause.Evicted })

        cache["d"] = 3
        cache["e"] = 3

        assertEquals(9, cache.weight)
    }

    @Test
    fun backOffToNothingLeavesNoWeight() {
        val cache = newBoundedCache(capacity = 10, weightOf = { _, value -> value })
        cache["a"] = 3
        cache["b"] = 0
        cache["c"] = 4
        cache.backOff(0.0)

        assertEquals(0, cache.weight)
        assertTrue(cache.toMap().values.all { it == 0 })
    }

    @Test
    fun backOffThatKeepsEverythingChangesNothing() {
        val cache = newBoundedCache(capacity = 10)
        cache["a"] = 1
        cache["b"] = 2
        cache.backOff(share = 1.0, recovery = 1.minutes)

        assertEquals(mapOf("a" to 1, "b" to 2), cache.toMap())
        assertEquals(10, cache.limit)
    }

    @Test
    fun backOffRemovesTheExpiredEntriesFirst() {
        val time = TestTimeSource()
        val recorder = Recorder()

        val cache = newBoundedCache(
            capacity = 10,
            weightOf = { _, value -> value },
            timeToLive = 1.minutes,
            timeSource = time,
            onRelease = recorder.listener,
        )

        cache["a"] = 3
        time += 30.seconds
        cache["b"] = 1
        cache["c"] = 1
        time += 30.seconds
        cache.backOff(0.5)

        assertEquals(1, cache.weight)
        assertEquals(2, recorder.notifications.size)
        assertEquals(Notification("a", 3, ReleaseCause.Expired), recorder.notifications[0])
        assertEquals(ReleaseCause.Evicted, recorder.notifications[1].cause)
    }

    @Test
    fun backOffCutsTheLimitWhichGrowsBackWithTime() {
        val time = TestTimeSource()
        val cache = newBoundedCache(capacity = 100, timeSource = time)

        repeat(100) { cache["first$it"] = it }
        cache.backOff(share = 0.5, recovery = 1.minutes)

        assertEquals(50, cache.limit)
        assertEquals(50, cache.weight)

        repeat(100) { cache["second$it"] = it }

        assertEquals(50, cache.weight)

        time += 30.seconds

        assertEquals(75, cache.limit)

        repeat(100) { cache["third$it"] = it }

        assertEquals(75, cache.weight)

        time += 30.seconds

        assertEquals(100, cache.limit)

        repeat(100) { cache["fourth$it"] = it }

        assertEquals(100, cache.weight)
    }

    @Test
    fun backOffAgainCutsTheLimitFromWhereItStands() {
        val time = TestTimeSource()
        val cache = newBoundedCache(capacity = 100, timeSource = time)
        cache.backOff(share = 0.5, recovery = 1.minutes)
        time += 30.seconds
        cache.backOff(share = 0.5, recovery = 1.minutes)

        assertEquals(37, cache.limit)
    }

    @Test
    fun valueHeavierThanTheLimitIsEvictedAlone() {
        val recorder = Recorder()

        val cache = newBoundedCache(
            capacity = 10,
            weightOf = { _, value -> value },
            timeSource = TestTimeSource(),
            onRelease = recorder.listener,
        )

        cache.backOff(share = 0.5, recovery = 1.minutes)
        cache["a"] = 2
        cache["b"] = 8

        assertEquals(mapOf("a" to 2), cache.toMap())
        assertEquals(listOf(Notification("b", 8, ReleaseCause.Evicted)), recorder.notifications)
    }

    @Test
    fun backOffRejectsAShareOutOfRangeAndANegativeRecovery() {
        val cache = newBoundedCache(capacity = 10)

        assertFailsWith<IllegalArgumentException> { cache.backOff(-0.1) }
        assertFailsWith<IllegalArgumentException> { cache.backOff(1.1) }
        assertFailsWith<IllegalArgumentException> { cache.backOff(0.5, (-1).seconds) }
    }

    @Test
    fun weightLeavesOutTheExpiredEntries() {
        val time = TestTimeSource()

        val cache = newBoundedCache(
            capacity = 10,
            weightOf = { _, value -> value },
            timeToLive = 1.minutes,
            timeSource = time,
        )

        cache["a"] = 2
        time += 30.seconds
        cache["b"] = 3
        time += 30.seconds

        assertEquals(3, cache.weight)
        assertEquals(1, cache.size)
    }

    @Test
    fun expiredEntriesLeaveBeforeAnyEviction() {
        val time = TestTimeSource()
        val recorder = Recorder()

        val cache = newBoundedCache(
            capacity = 2,
            timeToLive = 1.minutes,
            timeSource = time,
            onRelease = recorder.listener,
        )

        cache["a"] = 1
        time += 1.minutes
        cache["b"] = 2
        cache["c"] = 3

        assertEquals(mapOf("b" to 2, "c" to 3), cache.toMap())
        assertEquals(listOf(Notification("a", 1, ReleaseCause.Expired)), recorder.notifications)
    }
}
