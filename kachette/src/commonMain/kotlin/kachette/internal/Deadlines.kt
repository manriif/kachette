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
 * When each index of an [EntryTable] expires at the earliest, as a heap that keeps the index
 * with the nearest time first. The lock of the policy guards it.
 *
 * The heap holds every index that the table gave so far, whether an entry is there or not. The
 * time of an index is never later than the time when the entry at that index expires. It may be
 * earlier: a read or a write that renews an entry does not come here, and neither does an entry
 * that takes the index of another one. So nothing expires before the first time. Once that time
 * comes, the policy looks at the entry of the first index, and gives the index a later time
 * with [postpone] if the entry lives on.
 *
 * So what renews an entry costs nothing here, and the heap only works when a time comes.
 */
internal class Deadlines {

    private var indexes = IntArray(INITIAL_SLOTS)
    private var times = LongArray(INITIAL_SLOTS)

    /**
     * The number of indexes that have a time, which are the indexes from 1 to this number.
     */
    var count: Int = 0
        private set

    /**
     * The index with the nearest time. There must be one.
     */
    val first: Int
        get() = indexes[0]

    /**
     * The nearest time, or [Long.MAX_VALUE] when no index has one.
     */
    val firstTime: Long
        get() = if (count == 0) Long.MAX_VALUE else times[0]

    /**
     * Gives [time] to [index], which must be the index after [count].
     */
    fun add(index: Int, time: Long) {
        var place = count++

        // Most often the time is the latest one, and the index stays at the end
        while (place > 0) {
            val parent = (place - 1) ushr 1

            if (times[parent] <= time) {
                break
            }

            indexes[place] = indexes[parent]
            times[place] = times[parent]
            place = parent
        }

        indexes[place] = index
        times[place] = time
    }

    /**
     * Gives the first index a later [time].
     */
    fun postpone(time: Long) {
        val index = indexes[0]
        val parents = count ushr 1
        var place = 0

        while (place < parents) {
            var child = 2 * place + 1

            if (child + 1 < count && times[child + 1] < times[child]) {
                child++
            }

            if (times[child] >= time) {
                break
            }

            indexes[place] = indexes[child]
            times[place] = times[child]
            place = child
        }

        indexes[place] = index
        times[place] = time
    }

    /**
     * Forgets every index, once the table gives its indexes from the start again.
     */
    fun clear() {
        count = 0
    }

    /**
     * Makes room for [size] indexes. It must hold no index that is lost.
     */
    fun resize(size: Int) {
        indexes = indexes.copyOf(size)
        times = times.copyOf(size)
    }
}
