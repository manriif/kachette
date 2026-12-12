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

import koncurrent.ConcurrentHashMap
import koncurrent.ConcurrentLinkedQueue
import koncurrent.CountDownLatch
import koncurrent.InterruptedException
import koncurrent.sleep
import koncurrent.thread
import kotlin.concurrent.atomics.AtomicBoolean
import kotlin.concurrent.atomics.AtomicInt
import kotlin.concurrent.atomics.AtomicLong
import kotlin.concurrent.atomics.AtomicReference
import kotlin.concurrent.atomics.incrementAndFetch
import kotlin.random.Random
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlin.time.Duration
import kotlin.time.Duration.Companion.milliseconds
import kotlin.time.Duration.Companion.minutes
import kotlin.time.Duration.Companion.nanoseconds
import kotlin.time.Duration.Companion.seconds
import kotlin.time.TimeMark
import kotlin.time.TimeSource

private const val THREAD_COUNT = 8
private const val KEY_COUNT = 2_000
private const val ROUND_COUNT = 20_000

// How many entries each thread renews, which is more than a ring of a log holds
private const val RENEWALS = 1_000

// A capacity small enough for every write to reach the policy at once, and one from which a
// write that meets a busy policy waits in the log
private const val SMALL_CAPACITY = 64L
private const val LARGE_CAPACITY = 4_096L

// Long enough for a thread to finish what it does unless it waits
private val Pause = 50.milliseconds

/**
 * Stress tests of a cache on real threads, run on each built-in cache by a subclass.
 */
abstract class MemoryCacheStressTest {

    /**
     * Creates the cache under test. A cache without capacity ignores [capacity] and [weightOf].
     */
    protected abstract fun newCache(
        capacity: Long,
        weightOf: (key: Int, value: Int) -> Int = { _, _ -> 1 },
        timeToLive: Duration = Duration.INFINITE,
        timeToIdle: Duration = Duration.INFINITE,
        timeSource: TimeSource = TimeSource.Monotonic,
        onRelease: ((key: Int, value: Int, cause: ReleaseCause) -> Unit)? = null,
    ): MemoryCache<Int, Int>

    @Test
    fun getOrPutComputesEachKeyOnceAcrossThreads() {
        val cache = newCache(capacity = Long.MAX_VALUE)
        val computations = AtomicInt(0)

        runConcurrently(THREAD_COUNT) {
            repeat(KEY_COUNT) { key ->
                val value = cache.getOrPut(key) {
                    val _ = computations.incrementAndFetch()
                    -key
                }

                assertEquals(-key, value)
            }
        }

        assertEquals(KEY_COUNT, computations.load())
        assertEquals(KEY_COUNT, cache.size)
    }

    @Test
    fun everyValueIsReportedOnceAcrossThreads() {
        checkEveryValueIsReportedOnce(SMALL_CAPACITY)
    }

    @Test
    fun everyValueIsReportedOnceWhileWritesWaitInTheLog() {
        checkEveryValueIsReportedOnce(LARGE_CAPACITY)
    }

    @Test
    fun everyValueIsReportedOnceWhileEntriesExpire() {
        checkEveryValueIsReportedOnce(SMALL_CAPACITY, 1.milliseconds, 2.milliseconds)
    }

    @Test
    fun idleEntriesLeaveOnTimeWhileThreadsReadTheOthers() {
        checkOnlyRenewedEntriesOutliveTheirTime(timeToIdle = 1.minutes) { cache, key ->
            assertEquals(key, cache[key])
        }
    }

    @Test
    fun entriesLeaveOnTimeWhileThreadsRewriteTheOthers() {
        checkOnlyRenewedEntriesOutliveTheirTime(timeToLive = 1.minutes) { cache, key ->
            cache[key] = key
        }
    }

    // After 50 seconds, threads renew half of the entries, once each and at full speed. Ten
    // seconds later, the other half must have left, and the renewed half must stay.
    //
    // A thread renews more entries than a ring of a log holds, so that a cache which followed
    // the renewals through such a log would lose some.
    private fun checkOnlyRenewedEntriesOutliveTheirTime(
        timeToLive: Duration = Duration.INFINITE,
        timeToIdle: Duration = Duration.INFINITE,
        renew: (cache: MemoryCache<Int, Int>, key: Int) -> Unit,
    ) {
        val clock = SharedClock()
        val renewed = THREAD_COUNT * RENEWALS

        val cache = newCache(
            capacity = Long.MAX_VALUE,
            timeToLive = timeToLive,
            timeToIdle = timeToIdle,
            timeSource = clock,
        )

        repeat(2 * renewed) { cache[it] = it }
        clock.advance(50.seconds)

        runConcurrently(THREAD_COUNT) { thread ->
            for (key in thread until renewed step THREAD_COUNT) {
                renew(cache, key)
            }
        }

        clock.advance(10.seconds)

        assertEquals(50.seconds, cache.removeExpired())
        assertEquals(renewed, cache.size)
        assertEquals((0 until renewed).toSet(), cache.toMap().keys)
    }

