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

import kachette.internal.SieveEngine
import kachette.internal.Settings
import kotlin.time.Duration
import kotlin.time.TimeSource

/**
 * A [BoundedMemoryCache] that evicts with SIEVE, from the paper "SIEVE is Simpler than LRU" (NSDI
 * 2024). It keeps the entries that were read lately, as LRU does, and often more of them.
 *
 * The entries form a queue in the order of their arrival, and a use marks its entry: a read, or
 * a write of a key that the cache holds. To evict, a hand walks from the oldest entry toward the
 * newest. It spares a marked entry, which loses its mark, and evicts the first entry without
 * one. The next eviction goes on from there, and the hand starts over at the oldest entry once
 * it has passed the newest.
 *
 * A read takes no lock, and changes nothing when its entry is marked. So any number of threads
 * read at full speed.
 *
 * ```kotlin
 * val pages = SieveMemoryCache<String, Page>(capacity = 100)
 * ```
 *
 * @param K the type of the keys
 * @param V the type of the values
 */
public class SieveMemoryCache<K : Any, V : Any> private constructor(
    engine: SieveEngine<K, V>,
) : BoundedMemoryCache<K, V> by engine {

    /**
     * Creates an empty cache.
     *
     * @param capacity the most that the entries can weigh together. Each entry weighs 1 unless
     * [weightOf] says otherwise, so by default it is the maximum number of entries.
     * @param weightOf returns the weight of an entry, which must not be negative. It runs on each
     * write, outside the locks of the cache.
     * @param timeToLive how long an entry lives after a write of its value. Infinite by default.
     * @param timeToIdle how long an entry lives after its last read or write. Infinite by default.
     * @param timeSource the clock that measures these times. Tests can pass a `TestTimeSource`.
     * @param onRelease called with each value that the cache releases, and with the cause, as
     * [ReleaseCause] tells. `null` by default.
     * @throws IllegalArgumentException if [capacity], [timeToLive] or [timeToIdle] is negative
     */
    public constructor(
        capacity: Long,
        weightOf: (key: K, value: V) -> Int = { _, _ -> 1 },
        timeToLive: Duration = Duration.INFINITE,
        timeToIdle: Duration = Duration.INFINITE,
        timeSource: TimeSource = TimeSource.Monotonic,
        onRelease: ((key: K, value: V, cause: ReleaseCause) -> Unit)? = null,
    ) : this(
        SieveEngine(
            Settings(
                capacity = capacity,
                weightOf = weightOf,
                timeToLive = timeToLive,
                timeToIdle = timeToIdle,
                timeSource = timeSource,
                onRelease = onRelease,
            ),
        ),
    )
}
