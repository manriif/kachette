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

import kachette.internal.ExpiringEngine
import kachette.internal.Settings
import kotlin.time.Duration
import kotlin.time.TimeSource

/**
 * A [MemoryCache] without capacity, whose entries leave when they expire or are removed.
 *
 * Without a time to live or to idle, it keeps its entries until they are removed. A read takes
 * no lock.
 *
 * ```kotlin
 * val tokens = ExpiringMemoryCache<String, Token>(timeToLive = 5.minutes)
 * ```
 *
 * @param K the type of the keys
 * @param V the type of the values
 */
public class ExpiringMemoryCache<K : Any, V : Any> private constructor(
    engine: ExpiringEngine<K, V>,
) : MemoryCache<K, V> by engine {

    /**
     * Creates an empty cache.
     *
     * @param timeToLive how long an entry lives after a write of its value. Infinite by default.
     * @param timeToIdle how long an entry lives after its last read or write. Infinite by default.
     * @param timeSource the clock that measures these times. Tests can pass a `TestTimeSource`.
     * @param onRelease called with each value that the cache releases, and with the cause, as
     * [ReleaseCause] tells. `null` by default.
     * @throws IllegalArgumentException if [timeToLive] or [timeToIdle] is negative
     */
    public constructor(
        timeToLive: Duration = Duration.INFINITE,
        timeToIdle: Duration = Duration.INFINITE,
        timeSource: TimeSource = TimeSource.Monotonic,
        onRelease: ((key: K, value: V, cause: ReleaseCause) -> Unit)? = null,
    ) : this(
        ExpiringEngine(
            Settings(
                capacity = Long.MAX_VALUE,
                weightOf = { _, _ -> 1 },
                timeToLive = timeToLive,
                timeToIdle = timeToIdle,
                timeSource = timeSource,
                onRelease = onRelease,
            ),
        ),
    )
}
