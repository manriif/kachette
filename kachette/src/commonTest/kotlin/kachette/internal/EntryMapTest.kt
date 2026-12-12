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

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertSame
import kotlin.test.assertTrue

private const val KEY_COUNT = 1_000

class EntryMapTest {

    private val map = EntryMap<Int, String>()

    @Test
    fun entryIsFoundOnceAdded() {
        val entry = PlainEntry<Int, String>(1)

        assertNull(map.putIfAbsent(entry))
        assertSame(entry, map[1])
        assertNull(map[2])
    }

    @Test
    fun secondEntryOfAKeyIsRefused() {
        val first = PlainEntry<Int, String>(1)
        assertNull(map.putIfAbsent(first))

        assertSame(first, map.putIfAbsent(PlainEntry(1)))
        assertSame(first, map[1])
    }

    @Test
    fun removedEntryIsNoLongerFound() {
        val entry = PlainEntry<Int, String>(1)
        assertNull(map.putIfAbsent(entry))

        map.remove(entry)
        assertNull(map[1])

        // Removing it again changes nothing
        map.remove(entry)
        assertNull(map.putIfAbsent(PlainEntry(1)))
    }

    @Test
    fun entriesOfOneBinAreFoundAndRemovedOneByOne() {
        val crowded = EntryMap<CrowdedKey, String>()
        val entries = List(5) { PlainEntry<CrowdedKey, String>(CrowdedKey(it)) }
        entries.forEach { assertNull(crowded.putIfAbsent(it)) }

        // The middle one, the first one, then the last one
        for (position in listOf(2, 0, 4, 1, 3)) {
            assertSame(entries[position], crowded[CrowdedKey(position)])
            crowded.remove(entries[position])
            assertNull(crowded[CrowdedKey(position)])
        }

        assertEquals(0, countOf(crowded))
    }

    @Test
    fun entriesStayFoundWhileTheTableGrows() {
        val entries = List(KEY_COUNT) { PlainEntry<Int, String>(it) }

        for ([count, entry] in entries.withIndex()) {
            assertNull(map.putIfAbsent(entry))

            if (count + 1 > map.threshold) {
                map.grow()
            }
        }

        assertTrue(map.threshold >= KEY_COUNT)
        entries.forEach { assertSame(it, map[it.key]) }
        assertEquals(KEY_COUNT, countOf(map))

        entries.filter { it.key % 2 == 0 }.forEach { map.remove(it) }
        entries.forEach { assertSame(if (it.key % 2 == 0) null else it, map[it.key]) }
        assertEquals(KEY_COUNT / 2, countOf(map))
    }

    @Test
    fun entriesOfOneBinGoToTheirBinsWhenTheTableGrows() {
        val crowded = EntryMap<CrowdedKey, String>()
        val entries = List(8) { PlainEntry<CrowdedKey, String>(CrowdedKey(it)) }
        entries.forEach { assertNull(crowded.putIfAbsent(it)) }

        repeat(3) {
            crowded.grow()
            entries.forEach { assertSame(it, crowded[it.key]) }
            assertEquals(entries.size, countOf(crowded))
        }
    }

    @Test
    fun emptyTableDoesNotGrow() {
        val threshold = map.threshold

        map.grow()
        assertEquals(threshold, map.threshold)
    }

    private fun countOf(map: EntryMap<*, *>): Int {
        var count = 0
        assertTrue(map.forEach { count++ })
        return count
    }
}

/**
 * A key whose hash sends every key to the first bin of a table of 16, and the odd keys to
 * another bin once the table has grown.
 */
@Suppress("EqualsOrHashCode")
internal data class CrowdedKey(val id: Int) {

    override fun hashCode(): Int = (id and 1) * 16
}
