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
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlin.time.Duration
import kotlin.time.Duration.Companion.minutes
import kotlin.time.Duration.Companion.seconds
import kotlin.time.TestTimeSource
import kotlin.time.TimeSource

/**
 * The contract that every built-in cache follows, run on each of them by a subclass.
 */
abstract class MemoryCacheContractTest {

    /**
     * Creates the cache under test. A bounded cache gets a capacity that the tests never reach.
     */
    protected abstract fun newCache(
        timeToLive: Duration = Duration.INFINITE,
        timeToIdle: Duration = Duration.INFINITE,
        timeSource: TimeSource = TimeSource.Monotonic,
        onRelease: ((key: String, value: Int, cause: ReleaseCause) -> Unit)? = null,
    ): MemoryCache<String, Int>

    ///////////////////////////////////////////////////////////////////////////
    // Reads and writes
    ///////////////////////////////////////////////////////////////////////////

    @Test
    fun getReturnsNullForAMissingKey() {
        val cache = newCache()

        assertNull(cache["a"])
        assertFalse("a" in cache)
        assertEquals(0, cache.size)
    }

    @Test
    fun putStoresTheValue() {
        val cache = newCache()

        assertNull(cache.put("a", 1))
        assertEquals(1, cache["a"])
        assertTrue(cache.containsKey("a"))
        assertTrue("a" in cache)
        assertEquals(1, cache.size)
    }

    @Test
    fun setStoresTheValue() {
        val cache = newCache()
        cache["a"] = 1

        assertEquals(1, cache["a"])
    }

    @Test
    fun putReplacesThePreviousValue() {
        val recorder = Recorder()
        val cache = newCache(onRelease = recorder.listener)
        cache["a"] = 1

        assertEquals(1, cache.put("a", 2))
        assertEquals(2, cache["a"])
        assertEquals(1, cache.size)
        assertEquals(listOf(Notification("a", 1, ReleaseCause.Replaced)), recorder.notifications)
    }

    @Test
    fun removeReturnsTheRemovedValue() {
        val recorder = Recorder()
        val cache = newCache(onRelease = recorder.listener)
        cache["a"] = 1

        assertEquals(1, cache.remove("a"))
        assertNull(cache["a"])
        assertEquals(0, cache.size)
        assertEquals(listOf(Notification("a", 1, ReleaseCause.Removed)), recorder.notifications)
    }

    @Test
    fun removeReturnsNullForAMissingKey() {
        val recorder = Recorder()
        val cache = newCache(onRelease = recorder.listener)

        assertNull(cache.remove("a"))
        assertTrue(recorder.notifications.isEmpty())
    }

    @Test
    fun clearRemovesEveryEntry() {
        val recorder = Recorder()
        val cache = newCache(onRelease = recorder.listener)
        cache["a"] = 1
        cache["b"] = 2
        cache.clear()

        assertEquals(0, cache.size)
        assertNull(cache["a"])
        assertNull(cache["b"])

        assertEquals(
            setOf(
                Notification("a", 1, ReleaseCause.Removed),
                Notification("b", 2, ReleaseCause.Removed),
            ),
            recorder.notifications.toSet(),
        )
    }

    @Test
    fun toMapCopiesTheEntries() {
        val cache = newCache()
        cache["a"] = 1
        cache["b"] = 2

        val map = cache.toMap()
        cache["c"] = 3

        assertEquals(mapOf("a" to 1, "b" to 2), map)
    }

    ///////////////////////////////////////////////////////////////////////////
    // Computations
    ///////////////////////////////////////////////////////////////////////////

    @Test
    fun getOrPutStoresTheComputedValue() {
        val cache = newCache()

        assertEquals(1, cache.getOrPut("a") { 1 })
        assertEquals(1, cache["a"])
    }

    @Test
    fun getOrPutReturnsThePresentValueWithoutComputing() {
        val cache = newCache()
        cache["a"] = 1

        assertEquals(1, cache.getOrPut("a") { error("The value is present") })
    }

    @Test
    fun getOrPutLeavesTheKeyAbsentWhenTheComputationThrows() {
        val cache = newCache()

        assertFailsWith<UnsupportedOperationException> {
            cache.getOrPut("a") { throw UnsupportedOperationException() }
        }

        assertNull(cache["a"])
        assertEquals(1, cache.getOrPut("a") { 1 })
    }

    @Test
    fun getOrPutFailsWhenTheComputationUpdatesItsKey() {
        val cache = newCache()

        assertFailsWith<IllegalStateException> { cache.getOrPut("a") { cache.put("a", 1) ?: 2 } }
        assertFailsWith<IllegalStateException> { cache.getOrPut("a") { cache.getOrPut("a") { 1 } } }
        assertFailsWith<IllegalStateException> { cache.getOrPut("a") { cache.remove("a") ?: 2 } }
        assertNull(cache["a"])
    }