    @Test
    fun readsSeeOnlyTheValuesOfTheirKey() {
        val cache = newCache(capacity = 64)

        runConcurrently(THREAD_COUNT) { thread ->
            val random = Random(thread)

            repeat(ROUND_COUNT) { round ->
                val key = random.nextInt(128)

                if (thread % 2 == 0) {
                    cache[key] = key * ROUND_COUNT + round
                } else {
                    val value = cache[key]

                    if (value != null) {
                        assertEquals(key, value / ROUND_COUNT)
                    }
                }
            }
        }
    }

    @Test
    fun updatesOfAKeyWaitForItsComputation() {
        val notifications = ConcurrentLinkedQueue<Triple<Int, Int, ReleaseCause>>()

        val cache = newCache(capacity = Long.MAX_VALUE) { key, value, cause ->
            val _ = notifications.offer(Triple(key, value, cause))
        }

        val computing = CountDownLatch(1)
        val release = CountDownLatch(1)
        val written = AtomicBoolean(false)

        val computation = startThread {
            val value = cache.getOrPut(1) {
                computing.countDown()
                release.await()
                10
            }

            assertEquals(10, value)
        }

        computing.await()

        assertNull(cache[1])

        val writer = startThread {
            cache[1] = 20
            written.store(true)
        }

        sleep(Pause)

        assertFalse(written.load())

        release.countDown()

        assertNull(computation())
        assertNull(writer())
        assertEquals(20, cache[1])
        assertEquals(listOf(Triple(1, 10, ReleaseCause.Replaced)), notifications.toList())
    }

    @Test
    fun threadsWaitingForAComputationGetItsValue() {
        val cache = newCache(capacity = Long.MAX_VALUE)
        val computations = AtomicInt(0)
        val computing = CountDownLatch(1)
        val release = CountDownLatch(1)

        val computation = startThread {
            val value = cache.getOrPut(1) {
                val _ = computations.incrementAndFetch()
                computing.countDown()
                release.await()
                10
            }

            assertEquals(10, value)
        }

        computing.await()

        val waiters = List(4) {
            startThread {
                val value = cache.getOrPut(1) {
                    val _ = computations.incrementAndFetch()
                    20
                }

                assertEquals(10, value)
            }
        }

        sleep(Pause)
        release.countDown()

        assertNull(computation())
        waiters.forEach { assertNull(it()) }
        assertEquals(1, computations.load())
    }

    @Test
    fun valueComputedWhileTheCacheClosesIsNotKept() {
        val notifications = ConcurrentLinkedQueue<Triple<Int, Int, ReleaseCause>>()

        val cache = newCache(capacity = Long.MAX_VALUE) { key, value, cause ->
            val _ = notifications.offer(Triple(key, value, cause))
        }

        val computing = CountDownLatch(1)
        val release = CountDownLatch(1)

        val computation = startThread {
            val value = cache.getOrPut(1) {
                computing.countDown()
                release.await()
                10
            }

            assertEquals(10, value)
        }

        computing.await()

        val waiter = startThread {
            assertFailsWith<IllegalStateException> { cache.getOrPut(1) { 20 } }
        }

        sleep(Pause)
        cache.close()

        // The close ends the wait, though the computation still runs
        assertNull(waiter())

        release.countDown()

        assertNull(computation())
        assertNull(cache[1])
        assertEquals(listOf(Triple(1, 10, ReleaseCause.Removed)), notifications.toList())
    }

    @Test
    fun interruptEndsTheWaitForAComputation() {
        val cache = newCache(capacity = Long.MAX_VALUE)
        val computing = CountDownLatch(1)
        val release = CountDownLatch(1)

        val computation = startThread {
            val value = cache.getOrPut(1) {
                computing.countDown()
                release.await()
                10
            }

            assertEquals(10, value)
        }

        computing.await()

        val failure = AtomicReference<Throwable?>(null)

        val writer = thread {
            try {
                cache[1] = 20
            } catch (throwable: Throwable) {
                failure.store(throwable)
            }
        }

        sleep(Pause)
        writer.interrupt()
        writer.join()

        assertIs<InterruptedException>(failure.load())

        release.countDown()

        assertNull(computation())
        assertEquals(10, cache[1])
    }

