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

import kachette.BoundedMemoryCache
import kachette.MemoryCache
import kachette.pressure.internal.watch
import kotlin.time.Duration
import kotlin.time.Duration.Companion.minutes

/**
 * How short of memory the system runs, from the mildest level to the most severe.
 *
 * Each platform signals it in its own way, and some never do. [backOffOnMemoryPressure] and
 * [clearOnMemoryPressure] tell a cache what to do at each level.
 */
public enum class MemoryPressure {

    /**
     * Memory runs low.
     *
     * - On Android, a heap of the app that stays 80% full after a collection. Also
     *   `TRIM_MEMORY_RUNNING_MODERATE` and `TRIM_MEMORY_RUNNING_LOW`, which Android only sends
     *   before version 14.
     * - On Apple platforms, the warning of the memory pressure source of libdispatch.
     * - On Linux, tasks stalled on memory for 150 ms within 2 s, or for the time that the
     *   service manager asks for.
     * - On the JVM, a heap that stays 80% full after a collection.
     */
    Moderate,

    /**
     * Memory runs out, and the system is about to stop processes to free some.
     *
     * - On Android, a heap of the app that stays 90% full after a collection. Also
     *   `TRIM_MEMORY_RUNNING_CRITICAL`, which Android only sends before version 14.
     * - On Apple platforms, the critical level of the memory pressure source of libdispatch.
     * - On Windows, the low memory notification, every 10 s while memory stays low.
     * - On Linux, all tasks stalled on memory for 100 ms within 2 s.
     * - On the JVM, a heap that stays 90% full after a collection.
     */
    Critical,

    /**
     * The process is in the background, among those that the system stops first to free memory.
     *
     * - On Android, `TRIM_MEMORY_BACKGROUND` and above.
     * - On iOS and tvOS, the app that enters the background.
     */
    Background,
}

///////////////////////////////////////////////////////////////////////////
// Responses
///////////////////////////////////////////////////////////////////////////

/**
 * Makes this cache back off when the system runs short of memory, and returns it.
 *
 * The system tells that memory is short, not how much it needs. So at each signal the cache
 * gives back a share of what it has: it keeps the share of its [MemoryPressure], of what it holds
 * and of its limit, and evicts the rest in the order of its strategy. Its limit then grows back
 * to its capacity over [recovery], as [BoundedMemoryCache.backOff] tells.
 *
 * While the pressure lasts, the signals keep coming and the cache keeps shrinking. Once they
 * stop, it gets its room back little by little, and gives it up again at the next signal.
 *
 * ```kotlin
 * // Keeps three quarters at a moderate pressure, half at a critical one, nothing in the
 * // background, and gets its room back within a minute
 * val images = LruMemoryCache<String, Image>(capacity = 64 * 1024 * 1024) { _, image, _ ->
 *     image.recycle()
 * }.backOffOnMemoryPressure()
 *
 * // Gives more back, for longer
 * val pages = LruMemoryCache<String, Page>(capacity = 100)
 *     .backOffOnMemoryPressure(moderate = 0.5, critical = 0.25, recovery = 5.minutes)
 * ```
 *
 * In the background the cache only lets go of entries. Its limit stays as it is, so that the
 * cache fills up again as soon as the application comes back.
 *
 * The cache backs off on the thread that receives the signal. That is the main thread when
 * the application goes to the background, on Android and iOS. It responds as long as the
 * application references it, since watching it does not keep it from being garbage collected.
 *
 * @param moderate the share that the cache keeps at [MemoryPressure.Moderate]
 * @param critical the share that the cache keeps at [MemoryPressure.Critical]
 * @param background the share of its entries that the cache keeps at
 * [MemoryPressure.Background]
 * @param recovery how long the limit of the cache takes to grow back to its capacity
 * @return this cache
 * @throws IllegalArgumentException if a share is not between 0 and 1, or if [recovery] is
 * negative
 */
@IgnorableReturnValue
public fun <C : BoundedMemoryCache<*, *>> C.backOffOnMemoryPressure(
    moderate: Double = 0.75,
    critical: Double = 0.5,
    background: Double = 0.0,
    recovery: Duration = 1.minutes,
): C {
    require(moderate in 0.0..1.0) { "The share at a moderate pressure is not within 0 and 1" }
    require(critical in 0.0..1.0) { "The share at a critical pressure is not within 0 and 1" }
    require(background in 0.0..1.0) { "The share in the background is not within 0 and 1" }
    require(!recovery.isNegative()) { "The recovery must not be negative, got $recovery" }

    watch(this) { cache, pressure ->
        when (pressure) {
            Moderate -> cache.backOff(moderate, recovery)
            Critical -> cache.backOff(critical, recovery)
            Background -> cache.backOff(background)
        }
    }

    return this
}

/**
 * Clears this cache when the system runs short of memory, from the pressure [from] on, and
 * returns it.
 *
 * It suits a cache without a capacity to give back, like an `ExpiringMemoryCache`. The listener
 * of the cache hears of each value as [MemoryCache.clear] makes it.
 *
 * ```kotlin
 * // Empties itself when memory runs out, and when the process is in the background
 * val tokens = ExpiringMemoryCache<String, Token>(timeToLive = 5.minutes)
 *     .clearOnMemoryPressure()
 * ```
 *
 * The cache clears itself on the thread that receives the signal. That is the main thread when
 * the application goes to the background, on Android and iOS. It responds as long as the
 * application references it, since watching it does not keep it from being garbage collected.
 *
 * @param from the mildest pressure at which the cache clears itself
 * @return this cache
 */
@IgnorableReturnValue
public fun <C : MemoryCache<*, *>> C.clearOnMemoryPressure(
    from: MemoryPressure = MemoryPressure.Critical,
): C {
    watch(this) { cache, pressure ->
        if (pressure >= from) {
            cache.clear()
        }
    }

    return this
}
