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

import kotlin.math.pow
import kotlin.random.Random

/**
 * The capacity of the caches, in entries.
 */
internal const val CAPACITY = 10_000

/**
 * The number of keys that the reads through a cache ask for, ten times its capacity.
 */
internal const val KEY_COUNT = 100_000

// The number of key indexes that a workload draws before the measure, a power of two
private const val SAMPLE_COUNT = 1 shl 20

/**
 * What keeps a place within the samples.
 */
internal const val SAMPLE_MASK = SAMPLE_COUNT - 1

// The exponent of Zipf's law, which gives the key of rank r a weight of 1 / r
private const val ZIPF_EXPONENT = 1.0

private const val SEED = 42

/**
 * The keys, created before the measure so that no operation boxes one.
 */
internal val Keys: Array<Any> = Array(KEY_COUNT) { it }

/**
 * Returns indexes of keys drawn uniformly among the first [count] keys.
 */
internal fun uniformSamples(count: Int): IntArray {
    val random = Random(SEED)
    return IntArray(SAMPLE_COUNT) { random.nextInt(count) }
}

/**
 * Returns indexes of keys drawn from a Zipf distribution over all the keys, where the first key
 * comes the most often.
 */
internal fun zipfSamples(): IntArray {
    val cumulative = DoubleArray(KEY_COUNT)
    var total = 0.0

    for (rank in 0..<KEY_COUNT) {
        total += 1.0 / (rank + 1.0).pow(ZIPF_EXPONENT)
        cumulative[rank] = total
    }

    val random = Random(SEED)

    return IntArray(SAMPLE_COUNT) {
        val target = random.nextDouble() * total
        var low = 0
        var high = KEY_COUNT - 1

        // The first rank whose cumulative weight reaches the target
        while (low < high) {
            val middle = (low + high) ushr 1

            if (cumulative[middle] < target) {
                low = middle + 1
            } else {
                high = middle
            }
        }

        low
    }
}

/**
 * Returns the place in the samples where the thread of number [thread] starts. Each thread of a
 * benchmark starts at a place of its own, and goes through the samples by a step of its own.
 *
 * With the same step, a thread that catches up with another one would ask for the keys that the
 * other one just asked for. A cache answers those faster, and the threads would then no longer
 * do the work that the benchmark is about.
 */
internal fun firstPlace(thread: Int): Int = thread * (SAMPLE_COUNT / 8)

/**
 * Returns the step of the thread of number [thread] through the samples. It is an odd number,
 * so that the thread goes through every sample.
 */
internal fun stepOf(thread: Int): Int = 2 * thread + 1