    private fun checkEveryValueIsReportedOnce(
        capacity: Long,
        timeToLive: Duration = Duration.INFINITE,
        timeToIdle: Duration = Duration.INFINITE,
    ) {
        val reported = ConcurrentHashMap<Int, ReleaseCause>()
        val duplicates = AtomicInt(0)
        val produced = AtomicInt(0)

        val cache = newCache(
            capacity = capacity,
            timeToLive = timeToLive,
            timeToIdle = timeToIdle,
        ) { _, value, cause ->
            if (reported.putIfAbsent(value, cause) != null) {
                val _ = duplicates.incrementAndFetch()
            }
        }

        runConcurrently(THREAD_COUNT) { thread ->
            val random = Random(thread)

            repeat(ROUND_COUNT) {
                val key = random.nextInt(4 * capacity.toInt())

                when (random.nextInt(5)) {
                    0, 1 -> cache[key] = produced.incrementAndFetch()
                    2 -> cache.remove(key)
                    3 -> cache.removeExpired()
                    else -> {
                        val _ = cache.getOrPut(key) { produced.incrementAndFetch() }
                    }
                }
            }
        }

        cache.close()

        assertEquals(0, duplicates.load())
        assertEquals((1..produced.load()).toSet(), reported.keys.toSet())
    }
}

/**
 * The stress tests of the caches that evict to stay within a capacity.
 */
abstract class BoundedMemoryCacheStressTest : MemoryCacheStressTest() {

    private fun weightOf(cache: MemoryCache<Int, Int>): Long =
        (cache as BoundedMemoryCache<*, *>).weight

    @Test
    fun policyCatchesUpWithTheMapOnceTheThreadsAreDone() {
        checkPolicyCatchesUpWithTheMap(SMALL_CAPACITY)
    }

    @Test
    fun policyCatchesUpWithTheWritesThatWaitedInTheLog() {
        checkPolicyCatchesUpWithTheMap(LARGE_CAPACITY)
    }

    private fun checkPolicyCatchesUpWithTheMap(capacity: Long) {
        val cache = newCache(capacity)

        runConcurrently(THREAD_COUNT) { thread ->
            val random = Random(thread)

            repeat(ROUND_COUNT) {
                val key = random.nextInt(8 * capacity.toInt())

                when (random.nextInt(4)) {
                    0 -> cache[key] = key
                    1 -> cache.remove(key)
                    2 -> {
                        val _ = cache[key]
                    }
                    else -> {
                        val _ = cache.getOrPut(key) { key }
                    }
                }
            }
        }

        val entries = cache.toMap()

        assertTrue(entries.size <= capacity, "The cache holds ${entries.size} entries")
        assertEquals(entries.size, cache.size)
        assertEquals(entries.size.toLong(), weightOf(cache))
    }

    @Test
    fun weightStaysWithinTheCapacityAcrossThreads() {
        checkWeightStaysWithinTheCapacity(capacity = 1_000, keyCount = 512)
    }

    @Test
    fun weightStaysWithinTheCapacityWhileWritesWaitInTheLog() {
        // No value is too heavy to wait against this capacity
        checkWeightStaysWithinTheCapacity(capacity = 100 * LARGE_CAPACITY, keyCount = 32_768)
    }

    private fun checkWeightStaysWithinTheCapacity(capacity: Long, keyCount: Int) {
        val cache = newCache(capacity, weightOf = { _, value -> value })
        val done = AtomicBoolean(false)

        val reader = startThread {
            while (!done.load()) {
                val weight = weightOf(cache)

                assertTrue(weight in 0..capacity, "The weight is $weight")
            }
        }

        runConcurrently(THREAD_COUNT) { thread ->
            val random = Random(thread)

            repeat(ROUND_COUNT) {
                cache[random.nextInt(keyCount)] = random.nextInt(100)
            }
        }

        done.store(true)

        assertNull(reader())
        assertEquals(cache.toMap().values.sum().toLong(), weightOf(cache))
    }
}

///////////////////////////////////////////////////////////////////////////
// Time
///////////////////////////////////////////////////////////////////////////

/**
 * A time that a test moves forward, and that any thread may read.
 */
private class SharedClock : TimeSource {

    private val nanoseconds = AtomicLong(0)

    fun advance(duration: Duration) {
        val _ = nanoseconds.addAndFetch(duration.inWholeNanoseconds)
    }

    override fun markNow(): TimeMark {
        val start = nanoseconds.load()

        return object : TimeMark {

            override fun elapsedNow(): Duration = (nanoseconds.load() - start).nanoseconds
        }
    }
}

///////////////////////////////////////////////////////////////////////////
// Caches
///////////////////////////////////////////////////////////////////////////

