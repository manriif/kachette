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
package kachette.pressure.internal

import kachette.pressure.MemoryPressure
import koncurrent.locks.ReentrantLock
import koncurrent.locks.withLock

internal actual fun <C : Any> watch(
    cache: C,
    respond: (cache: C, pressure: MemoryPressure) -> Unit,
) {
    Watches.add(Watch(cache, respond))
}

/**
 * The caches that respond to the memory signals of the platform, which it starts to receive with
 * the first cache.
 */
internal object Watches {

    private val lock = ReentrantLock()

    // Guarded by the lock
    private val watches = ArrayList<Watch<*>>()
    private var started = false

    fun add(watch: Watch<*>) {
        lock.withLock {
            if (!started) {
                started = true
                watchMemoryPressure(::report)
            }

            watches.removeAll { it.isCleared }
            watches += watch
        }
    }

    /**
     * Has every cache respond to [pressure], on the calling thread.
     */
    fun report(pressure: MemoryPressure) {
        val current = lock.withLock {
            watches.removeAll { it.isCleared }
            watches.toList()
        }

        for (watch in current) {
            try {
                watch.respond(pressure)
            } catch (_: Exception) {
                // No caller waits for the response, so a failure of a listener has nowhere
                // to go. The other caches respond all the same.
            }
        }
    }
}

/**
 * A cache that responds to the memory signals, held weakly.
 */
internal class Watch<C : Any>(
    cache: C,
    private val response: (cache: C, pressure: MemoryPressure) -> Unit,
) {

    private val reference = WeakRef(cache)

    /**
     * Whether the cache was garbage collected.
     */
    val isCleared: Boolean
        get() = reference.get() == null

    fun respond(pressure: MemoryPressure) {
        val cache = reference.get() ?: return
        response(cache, pressure)
    }
}
