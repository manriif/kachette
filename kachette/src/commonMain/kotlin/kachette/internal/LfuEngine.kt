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

// The cells of a bucket: how many times its entries were used, its first and its last entry,
// then the bucket below it and the one above it
private const val FREQUENCY = 0
private const val FIRST = 1
private const val LAST = 2
private const val LOWER = 3
private const val HIGHER = 4
private const val BUCKET_CELLS = 5

// Where the cells of bucket 0 are in the array, after unused cells. They change at each write
// of the cache, so they must share no cache line with what precedes the array in memory.
private const val FIRST_BUCKET = PADDING

// The array grows as a table does, so its length may leave cells that hold no bucket at its end
private const val INITIAL_LENGTH = 128 - MARGIN

// Bucket 0 stands for no bucket, so the bucket above it is the lowest one. Two of its other
// cells hold the first free bucket and the highest one given so far.
private const val NONE = 0
private const val FREE = FIRST
private const val HIGHEST = LAST

/**
 * Evicts the entry used the fewest times, and among those the one used the longest ago. A read
 * and a write are each one use.
 *
 * The entries used as many times share a bucket, kept in the order of their last use. The
 * buckets form a list in increasing frequency, so the entry to evict leads the first bucket. A
 * use moves an entry to the next bucket, which is created next to its own when missing.
 *
 * A bucket is five numbers in an array, and is known by its place there, as an entry is known by
 * its index. So a use stores no reference and creates no object.
 */
