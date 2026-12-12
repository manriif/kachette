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

import kachette.ExpiringMemoryCache
import kachette.set
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlin.time.Duration
import kotlin.time.Duration.Companion.minutes
import kotlin.time.Duration.Companion.nanoseconds
import kotlin.time.TimeMark
import kotlin.time.TimeSource

/**
 * A monitor of Kotlin/Native does not let its thread in twice. So the cache must run no code of
 * its caller under one: that code may call a cache, whose entry may share the monitor.
 */
class MonitorsTest {

    @Test
    fun entriesOfEachKindSpreadOverTheMonitors() {
        val count = 8 * Monitors.size

        val kinds = listOf<(Int) -> Entry<Int, Int>>(
            { PlainEntry(it) },
            { TimedEntry(it) },
            { TwiceTimedEntry(it) },
        )

        for (newEntry in kinds) {
            // The entries stay in the list, so that each has an address of its own
            val entries = List(count, newEntry)
            val used = entries.map { monitorOf(it) }.toSet()

            // How many they use depends on where the allocator puts the pages of the entries:
            // all of them most of the time, and three quarters at the lowest. The low bits of
            // an address, which all objects share, would give an eighth of them at most.
            assertTrue(used.size > Monitors.size / 2, "${used.size} monitors are used")
        }
    }

    @Test
    fun noMonitorIsTakenWhileKeysAreCompared() {
        val map = EntryMap<WatchfulKey, Int>()
        val watch = Watch()

        // The keys have one hash, so the table compares them to tell them apart
        for (id in 1..3) {
            assertNull(map.putIfAbsent(PlainEntry(WatchfulKey(id, watch))))
        }

        assertTrue(watch.looks > 0)
        assertEquals(0, watch.monitorsSeenTaken)
    }

    @Test
    fun noMonitorIsTakenWhileTheTimeIsRead() {
        val watch = Watch()

        val cache = ExpiringMemoryCache<String, Int>(
            timeToLive = 1.minutes,
            timeSource = WatchfulTimeSource(watch),
        )

        cache["a"] = 1
        cache["a"] = 2
        assertEquals(2, cache["a"])
        assertEquals(2, cache.remove("a"))
        assertTrue(watch.looks > 0)
        assertEquals(0, watch.monitorsSeenTaken)
    }
}

// Counts the monitors that it finds taken, each time the code of a caller runs
private class Watch {

    var looks = 0
    var monitorsSeenTaken = 0

    fun look() {
        looks++

        for (monitor in 0..<Monitors.size) {
            if (Monitors.loadAt(monitor) != MONITOR_FREE) {
                monitorsSeenTaken++
            }
        }
    }
}

private class WatchfulKey(private val id: Int, private val watch: Watch) {

    override fun hashCode(): Int = 0

    override fun equals(other: Any?): Boolean {
        watch.look()
        return other is WatchfulKey && other.id == id
    }
}

private class WatchfulTimeSource(private val watch: Watch) : TimeSource {

    override fun markNow(): TimeMark = object : TimeMark {

        override fun elapsedNow(): Duration {
            watch.look()
            return watch.looks.nanoseconds
        }
    }
}
