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

import kachette.ReleaseCause
import kotlin.time.Duration
import kotlin.time.TimeSource

/**
 * The arguments that every built-in cache takes, checked once for all of them.
 */
internal class Settings<K : Any, V : Any>(
    val capacity: Long,
    val weightOf: (key: K, value: V) -> Int,
    timeToLive: Duration,
    timeToIdle: Duration,
    val timeSource: TimeSource,
    val onRelease: ((key: K, value: V, cause: ReleaseCause) -> Unit)?,
) {

    /**
     * How long an entry lives after a write, in nanoseconds. [Long.MAX_VALUE] stands for an
     * infinite duration.
     */
    val timeToLive: Long = timeToLive.inWholeNanoseconds

    /**
     * How long an entry lives after a read or a write, in nanoseconds. [Long.MAX_VALUE] stands
     * for an infinite duration.
     */
    val timeToIdle: Long = timeToIdle.inWholeNanoseconds

    init {
        require(capacity >= 0) { "The capacity must not be negative, got $capacity" }

        require(!timeToLive.isNegative()) {
            "The time to live must not be negative, got $timeToLive"
        }

        require(!timeToIdle.isNegative()) {
            "The time to idle must not be negative, got $timeToIdle"
        }
    }
}
