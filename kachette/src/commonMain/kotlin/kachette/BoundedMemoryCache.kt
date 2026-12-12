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

import kotlin.time.Duration

/**
 * A [MemoryCache] that evicts entries to stay within a capacity.
 *
 * Each entry has a weight, 1 unless the cache weighs it otherwise, and the entries weigh at most
 * [capacity] together. A write that would exceed it evicts other entries first, in the order of
 * the strategy of the cache. While several threads write at once, a few writes may wait before
 * they make room, and the cache holds their entries on top of the capacity until then.
 *
 * [backOff] makes the cache give room back, for example while the system runs short of memory.
 *
 * [FifoMemoryCache], [LifoMemoryCache], [LruMemoryCache], [MruMemoryCache], [LfuMemoryCache] and
 * [SieveMemoryCache] implement it.
 *
 * @param K the type of the keys
 * @param V the type of the values
 */
public interface BoundedMemoryCache<K : Any, V : Any> : MemoryCache<K, V> {

    /**
     * The most that the entries can weigh together.
     */
    public val capacity: Long

    /**
     * The most that the entries may weigh together for now. It is the [capacity], or less while
     * the cache recovers from a [backOff].
     */
    public val limit: Long

    /**
     * What the entries weigh together. Expired entries are left out.
     */
    public val weight: Long

    /**
     * Gives room back. The cache keeps [share] of what it holds and evicts the rest, in the
     * order of its strategy. The listener hears of each evicted value as [ReleaseCause.Evicted].
     *
     * With a [recovery], the cache also keeps to [share] of its [limit] for a while. The limit
     * then grows back at a steady pace, and reaches the [capacity] once [recovery] has passed.
     * Another call meanwhile cuts the limit again, from where it stands. So a cache that is
     * asked again and again keeps shrinking, and one that is left alone gets its room back.
     *
     * ```kotlin
     * // Evicts half of the entries, then lets the cache fill up again over a minute
     * cache.backOff(share = 0.5, recovery = 1.minutes)
     * ```
     *
     * @param share what the cache keeps, between 0 for nothing and 1 for everything
     * @param recovery how long the limit takes to grow back to the capacity. Zero by default,
     * which leaves the limit as it is.
     * @throws IllegalArgumentException if [share] is not between 0 and 1, or if [recovery] is
     * negative
     */
    public fun backOff(share: Double, recovery: Duration = Duration.ZERO)
}