    @Test
    fun getOrPutComputationSeesTheKeyAbsentAndMayUseOtherKeys() {
        val cache = newCache()

        val value = cache.getOrPut("a") {
            assertNull(cache["a"])
            assertFalse("a" in cache)
            cache.getOrPut("b") { 2 } - 1
        }

        assertEquals(1, value)
        assertEquals(mapOf("a" to 1, "b" to 2), cache.toMap())
    }

    @Test
    fun valueComputedWhileTheCacheClearsIsNotKept() {
        val recorder = Recorder()
        val cache = newCache(onRelease = recorder.listener)
        cache["b"] = 2

        val value = cache.getOrPut("a") {
            cache.clear()
            1
        }

        assertEquals(1, value)
        assertTrue(cache.toMap().isEmpty())

        assertEquals(
            listOf(
                Notification("b", 2, ReleaseCause.Removed),
                Notification("a", 1, ReleaseCause.Removed),
            ),
            recorder.notifications,
        )

        assertEquals(3, cache.getOrPut("a") { 3 })
    }

    ///////////////////////////////////////////////////////////////////////////
    // Listener
    ///////////////////////////////////////////////////////////////////////////

    @Test
    fun listenerRunsOnceTheValueLeft() {
        lateinit var cache: MemoryCache<String, Int>
        val seen = mutableListOf<Int?>()

        cache = newCache(onRelease = { key, _, _ -> seen += cache[key] })
        cache["a"] = 1
        cache["a"] = 2
        cache.remove("a")

        assertEquals(listOf(2, null), seen)
    }

    @Test
    fun listenerMayUseTheCache() {
        lateinit var cache: MemoryCache<String, Int>

        cache = newCache(
            onRelease = { key, value, _ ->
                if (key == "a") {
                    cache["b"] = value
                }
            },
        )

        cache["a"] = 1
        cache.remove("a")

        assertEquals(mapOf("b" to 1), cache.toMap())
    }

    @Test
    fun listenerFailureIsThrownOnceEveryValueWasReported() {
        val reported = mutableListOf<String>()

        val cache = newCache(
            onRelease = { key, _, _ ->
                reported += key
                throw IllegalArgumentException(key)
            },
        )

        cache["a"] = 1
        cache["b"] = 2
        cache["c"] = 3

        val failure = assertFailsWith<IllegalArgumentException> { cache.clear() }

        assertEquals(setOf("a", "b", "c"), reported.toSet())
        assertEquals(2, failure.suppressedExceptions.size)
        assertEquals(0, cache.size)
    }

    @Test
    fun listenerFailureDuringGetOrPutLeavesTheKeyWritable() {
        val time = TestTimeSource()

        val cache = newCache(
            timeToLive = 1.minutes,
            timeSource = time,
            onRelease = { _, _, cause ->
                if (cause == ReleaseCause.Expired) {
                    throw IllegalArgumentException()
                }
            },
        )

        cache["a"] = 1
        time += 1.minutes

        assertFailsWith<IllegalArgumentException> { cache.getOrPut("b") { 2 } }
        assertEquals(2, cache["b"])

        cache["b"] = 3

        assertEquals(3, cache["b"])
    }

    @Test
    fun listenerMayWriteTheKeyThatGetOrPutAsksFor() {
        val time = TestTimeSource()
        lateinit var cache: MemoryCache<String, Int>

        cache = newCache(
            timeToLive = 1.minutes,
            timeSource = time,
            onRelease = { key, value, cause ->
                if (cause == ReleaseCause.Expired) {
                    cache[key] = value * 10
                }
            },
        )

        cache["a"] = 1
        time += 1.minutes

        // The listener hears of the expired value first, and gives the key a value again
        assertEquals(10, cache.getOrPut("a") { 2 })
        assertEquals(10, cache["a"])
    }

    ///////////////////////////////////////////////////////////////////////////
    // Closing
    ///////////////////////////////////////////////////////////////////////////

    @Test
    fun closeRemovesEveryEntry() {
        val recorder = Recorder()
        val cache = newCache(onRelease = recorder.listener)
        cache["a"] = 1
        cache.close()

        assertEquals(0, cache.size)
        assertNull(cache["a"])
        assertEquals(listOf(Notification("a", 1, ReleaseCause.Removed)), recorder.notifications)
    }

    @Test
    fun closedCacheRejectsWritesAndHoldsNothing() {
        val cache = newCache()
        cache["a"] = 1
        cache.close()

        assertFailsWith<IllegalStateException> { cache["b"] = 2 }
        assertFailsWith<IllegalStateException> { cache.getOrPut("b") { 2 } }
        assertNull(cache["a"])
        assertNull(cache.remove("a"))
        assertTrue(cache.toMap().isEmpty())
        assertEquals(Duration.INFINITE, cache.removeExpired())

        cache.clear()
        cache.close()
    }

