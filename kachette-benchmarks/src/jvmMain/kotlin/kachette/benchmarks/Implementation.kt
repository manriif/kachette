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
package kachette.benchmarks

import java.util.concurrent.TimeUnit
import com.github.benmanes.caffeine.cache.Cache as CaffeineCache
import com.github.benmanes.caffeine.cache.Caffeine as CaffeineBuilder
import io.github.reactivecircus.cache4k.Cache as Cache4kCache

/**
 * A cache under measure.
 *
 * @param bounded whether the cache has a capacity, which it must then never exceed
 * @param newCache creates an empty cache of the given capacity, in entries
 */
public enum class Implementation(
    internal val bounded: Boolean = true,
    internal val newCache: (capacity: Long) -> BenchmarkCache,
) {

    Lru(newCache = KachetteCache.Lru.newCache),
    Sieve(newCache = KachetteCache.Sieve.newCache),
    Lfu(newCache = KachetteCache.Lfu.newCache),
    Fifo(newCache = KachetteCache.Fifo.newCache),
    Lifo(newCache = KachetteCache.Lifo.newCache),
    Mru(newCache = KachetteCache.Mru.newCache),
    Expiring(bounded = false, newCache = KachetteCache.Expiring.newCache),

    Caffeine(newCache = { CaffeineAdapter(CaffeineBuilder.newBuilder().maximumSize(it).build()) }),

    // Caffeine keeps its policy up to date on a thread of the common pool. Here it does so on
    // the threads that call it, as the caches of Kachette do, so that both do the same work on
    // the measured threads.
    CaffeineSameThread(
        newCache = { capacity ->
            val builder = CaffeineBuilder.newBuilder().maximumSize(capacity).executor { it.run() }
            CaffeineAdapter(builder.build())
        },
    ),

    // Without capacity, to compare with Expiring: both read the clock at each call
    CaffeineExpiring(
        bounded = false,
        newCache = {
            val builder = CaffeineBuilder.newBuilder().expireAfterWrite(1, TimeUnit.HOURS)
            CaffeineAdapter(builder.build())
        },
    ),

    Cache4k(
        newCache = { capacity ->
            val builder = Cache4kCache.Builder<Any, Any>().maximumCacheSize(capacity)
            Cache4kAdapter(builder.build())
        },
    );

    /**
     * Fails the run when [cache] ends with more entries than its capacity.
     */
    internal fun verify(cache: BenchmarkCache) {
        val size = cache.size
        check(!bounded || size <= CAPACITY) { "$name ends with $size entries, above its capacity" }
    }
}

private class CaffeineAdapter(private val cache: CaffeineCache<Any, Any>) : BenchmarkCache {

    override val size: Long
        get() {
            cache.cleanUp()
            return cache.estimatedSize()
        }

    override fun get(key: Any): Any? = cache.getIfPresent(key)

    override fun put(key: Any, value: Any) {
        cache.put(key, value)
    }

    override fun getOrPut(key: Any, value: Any, misses: Misses): Any = cache.get(key) {
        misses.count++
        value
    }
}

// cache4k computes a missing value only in a suspending function, so a read through it reads,
// then writes, as a caller without coroutines does
private class Cache4kAdapter(private val cache: Cache4kCache<Any, Any>) : BenchmarkCache {

    override val size: Long
        get() = cache.asMap().size.toLong()

    override fun get(key: Any): Any? = cache.get(key)

    override fun put(key: Any, value: Any) {
        cache.put(key, value)
    }

    override fun getOrPut(key: Any, value: Any, misses: Misses): Any {
        val found = cache.get(key)

        if (found != null) {
            return found
        }

        misses.count++
        cache.put(key, value)
        return value
    }
}
