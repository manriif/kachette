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

import kachette.LruMemoryCache
import kachette.set
import java.lang.management.ManagementFactory
import kotlin.system.exitProcess
import kotlin.time.Duration.Companion.seconds
import kotlin.time.TimeSource

private const val CHUNK = 16 * 1024

/**
 * `JvmMemoryPressureTest` runs it in a JVM with the Serial collector, whose survivor space has
 * a size of its own.
 *
 * It keeps as much short-lived data as that space takes, so the space stays full after each
 * collection while most of the heap is free. That is no memory pressure. The process exits
 * with 0 when a watched cache kept its entries, with 1 when it backed off, and with 2 when the
 * survivor space did not stay full.
 */
fun main() {
    val cache = LruMemoryCache<Int, Int>(capacity = 8).backOffOnMemoryPressure()
    repeat(8) { cache[it] = it }

    val survivor = ManagementFactory.getMemoryPoolMXBeans().first { "Survivor" in it.name }
    val window = arrayOfNulls<ByteArray>((survivor.usage.max * 0.9 / CHUNK).toInt())
    val collectors = ManagementFactory.getGarbageCollectorMXBeans()
    val deadline = TimeSource.Monotonic.markNow() + 10.seconds
    var index = 0

    while (collectors.sumOf { it.collectionCount } < 50 && deadline.hasNotPassedNow()) {
        window[index] = ByteArray(CHUNK)
        index = (index + 1) % window.size
    }

    // The JVM sends its notifications from another thread
    Thread.sleep(100)

    val code = when {
        survivor.collectionUsage.used < survivor.usage.max * 0.8 -> 2
        cache.size < 8 || cache.limit < 8 -> 1
        else -> 0
    }

    exitProcess(code)
}
