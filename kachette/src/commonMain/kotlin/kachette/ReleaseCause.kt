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

/**
 * Why a cache released a value.
 *
 * The built-in caches take a listener, `onRelease`, which they call with each value that they
 * no longer hold, and with the cause. It lets an application dispose of what a value holds,
 * like a file or a connection, once the cache no longer gives it out.
 *
 * ```kotlin
 * val connections = LruMemoryCache<String, Connection>(capacity = 10) { _, connection, _ ->
 *     connection.close()
 * }
 * ```
 *
 * The listener is called once for each value that the cache took, whatever the cause. It runs
 * once the cache no longer holds the value, on a thread that calls the cache, before that call
 * returns. It runs outside the locks of the cache, so it may call the cache. When it throws, the
 * call still hands it every other value that it has to release, then throws the first
 * exception, with the others suppressed.
 *
 * A value that [MemoryCache.get] returned may be released at any moment afterwards. Disposing
 * of it in the listener is only safe when the code that holds it is done with it.
 */
public enum class ReleaseCause {

    /**
     * [MemoryCache.remove], [MemoryCache.clear] or [MemoryCache.close] removed the value. It is
     * also the cause for a value that [MemoryCache.getOrPut] computed while one of the last two
     * emptied the cache.
     */
    Removed,

    /**
     * [MemoryCache.put] stored another value under the key.
     */
    Replaced,

    /**
     * The value outlived its time to live, or its time to idle.
     */
    Expired,

    /**
     * The cache evicted the value to stay within its capacity, or when
     * [BoundedMemoryCache.backOff] asked.
     */
    Evicted,
}
