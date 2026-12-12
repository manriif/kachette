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

import kachette.runConcurrently
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertTrue

private const val THREAD_COUNT = 8
private const val ROUNDS = 50_000

class ThreadsTest {

    private val entry = PlainEntry<Int, Int>(1)

    @Test
    fun exclusivelyLetsOneThreadInAtATime() {
        var count = 0

        runConcurrently(THREAD_COUNT) {
            repeat(ROUNDS) {
                exclusively(entry) { count += 1 }
            }
        }

        assertEquals(THREAD_COUNT * ROUNDS, count)
    }

    @Test
    fun exclusivelyLetsTheNextThreadInAfterAFailure() {
        assertFailsWith<IllegalStateException> {
            exclusively(entry) { error("Thrown by the test") }
        }

        var entered = false
        runConcurrently(threadCount = 1) { exclusively(entry) { entered = true } }
        assertTrue(entered)
    }
}
