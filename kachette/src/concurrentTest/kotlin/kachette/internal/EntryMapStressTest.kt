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

import koncurrent.sleep
import koncurrent.thread
import kotlin.concurrent.atomics.AtomicBoolean
import kotlin.concurrent.atomics.AtomicInt
import kotlin.concurrent.atomics.incrementAndFetch
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.time.Duration.Companion.milliseconds

private const val WRITER_COUNT = 4
private const val READER_COUNT = 2
private const val ROUNDS = 200
private const val KEYS_OF_A_WRITER = 200
private const val KEPT_KEYS = 100
private const val FIRST_KEPT_KEY = 1_000_000

// Each one doubles the table
private const val GROWTHS = 12

class EntryMapStressTest {

    private val map = EntryMap<Int, Int>()
    private val failures = AtomicInt(0)

    @Test
    fun entriesAreNeverHiddenNorLostWhileTheTableGrows() {
        val kept = List(KEPT_KEYS) { PlainEntry<Int, Int>(FIRST_KEPT_KEY + it) }
        kept.forEach { check(map.putIfAbsent(it) == null) }
        val running = AtomicBoolean(true)

        // The entries that stay must be found at any time
        val readers = List(READER_COUNT) {
            thread {
                while (running.load()) {
                    kept.forEach { expect(map[it.key] === it) }
                }
            }
        }

        val writers = List(WRITER_COUNT) { writer ->
            thread {
                repeat(ROUNDS) {
                    // Keys that no other writer uses
                    val entries = List(KEYS_OF_A_WRITER) {
                        PlainEntry<Int, Int>(writer + WRITER_COUNT * it)
                    }

                    entries.forEach { expect(map.putIfAbsent(it) == null) }
                    entries.forEach { expect(map[it.key] === it) }
                    entries.forEach { map.remove(it) }
                    entries.forEach { expect(map[it.key] == null) }
                }
            }
        }

        val grower = thread {
            repeat(GROWTHS) {
                map.grow()
                sleep(2.milliseconds)
            }
        }

        writers.forEach { it.join() }
        grower.join()
        running.store(false)
        readers.forEach { it.join() }

        var count = 0
        check(map.forEach { count++ })
        assertEquals(KEPT_KEYS, count)
        assertEquals(0, failures.load())
    }

    private fun expect(condition: Boolean) {
        if (!condition) {
            val _ = failures.incrementAndFetch()
        }
    }
}