internal class LfuEngine<K : Any, V : Any>(
    settings: Settings<K, V>,
) : CacheEngine<K, V>(settings, countsReads = true) {

    // The entry before and the entry after each entry in its bucket, side by side, by the index
    // of the entry
    private var links = IntArray(2 * INITIAL_SLOTS)

    // The bucket of each entry, by the index of the entry
    private var bucketOf = IntArray(INITIAL_SLOTS)

    // The cells of the buckets. There are fewer buckets than entries, so the array grows on
    // its own.
    private var cells = IntArray(INITIAL_LENGTH)

    override fun onInsert(index: Int) {
        var bucket = cell(NONE, HIGHER)

        if (bucket == NONE || cell(bucket, FREQUENCY) != 1) {
            bucket = newBucket(frequency = 1, lower = NONE)
        }

        addLast(cells, links, bucket, index)
        bucketOf[index] = bucket
    }

    override fun onWrite(index: Int) {
        promote(index)
    }

    override fun onRead(index: Int) {
        promote(index)
    }

    override fun onRemove(index: Int) {
        val bucket = bucketOf[index]
        remove(cells, links, bucket, index)

        if (cell(bucket, FIRST) == 0) {
            dropBucket(bucket)
        }
    }

    override fun onResize(size: Int) {
        links = links.copyOf(2 * size)
        bucketOf = bucketOf.copyOf(size)
    }

    override fun victim(excluded: Int): Int {
        var bucket = cell(NONE, HIGHER)

        while (bucket != NONE) {
            val first = cell(bucket, FIRST)
            val index = if (first == excluded) links[2 * first + 1] else first

            if (index != 0) {
                return index
            }

            bucket = cell(bucket, HIGHER)
        }

        return 0
    }

    private fun promote(index: Int) {
        // The arrays are loaded once. Kotlin/Native loads a field again at each use, which a
        // read of the cache would pay many times here.
        var cells = cells
        val links = links
        val bucketOf = bucketOf
        val bucket = bucketOf[index]
        val frequency = cells[cellOf(bucket, FREQUENCY)]

        // The count stops at its maximum, where only the order of the uses changes
        if (frequency == Int.MAX_VALUE) {
            if (index != cells[cellOf(bucket, LAST)]) {
                remove(cells, links, bucket, index)
                addLast(cells, links, bucket, index)
            }

            return
        }

        var target = cells[cellOf(bucket, HIGHER)]

        if (target == NONE || cells[cellOf(target, FREQUENCY)] != frequency + 1) {
            // An entry that is alone takes its bucket along, which then needs no other one
            if (cells[cellOf(bucket, FIRST)] == cells[cellOf(bucket, LAST)]) {
                cells[cellOf(bucket, FREQUENCY)] = frequency + 1
                return
            }

            target = newBucket(frequency + 1, lower = bucket)

            // A new bucket may have moved the cells
            cells = this.cells
        }

        remove(cells, links, bucket, index)
        addLast(cells, links, target, index)
        bucketOf[index] = target

        if (cells[cellOf(bucket, FIRST)] == 0) {
            dropBucket(bucket)
        }
    }

    ///////////////////////////////////////////////////////////////////////////
    // Buckets
    ///////////////////////////////////////////////////////////////////////////

    private fun cell(bucket: Int, cell: Int): Int = cells[cellOf(bucket, cell)]

    private fun setCell(bucket: Int, cell: Int, value: Int) {
        cells[cellOf(bucket, cell)] = value
    }

    // Creates an empty bucket above lower, or the lowest one when lower is no bucket
    private fun newBucket(frequency: Int, lower: Int): Int {
        var bucket = cell(NONE, FREE)

        if (bucket == NONE) {
            bucket = cell(NONE, HIGHEST) + 1
            setCell(NONE, HIGHEST, bucket)

            if (cellOf(bucket, BUCKET_CELLS) > cells.size) {
                cells = cells.copyOf(nextSize(cells.size))
            }
        } else {
            setCell(NONE, FREE, cell(bucket, HIGHER))
        }

        val higher = cell(lower, HIGHER)
        setCell(bucket, FREQUENCY, frequency)
        setCell(bucket, FIRST, 0)
        setCell(bucket, LAST, 0)
        setCell(bucket, LOWER, lower)
        setCell(bucket, HIGHER, higher)
        setCell(lower, HIGHER, bucket)
        setCell(higher, LOWER, bucket)
        return bucket
    }

    // Takes an empty bucket out of the list. Its place goes to the next bucket that is created.
    private fun dropBucket(bucket: Int) {
        val lower = cell(bucket, LOWER)
        val higher = cell(bucket, HIGHER)
        setCell(lower, HIGHER, higher)
        setCell(higher, LOWER, lower)

        if (cell(NONE, HIGHER) != NONE) {
            setCell(bucket, HIGHER, cell(NONE, FREE))
            setCell(NONE, FREE, bucket)
            return
        }

        // No bucket is left, so the next ones are given from the start, and an empty cache gives
        // back what its buckets took
        setCell(NONE, FREE, NONE)
        setCell(NONE, HIGHEST, NONE)

        if (cells.size > INITIAL_LENGTH) {
            cells = cells.copyOf(INITIAL_LENGTH)
        }
    }

    // Adds an entry at the end of a bucket, as the one used last. The arrays are those of the
    // engine, which the caller loaded.
    @Suppress("NOTHING_TO_INLINE")
    private inline fun addLast(cells: IntArray, links: IntArray, bucket: Int, index: Int) {
        val last = cells[cellOf(bucket, LAST)]
        links[2 * index] = last
        links[2 * index + 1] = 0

        if (last == 0) {
            cells[cellOf(bucket, FIRST)] = index
        } else {
            links[2 * last + 1] = index
        }

        cells[cellOf(bucket, LAST)] = index
    }

    @Suppress("NOTHING_TO_INLINE")
    private inline fun remove(cells: IntArray, links: IntArray, bucket: Int, index: Int) {
        val previous = links[2 * index]
        val next = links[2 * index + 1]

        if (previous == 0) {
            cells[cellOf(bucket, FIRST)] = next
        } else {
            links[2 * previous + 1] = next
        }

        if (next == 0) {
            cells[cellOf(bucket, LAST)] = previous
        } else {
            links[2 * next] = previous
        }
    }
}

///////////////////////////////////////////////////////////////////////////
// Cells
///////////////////////////////////////////////////////////////////////////

// Where a cell of a bucket is in the array of the buckets
private fun cellOf(bucket: Int, cell: Int): Int = FIRST_BUCKET + BUCKET_CELLS * bucket + cell
