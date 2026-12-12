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
 * A cache that keeps values in memory, each under a key.
 *
 * A cache is a map that lets entries go on its own: to stay within its capacity, or when they
 * expire. So code that reads it must be ready to find a key missing, and to compute or load its
 * value again. [getOrPut] does both at once.
 *
 * ```kotlin
 * val users: MemoryCache<Long, User> = LruMemoryCache(capacity = 1_000)
 *
 * // Loads the user from the database once, then serves it from memory until it leaves
 * val user = users.getOrPut(id) { database.loadUser(id) }
 * ```
 *
 * Keys and values cannot be `null`, so [get] returns `null` only for a missing key.
 *
 * ### Concurrency
 *
 * Any number of threads can call a cache at the same time.
 *
 * - **A call on a key is atomic.** [get], [containsKey], [put], [remove] and [getOrPut] take
 *   effect at one moment between their start and their return. So other threads see the value of
 *   a key written or not, never half written.
 * - **[getOrPut] computes the value of a key once,** even when several threads ask for it
 *   together.
 * - **[size], [toMap] and [clear] go through the keys one after the other.** While other threads
 *   write, they may take some of these writes into account and not others.
 *
 * ### Implementations
 *
 * [FifoMemoryCache], [LifoMemoryCache], [LruMemoryCache], [MruMemoryCache], [LfuMemoryCache] and
 * [SieveMemoryCache] evict to stay within a capacity, each with its own strategy. They are
 * [BoundedMemoryCache]s. [ExpiringMemoryCache] has no capacity, and keeps its entries until they
 * expire. Another implementation must give the guarantees of this page.
 *
 * @param K the type of the keys
 * @param V the type of the values
 */
public interface MemoryCache<K : Any, V : Any> : AutoCloseable {

    /**
     * The number of entries. Expired entries that the cache has not removed yet are left out.
     */
    public val size: Int

    /**
     * Returns the value of [key], or `null` if the cache holds none.
     *
     * A read counts as a use of the entry, which some caches keep longer for it.
     */
    public operator fun get(key: K): V?

    /**
     * Tells whether the cache holds a value for [key]. Unlike [get], it does not count as a use of
     * the entry.
     */
    public fun containsKey(key: K): Boolean

    /**
     * Returns the value of [key]. When the cache holds none, calls [defaultValue], stores its
     * result and returns it.
     *
     * Among the threads that ask for the same missing key at once, one calls [defaultValue] and
     * the others wait for its result. While it runs, [put] and [remove] of [key] wait too, and
     * [get] finds no value. [defaultValue] runs outside the locks of the cache, so it may read
     * and update other keys, but it must not update [key]. If it throws, the exception is
     * rethrown and the key stays without a value.
     *
     * The value is returned even when the cache does not keep it: a value heavier than the
     * capacity, or one that was computed while [clear] or [close] emptied the cache.
     *
     * @throws IllegalStateException if the cache is closed, or if [defaultValue] updates [key]
     * @throws koncurrent.InterruptedException if the thread is interrupted while it waits
     */
    public fun getOrPut(key: K, defaultValue: () -> V): V

    /**
     * Stores [value] under [key], in place of the value that [key] had. Waits while [getOrPut]
     * computes the value of [key].
     *
     * @return the value that [key] had, or `null` if it had none
     * @throws IllegalStateException if the cache is closed
     * @throws koncurrent.InterruptedException if the thread is interrupted while it waits
     */
    @IgnorableReturnValue
    public fun put(key: K, value: V): V?

    /**
     * Removes the value of [key]. Waits while [getOrPut] computes the value of [key], and then
     * removes that value.
     *
     * @return the removed value, or `null` if the cache held none
     * @throws koncurrent.InterruptedException if the thread is interrupted while it waits
     */
    @IgnorableReturnValue
    public fun remove(key: K): V?

    /**
     * Removes every entry. It does not wait for the values that [getOrPut] computes at that
     * moment, which the cache then does not keep.
     */
    public fun clear()

    /**
     * Returns a copy of the entries. Later changes of the cache do not show in it, and it does
     * not count as a use of the entries.
     */
    public fun toMap(): Map<K, V>

    /**
     * Removes the entries that have expired.
     *
     * A cache removes them during its other calls too, so this only lets them go sooner. The
     * returned delay tells when to call it again: a loop that waits that long between two calls
     * removes each entry as soon as it expires.
     *
     * ```kotlin
     * // With coroutines. With a thread, sleep instead of delay.
     * scope.launch {
     *     while (true) {
     *         delay(cache.removeExpired())
     *     }
     * }
     * ```
     *
     * @return how long until an entry can expire, at the soonest. [Duration.INFINITE] when no
     * entry can, like in a cache without expiry or a closed one.
     */
    @IgnorableReturnValue
    public fun removeExpired(): Duration = Duration.INFINITE

    /**
     * Removes every entry, and refuses new ones. The cache stays empty: reads find nothing, and
     * [put] and [getOrPut] throw [IllegalStateException]. Closing a closed cache does nothing.
     */
    override fun close()
}

///////////////////////////////////////////////////////////////////////////
// Operators
///////////////////////////////////////////////////////////////////////////

/**
 * Stores [value] under [key], as [MemoryCache.put] does, so that `cache[key] = value` works.
 *
 * @throws IllegalStateException if the cache is closed
 */
public operator fun <K : Any, V : Any> MemoryCache<K, V>.set(key: K, value: V) {
    put(key, value)
}

/**
 * Tells whether the cache holds a value for [key], as [MemoryCache.containsKey] does, so that
 * `key in cache` works.
 */
public operator fun <K : Any> MemoryCache<K, *>.contains(key: K): Boolean = containsKey(key)
