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

import koncurrent.sleep
import koncurrent.thread
import kotlin.concurrent.atomics.AtomicBoolean
import kotlin.concurrent.atomics.AtomicInt
import kotlin.concurrent.atomics.AtomicLong
import kotlin.concurrent.atomics.incrementAndFetch
import kotlin.time.Duration.Companion.seconds
import kotlin.time.DurationUnit
import kotlin.time.TimeSource

private const val WARMUP_ROUNDS = 2
private const val MEASURED_ROUNDS = 5

/**
 * The number of operations that a thread does between two looks at the end of its round.
 */
internal const val CHUNK = 1024

private val RoundDuration = 1.seconds

/**
 * Measures a benchmark and prints its line. [round] runs it for one round and returns its
 * operations per second. The line gives the median, the lowest and the highest of the rounds.
 */
internal inline fun report(
    benchmark: String,
    implementation: String,
    threads: Int,
    round: () -> Double,
) {
    repeat(WARMUP_ROUNDS) {
        val _ = round()
    }

    val rates = List(MEASURED_ROUNDS) { round().toLong() }.sorted()
    val median = rates[MEASURED_ROUNDS / 2]
    val line = listOf(benchmark, implementation, threads, median, rates.first(), rates.last())
    println(line.joinToString(","))
}

/**
 * Runs [work] on [threads] threads for one round. Each thread works while its flag is set and
 * returns its number of operations. Returns the operations per second of all the threads.
 */
internal fun concurrentRound(
    threads: Int,
    work: (thread: Int, running: AtomicBoolean) -> Long,
): Double {
    val ready = AtomicInt(0)
    val running = AtomicBoolean(false)
    val operations = AtomicLong(0)

    val workers = List(threads) { number ->
        thread {
            val _ = ready.incrementAndFetch()

            while (!running.load()) {
                // Spins until every thread has started
            }

            val _ = operations.addAndFetch(work(number, running))
        }
    }

    while (ready.load() < threads) {
        // Spins until every thread has started
    }

    val start = TimeSource.Monotonic.markNow()

    running.store(true)
    sleep(RoundDuration)
    running.store(false)

    val elapsed = start.elapsedNow()
    workers.forEach { it.join() }
    return operations.load() / elapsed.toDouble(DurationUnit.SECONDS)
}
