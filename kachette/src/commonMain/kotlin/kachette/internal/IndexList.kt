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
 * How far the size of a table of a policy stays below a power of two. The largest array of a
 * policy has two cells for an index, after [PADDING] unused cells. It then stays 16 cells below
 * a power of two, which leaves room for the header that a platform puts before an array.
 */
internal const val MARGIN = PADDING / 2 + 8

/**
 * The number of indexes that the tables of a policy have at first.
 */
internal const val INITIAL_SLOTS = 32 - MARGIN

/**
 * Returns the size that a full table of [size] indexes grows to, which is as far below a power
 * of two as [size] is.
 *
 * An array whose length is a power of two is larger than that power in memory, by its header.
 * The G1 collector of the JVM gives whole regions of its heap to an array of more than half a
 * region, and the size of a region is a power of two. Up to half of what such an array gets
 * would stay empty.
 */
internal fun nextSize(size: Int): Int = 2 * (size + MARGIN) - MARGIN

// Where the links of index 0 are in the array, after unused cells, and the cursor before them
private const val FIRST_LINK = PADDING
private const val CURSOR = FIRST_LINK - 1

/**
 * The links of doubly linked lists of entries. An entry is known by its index in an
 * [EntryTable], and index 0 stands for no entry.
 *
 * The links are numbers in an array, not references in the entries. So moving an entry in a list
 * writes no reference, which a garbage collector would have to track, and touches no entry,
 * which other threads read at the same time.
 *
 * Several lists can share their links, as long as an entry is in one of them at a time.
 */
internal class Links {

    // Two numbers for each index: the entry before it, then the one after it. They sit side by
    // side, since moving an entry reads and writes both.
    //
    // Unused cells come first. The links of index 0 and the cursor change at each write of the
    // cache, so they must share no cache line with what precedes the array in memory, which the
    // other threads may read at each call.
    private var cells = IntArray(FIRST_LINK + 2 * INITIAL_SLOTS)

    /**
     * A place in the lists that a policy keeps here, or 0.
     */
    var cursor: Int
        get() = cells[CURSOR]
        set(value) {
            cells[CURSOR] = value
        }

    fun previous(index: Int): Int = cells[FIRST_LINK + 2 * index]

    fun next(index: Int): Int = cells[FIRST_LINK + 2 * index + 1]

    fun setPrevious(index: Int, previous: Int) {
        cells[FIRST_LINK + 2 * index] = previous
    }

    fun setNext(index: Int, next: Int) {
        cells[FIRST_LINK + 2 * index + 1] = next
    }

    /**
     * Makes [index] the last entry of the list that rings through index 0, which must hold it.
     *
     * It loads the array once. Kotlin/Native loads it again for each link that goes through
     * [previous] or [next], which every read of an LRU cache then pays.
     */
    @Suppress("NOTHING_TO_INLINE")
    inline fun moveToLast(index: Int) {
        val cells = cells
        val last = cells[FIRST_LINK]

        if (last == index) {
            return
        }

        val link = FIRST_LINK + 2 * index
        val previous = cells[link]
        val next = cells[link + 1]
        cells[FIRST_LINK + 2 * previous + 1] = next
        cells[FIRST_LINK + 2 * next] = previous
        cells[link] = last
        cells[link + 1] = 0
        cells[FIRST_LINK + 2 * last + 1] = index
        cells[FIRST_LINK] = index
    }

    /**
     * Makes room for [size] indexes. The lists must hold no entry at an index that is lost.
     */
    fun resize(size: Int) {
        cells = cells.copyOf(FIRST_LINK + 2 * size)
    }
}

/**
 * A doubly linked list of entries, in the order of their addition. Adding, removing and moving
 * an entry take constant time.
 *
 * An entry is in a list at most once, and is only removed from the list that holds it.
 *
 * The list is a ring through index 0, which stands for no entry: the entry after it is the first
 * one, and the entry before it is the last one. So the list keeps its ends in its links, and
 * nothing changes in the list itself, which may sit in memory next to what every thread reads.
 * A list does not share its links with another one.
 */
internal class IndexList(val links: Links = Links()) {

    /**
     * The entry that was added or moved the longest ago, or 0.
     */
    val first: Int
        get() = links.next(0)

    /**
     * The entry that was added or moved last, or 0.
     */
    val last: Int
        get() = links.previous(0)

    fun previous(index: Int): Int = links.previous(index)

    fun next(index: Int): Int = links.next(index)

    // The functions that move an entry are inline: Kotlin/Native keeps them as calls otherwise,
    // which a pass pays for each entry.

    @Suppress("NOTHING_TO_INLINE")
    inline fun addLast(index: Int) {
        val tail = links.previous(0)
        links.setPrevious(index, tail)
        links.setNext(index, 0)
        links.setNext(tail, index)
        links.setPrevious(0, index)
    }

    @Suppress("NOTHING_TO_INLINE")
    inline fun remove(index: Int) {
        val previous = links.previous(index)
        val next = links.next(index)
        links.setNext(previous, next)
        links.setPrevious(next, previous)
    }

    @Suppress("NOTHING_TO_INLINE")
    inline fun moveToLast(index: Int) {
        links.moveToLast(index)
    }

    /**
     * Returns the first entry, or the one after it when it is [excluded]. Returns 0 if there is
     * none.
     */
    fun firstExcept(excluded: Int): Int {
        val head = first
        return if (head != 0 && head == excluded) links.next(head) else head
    }

    /**
     * Returns the last entry, or the one before it when it is [excluded]. Returns 0 if there is
     * none.
     */
    fun lastExcept(excluded: Int): Int {
        val tail = last
        return if (tail != 0 && tail == excluded) links.previous(tail) else tail
    }
}