    @Test
    fun valueComputedWhileTheCacheClosesIsNotKept() {
        val recorder = Recorder()
        val cache = newCache(onRelease = recorder.listener)

        val value = cache.getOrPut("a") {
            cache.close()
            1
        }

        assertEquals(1, value)
        assertNull(cache["a"])
        assertEquals(listOf(Notification("a", 1, ReleaseCause.Removed)), recorder.notifications)
    }

    ///////////////////////////////////////////////////////////////////////////
    // Expiry
    ///////////////////////////////////////////////////////////////////////////

    @Test
    fun entryExpiresAfterItsWrite() {
        val time = TestTimeSource()
        val recorder = Recorder()

        val cache = newCache(
            timeToLive = 1.minutes,
            timeSource = time,
            onRelease = recorder.listener,
        )

        cache["a"] = 1
        time += 59.seconds

        assertEquals(1, cache["a"])

        time += 1.seconds

        assertNull(cache["a"])
        assertFalse("a" in cache)
        assertEquals(0, cache.size)
        assertTrue(cache.toMap().isEmpty())
        assertEquals(listOf(Notification("a", 1, ReleaseCause.Expired)), recorder.notifications)
    }

    @Test
    fun writeRenewsTheTimeToLiveAndReadDoesNot() {
        val time = TestTimeSource()
        val cache = newCache(timeToLive = 1.minutes, timeSource = time)
        cache["a"] = 1
        cache["b"] = 1
        time += 30.seconds
        cache["a"] = 2
        val _ = cache["b"]
        time += 30.seconds

        assertEquals(2, cache["a"])
        assertNull(cache["b"])
    }

    @Test
    fun entryExpiresAfterItsLastAccess() {
        val time = TestTimeSource()
        val cache = newCache(timeToIdle = 1.minutes, timeSource = time)
        cache["a"] = 1
        cache["b"] = 1
        time += 30.seconds
        val _ = cache["a"]
        time += 30.seconds

        assertEquals(1, cache["a"])
        assertNull(cache["b"])

        time += 1.minutes

        assertNull(cache["a"])
    }

    @Test
    fun sizeLeavesOutAnEntryThatExpiredBehindOneReadSince() {
        val time = TestTimeSource()
        val cache = newCache(timeToIdle = 1.minutes, timeSource = time)
        cache["a"] = 1
        time += 10.seconds
        cache["b"] = 2
        time += 20.seconds
        val _ = cache["a"]
        time += 40.seconds

        assertEquals(1, cache.size)
        assertEquals(mapOf("a" to 1), cache.toMap())
    }

    @Test
    fun theFirstExpiryToComeApplies() {
        val time = TestTimeSource()

        val cache = newCache(
            timeToLive = 1.minutes,
            timeToIdle = 20.seconds,
            timeSource = time,
        )

        cache["a"] = 1
        cache["b"] = 1

        repeat(5) {
            time += 15.seconds
            val _ = cache["a"]
        }

        assertNull(cache["a"])
        assertNull(cache["b"])
    }

    @Test
    fun writeOverAnExpiredEntryReportsItExpired() {
        val time = TestTimeSource()
        val recorder = Recorder()

        val cache = newCache(
            timeToLive = 1.minutes,
            timeSource = time,
            onRelease = recorder.listener,
        )

        cache["a"] = 1
        time += 1.minutes

        assertNull(cache.put("a", 2))
        assertEquals(2, cache["a"])
        assertEquals(listOf(Notification("a", 1, ReleaseCause.Expired)), recorder.notifications)
    }

    @Test
    fun getOrPutReplacesAnExpiredEntry() {
        val time = TestTimeSource()
        val recorder = Recorder()

        val cache = newCache(
            timeToLive = 1.minutes,
            timeSource = time,
            onRelease = recorder.listener,
        )

        cache["a"] = 1
        time += 1.minutes

        assertEquals(2, cache.getOrPut("a") { 2 })
        assertEquals(listOf(Notification("a", 1, ReleaseCause.Expired)), recorder.notifications)
    }

    @Test
    fun removeExpiredRemovesTheExpiredEntries() {
        val time = TestTimeSource()
        val recorder = Recorder()

        val cache = newCache(
            timeToLive = 1.minutes,
            timeSource = time,
            onRelease = recorder.listener,
        )

        cache["a"] = 1
        time += 30.seconds
        cache["b"] = 2
        time += 30.seconds

        assertEquals(30.seconds, cache.removeExpired())
        assertEquals(listOf(Notification("a", 1, ReleaseCause.Expired)), recorder.notifications)
        assertEquals(mapOf("b" to 2), cache.toMap())
    }

