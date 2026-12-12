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

import java.lang.management.ManagementFactory
import java.lang.ref.Reference
import kotlin.system.exitProcess

// Enough entries for the heap of a cache to dwarf what else the JVM allocates meanwhile
private const val ENTRIES = 1_000_000

/**
 * Prints what an entry costs each cache in memory, beyond its key and its value: the heap that
 * a cache holds once it has a million entries, divided by their number. Each line is an
 * implementation, then its bytes for an entry.
 */
public fun main() {
    val keys = Array<Any>(ENTRIES) { it }
    println("implementation,bytesPerEntry")

    for (implementation in Implementation.entries) {
        println("${implementation.name},${bytesPerEntry(implementation, keys)}")
    }

    // cache4k leaves threads that would keep the JVM alive
    exitProcess(0)
}

private fun bytesPerEntry(implementation: Implementation, keys: Array<Any>): Long {
    val before = usedHeap()
    val cache = implementation.newCache(ENTRIES.toLong())
    keys.forEach { cache.put(it, it) }

    // Reading the size makes a cache do the upkeep that it left for later
    val size = cache.size
    val after = usedHeap()

    Reference.reachabilityFence(cache)
    return (after - before) / size
}

// The heap that is still in use after a full collection. A thread of the cache measured before
// may hold it for a moment longer, so the collection waits and runs twice.
private fun usedHeap(): Long {
    repeat(2) {
        Thread.sleep(100)
        System.gc()
    }

    return ManagementFactory.getMemoryMXBean().heapMemoryUsage.used
}
