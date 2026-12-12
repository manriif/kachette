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

import kotlin.concurrent.atomics.AtomicBoolean
import kotlin.concurrent.atomics.AtomicLong

private const val READ = "read"
private const val READ_THROUGH = "readThrough"
private const val WRITE = "write"

private val Benchmarks = listOf(READ, READ_THROUGH, WRITE)
private val ThreadCounts = listOf(1, 2, 4, 8)

// Takes what the measured operations find, so that the compiler cannot drop them
private val Sink = AtomicLong(0)

/**
 * Measures the caches of Kachette on real threads, with the workloads of the JVM benchmarks.
 * kotlinx-benchmark only runs one thread on Kotlin/Native. Each line is a benchmark, a cache, a
 * number of threads, then the median, the lowest and the highest operations per second of the
 * rounds.
 *
 * [args] may name benchmarks and caches, like `write` or `Lru`, to only measure those.
 */
public fun main(args: Array<String>) {
    val benchmarks = Benchmarks.filter { it in args }.ifEmpty { Benchmarks }
    val caches = KachetteCache.entries.filter { it.name in args }.ifEmpty { KachetteCache.entries }

    println("benchmark,implementation,threads,median,lowest,highest")

    for (benchmark in benchmarks) {
        for (cache in caches) {
            for (threads in ThreadCounts) {
                measure(benchmark, cache, threads)
            }
        }
    }
}

// Measures one benchmark on a cache of its own, which its rounds share as they do on the JVM
private fun measure(benchmark: String, implementation: KachetteCache, threads: Int) {
    val cache = implementation.newCache(CAPACITY.toLong())

    val samples = when (benchmark) {
        READ -> uniformSamples(CAPACITY)
        WRITE -> uniformSamples(2 * CAPACITY)
        else -> zipfSamples()
    }

    // The reads through start from an empty cache, which they fill
    if (benchmark != READ_THROUGH) {
        fill(cache)
    }

    report(benchmark, implementation.name, threads) {
        concurrentRound(threads) { thread, running ->
            when (benchmark) {
                READ -> work(samples, thread, running) { cache.get(it) }
                WRITE -> work(samples, thread, running) { cache.put(it, it) }
                else -> readsThrough(cache, samples, thread, running)
            }
        }
    }
}

private fun readsThrough(
    cache: BenchmarkCache,
    samples: IntArray,
    thread: Int,
    running: AtomicBoolean,
): Long {
    val misses = Misses()
    return work(samples, thread, running) { cache.getOrPut(it, it, misses) }
}

// Calls the operation with the keys of a thread until its round ends, and returns the number of
// calls
private inline fun work(
    samples: IntArray,
    thread: Int,
    running: AtomicBoolean,
    operation: (key: Any) -> Any?,
): Long {
    var position = firstPlace(thread)
    val step = stepOf(thread)
    var operations = 0L
    var found = 0L

    while (running.load()) {
        repeat(CHUNK) {
            val place = position and SAMPLE_MASK
            position = place + step

            if (operation(Keys[samples[place]]) != null) {
                found++
            }
        }

        operations += CHUNK
    }

    val _ = Sink.addAndFetch(found)
    return operations
}
