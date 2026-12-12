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
 * Evicts with SIEVE. The entries form a queue in the order of their arrival, and a use marks an
 * entry as visited, without any lock. To evict, a hand walks from the oldest entry toward the
 * newest. It spares a visited entry, which loses its mark, and evicts the first entry that is
 * not marked. The next eviction goes on from there, and the hand wraps around at the newest
 * entry.
 */
internal class SieveEngine<K : Any, V : Any>(
    settings: Settings<K, V>,
) : QueueEngine<K, V>(settings, marksUses = true) {

    // The next entry that the walk looks at, or 0 to start from the oldest one. It changes at
    // each eviction, so it is kept with the links of the queue, not in this object, which every
    // thread reads at each call.
    private var hand: Int
        get() = queue.links.cursor
        set(value) {
            queue.links.cursor = value
        }

    override fun onWrite(index: Int) {
        entryAt(index).marked = true
    }

    override fun onRemove(index: Int) {
        // The hand moves past an entry that leaves the queue
        if (hand == index) {
            hand = queue.next(index)
        }

        super.onRemove(index)
    }

    override fun victim(excluded: Int): Int {
        val oldest = queue.first

        if (oldest == 0 || (oldest == excluded && queue.last == excluded)) {
            return 0
        }

        var index = if (hand == 0) oldest else hand
        var wraps = 0

        // Reads mark the entries again while the hand walks. So after two wraps it takes the
        // entry that it stands on, whatever its mark.
        while (index == excluded || (entryAt(index).marked && wraps < 2)) {
            entryAt(index).marked = false
            val next = queue.next(index)

            if (next == 0) {
                index = oldest
                wraps++
            } else {
                index = next
            }
        }

        // A new entry joined the queue before the eviction, at its end. The hand does not stop
        // on it: it starts over at the oldest entry once it has passed all the others.
        val next = queue.next(index)
        hand = if (next == excluded && next == queue.last) 0 else next
        return index
    }
}
