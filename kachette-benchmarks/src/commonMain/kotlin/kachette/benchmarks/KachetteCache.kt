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

import kachette.ExpiringMemoryCache
import kachette.FifoMemoryCache
import kachette.LfuMemoryCache
import kachette.LifoMemoryCache
import kachette.LruMemoryCache
import kachette.MemoryCache
import kachette.MruMemoryCache
import kachette.SieveMemoryCache
import kachette.set
import kotlin.time.Duration.Companion.hours

/**
 * The caches of Kachette under measure.
 *
 * @param newCache creates an empty cache of the given capacity, in entries
 */
internal enum class KachetteCache(val newCache: (capacity: Long) -> BenchmarkCache) {

    Lru({ KachetteAdapter(LruMemoryCache(it)) }),
    Sieve({ KachetteAdapter(SieveMemoryCache(it)) }),
    Lfu({ KachetteAdapter(LfuMemoryCache(it)) }),
    Fifo({ KachetteAdapter(FifoMemoryCache(it)) }),
    Lifo({ KachetteAdapter(LifoMemoryCache(it)) }),
    Mru({ KachetteAdapter(MruMemoryCache(it)) }),

    // Without capacity. Its entries expire long after the measure, which shows what keeping their
    // times costs.
    Expiring({ KachetteAdapter(ExpiringMemoryCache(timeToLive = 1.hours)) }),
}

private class KachetteAdapter(private val cache: MemoryCache<Any, Any>) : BenchmarkCache {

    override val size: Long
        get() = cache.size.toLong()

    override fun get(key: Any): Any? = cache[key]

    override fun put(key: Any, value: Any) {
        cache[key] = value
    }

    override fun getOrPut(key: Any, value: Any, misses: Misses): Any = cache.getOrPut(key) {
        misses.count++
        value
    }
}