@Suppress("unused")
class FifoMemoryCacheStressTest : BoundedMemoryCacheStressTest() {

    override fun newCache(
        capacity: Long,
        weightOf: (key: Int, value: Int) -> Int,
        timeToLive: Duration,
        timeToIdle: Duration,
        timeSource: TimeSource,
        onRelease: ((key: Int, value: Int, cause: ReleaseCause) -> Unit)?,
    ): MemoryCache<Int, Int> = FifoMemoryCache(
        capacity = capacity,
        weightOf = weightOf,
        timeToLive = timeToLive,
        timeToIdle = timeToIdle,
        timeSource = timeSource,
        onRelease = onRelease,
    )
}

@Suppress("unused")
class LifoMemoryCacheStressTest : BoundedMemoryCacheStressTest() {

    override fun newCache(
        capacity: Long,
        weightOf: (key: Int, value: Int) -> Int,
        timeToLive: Duration,
        timeToIdle: Duration,
        timeSource: TimeSource,
        onRelease: ((key: Int, value: Int, cause: ReleaseCause) -> Unit)?,
    ): MemoryCache<Int, Int> = LifoMemoryCache(
        capacity = capacity,
        weightOf = weightOf,
        timeToLive = timeToLive,
        timeToIdle = timeToIdle,
        timeSource = timeSource,
        onRelease = onRelease,
    )
}

@Suppress("unused")
class LruMemoryCacheStressTest : BoundedMemoryCacheStressTest() {

    override fun newCache(
        capacity: Long,
        weightOf: (key: Int, value: Int) -> Int,
        timeToLive: Duration,
        timeToIdle: Duration,
        timeSource: TimeSource,
        onRelease: ((key: Int, value: Int, cause: ReleaseCause) -> Unit)?,
    ): MemoryCache<Int, Int> = LruMemoryCache(
        capacity = capacity,
        weightOf = weightOf,
        timeToLive = timeToLive,
        timeToIdle = timeToIdle,
        timeSource = timeSource,
        onRelease = onRelease,
    )
}

@Suppress("unused")
class MruMemoryCacheStressTest : BoundedMemoryCacheStressTest() {

    override fun newCache(
        capacity: Long,
        weightOf: (key: Int, value: Int) -> Int,
        timeToLive: Duration,
        timeToIdle: Duration,
        timeSource: TimeSource,
        onRelease: ((key: Int, value: Int, cause: ReleaseCause) -> Unit)?,
    ): MemoryCache<Int, Int> = MruMemoryCache(
        capacity = capacity,
        weightOf = weightOf,
        timeToLive = timeToLive,
        timeToIdle = timeToIdle,
        timeSource = timeSource,
        onRelease = onRelease,
    )
}

@Suppress("unused")
class LfuMemoryCacheStressTest : BoundedMemoryCacheStressTest() {

    override fun newCache(
        capacity: Long,
        weightOf: (key: Int, value: Int) -> Int,
        timeToLive: Duration,
        timeToIdle: Duration,
        timeSource: TimeSource,
        onRelease: ((key: Int, value: Int, cause: ReleaseCause) -> Unit)?,
    ): MemoryCache<Int, Int> = LfuMemoryCache(
        capacity = capacity,
        weightOf = weightOf,
        timeToLive = timeToLive,
        timeToIdle = timeToIdle,
        timeSource = timeSource,
        onRelease = onRelease,
    )
}

@Suppress("unused")
class SieveMemoryCacheStressTest : BoundedMemoryCacheStressTest() {

    override fun newCache(
        capacity: Long,
        weightOf: (key: Int, value: Int) -> Int,
        timeToLive: Duration,
        timeToIdle: Duration,
        timeSource: TimeSource,
        onRelease: ((key: Int, value: Int, cause: ReleaseCause) -> Unit)?,
    ): MemoryCache<Int, Int> = SieveMemoryCache(
        capacity = capacity,
        weightOf = weightOf,
        timeToLive = timeToLive,
        timeToIdle = timeToIdle,
        timeSource = timeSource,
        onRelease = onRelease,
    )
}

@Suppress("unused")
class ExpiringMemoryCacheStressTest : MemoryCacheStressTest() {

    override fun newCache(
        capacity: Long,
        weightOf: (key: Int, value: Int) -> Int,
        timeToLive: Duration,
        timeToIdle: Duration,
        timeSource: TimeSource,
        onRelease: ((key: Int, value: Int, cause: ReleaseCause) -> Unit)?,
    ): MemoryCache<Int, Int> = ExpiringMemoryCache(
        timeToLive = timeToLive,
        timeToIdle = timeToIdle,
        timeSource = timeSource,
        onRelease = onRelease,
    )
}
