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
package kachette.internal

/**
 * 2 to the power of 32, divided by the golden ratio. The high bits of a number multiplied by it
 * are well spread, even when the number is one of a sequence. This is Fibonacci hashing.
 */
internal const val FIBONACCI = -0x61c88647

// What is left of a hash once shifted is one of the stripes
private const val STRIPE_SHIFT = 26

/**
 * The number of stripes that the threads spread over. A Long holds one bit for each.
 */
internal const val STRIPE_COUNT = 64

/**
 * The cells that a log leaves unused on each side of those that threads write, so that no two
 * threads write the same cache line. 32 numbers are 128 bytes, the longest line of today's
 * processors.
 */
internal const val PADDING = 32

/**
 * Returns a number that identifies the calling thread among the running ones. It is cheap. A
 * log picks the ring of a thread by it, and an entry tells by it which thread computes its value.
 */
internal expect fun currentThreadId(): Int

/**
 * Returns the stripe of the calling thread, which a log gives a ring. The identifiers of the
 * threads often follow each other. Fibonacci hashing spreads them, so that threads rarely share
 * a stripe.
 */
internal fun currentStripe(): Int = (currentThreadId() * FIBONACCI) ushr STRIPE_SHIFT

/**
 * Runs [action] while no other thread runs one for [entry], and returns its result.
 *
 * What changes one entry is a few instructions long, so threads rarely meet here. An action
 * neither calls [exclusively] nor runs code of the caller of the cache. On Kotlin/Native, where
 * entries share their monitors, the thread could wait for itself.
 */
internal expect inline fun <T> exclusively(entry: Entry<*, *>, action: () -> T): T