    @Test
    fun removeExpiredTellsWhenTheNextEntryMayExpire() {
        val time = TestTimeSource()

        assertEquals(Duration.INFINITE, newCache().removeExpired())

        val cache = newCache(
            timeToLive = 1.minutes,
            timeToIdle = 2.minutes,
            timeSource = time,
        )

        assertEquals(1.minutes, cache.removeExpired())

        cache["a"] = 1
        time += 10.seconds

        assertEquals(50.seconds, cache.removeExpired())
    }

    @Test
    fun removeExpiredFollowsAnEntryThatWasWrittenAgain() {
        val time = TestTimeSource()
        val recorder = Recorder()

        val cache = newCache(
            timeToLive = 1.minutes,
            timeSource = time,
            onRelease = recorder.listener,
        )

        cache["a"] = 1
        time += 10.seconds
        cache["b"] = 2
        time += 20.seconds
        cache["a"] = 3

        // The second write of a renewed it, so b expires first
        assertEquals(40.seconds, cache.removeExpired())

        time += 40.seconds

        assertEquals(20.seconds, cache.removeExpired())
        assertEquals(mapOf("a" to 3), cache.toMap())

        assertEquals(
            listOf(
                Notification("a", 1, ReleaseCause.Replaced),
                Notification("b", 2, ReleaseCause.Expired),
            ),
            recorder.notifications,
        )
    }

    @Test
    fun removeExpiredFollowsAnEntryThatWasRead() {
        val time = TestTimeSource()
        val cache = newCache(timeToIdle = 1.minutes, timeSource = time)
        cache["a"] = 1
        time += 10.seconds
        cache["b"] = 2
        time += 20.seconds
        val _ = cache["a"]

        // The read of a renewed it, so b expires first
        assertEquals(40.seconds, cache.removeExpired())

        time += 40.seconds

        assertEquals(20.seconds, cache.removeExpired())
        assertEquals(mapOf("a" to 1), cache.toMap())
    }

    @Test
    fun entriesExpireOnTimeWhateverTheOrderOfTheirRenewals() {
        val time = TestTimeSource()
        val cache = newCache(timeToLive = 100.seconds, timeSource = time)

        repeat(10) { cache["key$it"] = it }

        // The entries of even number are written again from the last to the first, a second
        // apart. So they expire in that order, from one second after the others on.
        for (number in 8 downTo 0 step 2) {
            time += 1.seconds
            cache["key$number"] = number
        }

        time += 95.seconds

        assertEquals(1.seconds, cache.removeExpired())
        assertEquals(5, cache.size)

        for (number in 8 downTo 0 step 2) {
            assertEquals(number, cache["key$number"])
            time += 1.seconds

            assertNull(cache["key$number"])
            assertEquals(number / 2, cache.size)
        }
    }

    @Test
    fun removeExpiredHasNothingToWaitForWhenEntriesLiveForNoTime() {
        val cache = newCache(timeToLive = Duration.ZERO)
        cache["a"] = 1

        assertEquals(Duration.INFINITE, cache.removeExpired())
    }

    @Test
    fun zeroTimeToLiveKeepsNoEntry() {
        val recorder = Recorder()
        val cache = newCache(timeToLive = Duration.ZERO, onRelease = recorder.listener)
        cache["a"] = 1

        assertNull(cache["a"])
        assertEquals(listOf(Notification("a", 1, ReleaseCause.Expired)), recorder.notifications)
    }

    @Test
    fun clearReportsTheExpiredEntriesAsExpired() {
        val time = TestTimeSource()
        val recorder = Recorder()

        val cache = newCache(
            timeToLive = 1.minutes,
            timeSource = time,
            onRelease = recorder.listener,
        )

        cache["a"] = 1
        time += 1.minutes
        cache.clear()

        assertEquals(listOf(Notification("a", 1, ReleaseCause.Expired)), recorder.notifications)
    }

    @Test
    fun negativeTimesAreRejected() {
        assertFailsWith<IllegalArgumentException> { newCache(timeToLive = (-1).seconds) }
        assertFailsWith<IllegalArgumentException> { newCache(timeToIdle = (-1).seconds) }
    }
}

///////////////////////////////////////////////////////////////////////////
// Listener
///////////////////////////////////////////////////////////////////////////

/**
 * What a cache told its listener about one value.
 */
data class Notification(val key: String, val value: Int, val cause: ReleaseCause)

/**
 * A listener that records what it is told.
 */
class Recorder {

    val notifications = mutableListOf<Notification>()

    val listener: (key: String, value: Int, cause: ReleaseCause) -> Unit = { key, value, cause ->
        notifications += Notification(key, value, cause)
    }
}
