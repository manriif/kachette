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

import kotlin.concurrent.Volatile

/**
 * A key and its value in a cache.
 *
 * Threads read an entry without any lock. They change it under its monitor, with [exclusively]:
 * they give it a value, or retire it. The thread that retires an entry is the one that tells the
 * listener about its value.
 *
 * An entry only has the times that its cache needs: none in a [PlainEntry], one in a
 * [TimedEntry], two in a [TwiceTimedEntry].
 */
internal sealed class Entry<K : Any, V : Any>(val key: K, val hash: Int) {

    /**
     * The next entry of the same bin in the table of the cache, if any.
     */
    @Volatile
    var next: Entry<K, V>? = null

    /**
     * The value, or `null` while a thread computes it.
     */
    @Volatile
    var value: V? = null

    /**
     * What the value weighs.
     */
    @Volatile
    var weight: Int = 0

    /**
     * Whether the entry left the cache. Nothing changes its value afterwards.
     */
    @Volatile
    var retired: Boolean = false

    /**
     * Where the policy keeps the entry in its tables, or 0 before it ever held it. The policy
     * lets an entry go without changing this, so that it does not write in the entry under its
     * lock. The index only counts while the table holds the entry there.
     *
     * The policy writes it under its lock. A thread that reads the entry reads it without any
     * lock, and is not sure to see the last write. That is on purpose: the thread then notes
     * no read, or a read of the index that the entry had, which the policy can afford to miss.
     */
    var index: Int = 0

    /**
     * A mark that a policy may give to the entry when a thread uses it.
     *
     * Threads read and write it without any lock, and are not sure to see the last write. That
     * is on purpose: a mark that is lost only makes the policy less accurate.
     */
    var marked: Boolean = false

    /**
     * The thread that computes the value, while the entry has none.
     *
     * It shares the field of [weight], so that an entry needs none for it. The value comes
     * before its weight, so a thread that finds no value here still finds the owner.
     */
    inline var owner: Int
        get() = weight
        set(thread) {
            weight = thread
        }
}

/**
 * An entry of a cache whose entries do not expire.
 */
internal class PlainEntry<K : Any, V : Any>(
    key: K,
    hash: Int = hashOf(key),
) : Entry<K, V>(key, hash)

/**
 * An entry of a cache whose entries expire.
 */
internal open class TimedEntry<K : Any, V : Any>(
    key: K,
    hash: Int = hashOf(key),
) : Entry<K, V>(key, hash) {

    /**
     * When the entry last started its life over, in nanoseconds from the creation of the cache.
     * It is its last write in a cache with a time to live, and its last read or write in a cache
     * that only has a time to idle.
     */
    @Volatile
    var time: Long = 0
}

/**
 * An entry of a cache that has both a time to live and a time to idle. Its [time] is the one of
 * its last write.
 */
internal class TwiceTimedEntry<K : Any, V : Any>(
    key: K,
    hash: Int = hashOf(key),
) : TimedEntry<K, V>(key, hash) {

    /**
     * When the entry was last read or written, in nanoseconds from the creation of the cache.
     */
    @Volatile
    var accessTime: Long = 0
}
