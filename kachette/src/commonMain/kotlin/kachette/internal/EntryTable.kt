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

// The numbers of a table, between unused cells: the highest index given so far and the first
// free one below it, the number of entries and their weight, and the number of passes
private const val HIGHEST = PADDING / 2
private const val FREE = HIGHEST + 1
private const val COUNT = HIGHEST + 2
private const val WEIGHT = HIGHEST + 3
private const val PASSES = HIGHEST + 4
private const val NUMBERS_LENGTH = PASSES + 1 + PADDING / 2

// What the departures count, between unused cells: the entries after the first one, those that
// expired, and whether the expired ones were let go
private const val OTHER_COUNT = PADDING
private const val EXPIRED = PADDING + 1
private const val SWEPT = PADDING + 2
private const val COUNTS_LENGTH = SWEPT + 1 + PADDING

// The cell that holds a reference, between unused cells
private const val HELD = PADDING
private const val HOLDER_LENGTH = HELD + 1 + PADDING

/**
 * The entries that a policy holds, each at an index that stands for it in the lists of the
 * policy. The lock of the policy guards a table.
 *
 * An index is never 0, which stands for no entry. The index of an entry that leaves is given to
 * the next entry that joins.
 *
 * The numbers that change at each write are cells of an array, between unused cells, not fields
 * of the table. The table is a small object that the garbage collector may put next to what
 * every thread reads at each call. A field written at each entry would then take that cache
 * line away from all the other threads.
 */
internal class EntryTable<K : Any, V : Any> {

    private var entries = arrayOfNulls<Entry<K, V>>(INITIAL_SLOTS)

    // What the policy counts for each entry. A free index holds the next free one instead.
    private var weights = IntArray(INITIAL_SLOTS)

    private val numbers = LongArray(NUMBERS_LENGTH)

    // The highest index given so far, and the first free one below it, if any
    private var highest: Int
        get() = numbers[HIGHEST].toInt()
        set(value) {
            numbers[HIGHEST] = value.toLong()
        }

    private var free: Int
        get() = numbers[FREE].toInt()
        set(value) {
            numbers[FREE] = value.toLong()
        }

    /**
     * The number of entries.
     */
    var count: Int
        get() = numbers[COUNT].toInt()
        private set(value) {
            numbers[COUNT] = value.toLong()
        }

    /**
     * What the entries weigh together.
     */
    var weight: Long
        get() = numbers[WEIGHT]
        private set(value) {
            numbers[WEIGHT] = value
        }

    /**
     * How many times the policy was brought up to date.
     */
    var passes: Int
        get() = numbers[PASSES].toInt()
        set(value) {
            numbers[PASSES] = value.toLong()
        }

    /**
     * The number of indexes, the one that stands for no entry included.
     */
    val size: Int
        get() = entries.size

    /**
     * Whether [add] needs a larger table first.
     */
    val isFull: Boolean
        get() = free == 0 && highest == entries.size - 1

    /**
     * Returns the entry at [index], which must be the index of an entry.
     */
    fun entryAt(index: Int): Entry<K, V> = entries[index]!!

    /**
     * Returns the weight counted for the entry at [index].
     */
    fun weightAt(index: Int): Int = weights[index]

    /**
     * Whether [index] is the index of an entry. Any number can be asked for.
     */
    fun holds(index: Int): Boolean = index < entries.size && entries[index] != null

    /**
     * Whether [entry] is the entry at [index]. Any number can be asked for.
     */
    fun holds(index: Int, entry: Entry<K, V>): Boolean {
        return index < entries.size && entries[index] === entry
    }

    /**
     * Adds [entry] with its [weight], and returns its index. The table must not be full.
     */
    fun add(entry: Entry<K, V>, weight: Int): Int {
        var index = free

        if (index == 0) {
            index = ++highest
        } else {
            free = weights[index]
        }

        entries[index] = entry
        weights[index] = weight
        this.weight += weight
        count++
        return index
    }

    /**
     * Counts [weight] for the entry at [index] from now on.
     */
    fun reweigh(index: Int, weight: Int) {
        this.weight += weight - weights[index]
        weights[index] = weight
    }

    /**
     * Removes the entry at [index].
     */
    fun remove(index: Int) {
        entries[index] = null
        weight -= weights[index]
        count--

        if (count == 0) {
            // Every index is free again, so the next ones are given from the start
            highest = 0
            free = 0
        } else {
            weights[index] = free
            free = index
        }
    }

    /**
     * Gives the table [size] indexes. It must hold no entry at an index that it loses.
     */
    fun resize(size: Int) {
        entries = entries.copyOf(size)
        weights = weights.copyOf(size)
    }
}

/**
 * The entries that a policy let go, until the thread that holds the lock of the policy has
 * released it. That thread then takes them out of the map and tells the listener.
 */
internal class Departures<K : Any, V : Any> {

    // What changes at each eviction is in cells of arrays, between unused cells, as in the table
    private val firsts = arrayOfNulls<Entry<K, V>>(HOLDER_LENGTH)
    private val arrays = arrayOfNulls<Array<Entry<K, V>?>>(HOLDER_LENGTH)
    private val counts = IntArray(COUNTS_LENGTH)

    /**
     * The first entry that left, if any. A policy most often lets go of one entry at a time,
     * which then needs no array.
     */
    var first: Entry<K, V>?
        get() = firsts[HELD]
        private set(value) {
            firsts[HELD] = value
        }

    /**
     * The entries that left after the first one, from the start of the array. `null` when there
     * is none.
     */
    var others: Array<Entry<K, V>?>?
        get() = arrays[HELD]
        private set(value) {
            arrays[HELD] = value
        }

    /**
     * How many of the entries left because they expired. They are the first ones.
     */
    var expired: Int
        get() = counts[EXPIRED]
        private set(value) {
            counts[EXPIRED] = value
        }

    /**
     * Whether the expired entries were let go since the lock was taken.
     */
    var swept: Boolean
        get() = counts[SWEPT] != 0
        set(value) {
            counts[SWEPT] = if (value) 1 else 0
        }

    private var otherCount: Int
        get() = counts[OTHER_COUNT]
        set(value) {
            counts[OTHER_COUNT] = value
        }

    /**
     * Adds an entry that leaves for another reason than its expiry.
     */
    fun add(entry: Entry<K, V>) {
        if (first == null) {
            first = entry
            return
        }

        var array = others

        if (array == null) {
            array = arrayOfNulls(INITIAL_SLOTS)
        } else if (otherCount == array.size) {
            array = array.copyOf(nextSize(otherCount))
        }

        array[otherCount++] = entry

        if (others !== array) {
            others = array
        }
    }

    /**
     * Adds an entry that expired, before the entries that left for another reason.
     */
    fun addExpired(entry: Entry<K, V>) {
        val position = expired++
        val head = first

        if (head == null || position == otherCount + 1) {
            add(entry)
            return
        }

        // The entry takes the place of the first one that did not expire, which goes last
        if (position == 0) {
            first = entry
            add(head)
        } else {
            val array = others!!
            val displaced = array[position - 1]!!
            array[position - 1] = entry
            add(displaced)
        }
    }

    fun clear() {
        first = null
        others = null
        otherCount = 0
        expired = 0
    }
}
