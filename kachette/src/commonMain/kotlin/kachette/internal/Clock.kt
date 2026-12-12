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

import kotlin.time.TimeSource

private val Start = TimeSource.Monotonic.markNow()

/**
 * Returns the time of the monotonic clock of the platform, in nanoseconds. Only the difference
 * between two times has a meaning.
 *
 * It is the clock of `TimeSource.Monotonic`, without its marks. A mark gives a `Duration`, whose
 * arithmetic costs Kotlin/Native more than the clock itself.
 */
internal expect fun monotonicNanos(): Long

/**
 * The [monotonicNanos] of the platforms where Kotlin gives no cheaper way to the clock than a
 * mark.
 */
internal fun markedNanos(): Long = Start.elapsedNow().inWholeNanoseconds
