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

import kotlin.random.Random
import kotlin.test.Test
import kotlin.test.assertEquals

private const val INDEX_COUNT = 200
private const val ROUND_COUNT = 2_000

class DeadlinesTest {

    private val deadlines = Deadlines()

    @Test
    fun emptyHeapHasNoTime() {
        assertEquals(0, deadlines.count)
        assertEquals(Long.MAX_VALUE, deadlines.firstTime)
    }

    @Test
    fun firstIndexHasTheNearestTime() {
        deadlines.add(1, 30)
        deadlines.add(2, 10)
        deadlines.add(3, 20)

        assertEquals(3, deadlines.count)
        assertEquals(2, deadlines.first)
        assertEquals(10, deadlines.firstTime)
    }

    @Test
    fun postponedIndexLeavesTheFirstPlaceToTheNextTime() {
        deadlines.add(1, 30)
        deadlines.add(2, 10)
        deadlines.add(3, 20)
        deadlines.postpone(25)

        assertEquals(3, deadlines.first)
        assertEquals(20, deadlines.firstTime)

        deadlines.postpone(40)

        assertEquals(2, deadlines.first)
        assertEquals(25, deadlines.firstTime)
    }

    @Test
    fun postponedIndexStaysFirstWhileItsTimeIsTheNearest() {
        deadlines.add(1, 10)
        deadlines.add(2, 30)
        deadlines.postpone(20)

        assertEquals(1, deadlines.first)
        assertEquals(20, deadlines.firstTime)
    }

    @Test
    fun clearedHeapStartsOver() {
        deadlines.add(1, 10)
        deadlines.add(2, 20)
        deadlines.clear()

        assertEquals(0, deadlines.count)
        assertEquals(Long.MAX_VALUE, deadlines.firstTime)

        deadlines.add(1, 5)

        assertEquals(1, deadlines.first)
        assertEquals(5, deadlines.firstTime)
    }

    @Test
    fun firstTimeIsTheNearestOneWhateverTheAdditionsAndThePostponements() {
        val random = Random(1)
        val expected = LongArray(INDEX_COUNT + 1)
        deadlines.resize(INDEX_COUNT + 1)

        for (index in 1..INDEX_COUNT) {
            expected[index] = random.nextLong(1_000)
            deadlines.add(index, expected[index])

            assertEquals(expected.slice(1..index).min(), deadlines.firstTime)
        }

        repeat(ROUND_COUNT) {
            val index = deadlines.first

            assertEquals(expected[index], deadlines.firstTime)
            assertEquals(expected.slice(1..INDEX_COUNT).min(), deadlines.firstTime)

            expected[index] += random.nextLong(500)
            deadlines.postpone(expected[index])
        }
    }
}
