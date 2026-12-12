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

import kotlin.concurrent.Volatile
import kotlin.concurrent.atomics.AtomicArray

// A power of two, as every size of the table
private const val INITIAL_SIZE = 16

// The hash of the entry that stands in a bin while its entries move to a larger table, then
// once they are there. The hash of a real entry is never negative.
private const val MOVING = -1
private const val MOVED = -2

private typealias Slots<K, V> = AtomicArray<Entry<K, V>?>

/**
 * The entries of a cache by key: a hash table whose bins are lists of the entries themselves,
 * linked by [Entry.next]. So a key costs no other object than its entry, and a read goes from
 * the table straight to the entry.
 *
 * A read takes no lock. A write locks the first entry of its bin, or adds the first entry of an
 * empty bin with one comparison. The table grows bin by bin, in [grow], while the other threads
 * keep reading and writing.
 */
internal class EntryMap<K : Any, V : Any> {

    @Volatile
    private var slots = newSlots(INITIAL_SIZE)

    // The larger table, while the entries move to it
    @Volatile
    private var nextSlots: Slots<K, V>? = null

    /**
     * How many entries the table takes before it should [grow]. The thread that reads it must be
     * the only one that may call [grow].
     */
    var threshold: Int = INITIAL_SIZE / 4 * 3
        private set

    /**
     * Returns the entry of [key], if any.
     */
    operator fun get(key: K): Entry<K, V>? {
        val hash = hashOf(key)
        var table = slots

        while (true) {
            val bin = hash and (table.size - 1)
            val head = table.loadAt(bin)
            var entry = head

            while (entry != null) {
                if (entry.hash == hash) {
                    val found = entry.key

                    @Suppress("SuspiciousEqualsCombination")
                    if (found === key || found == key) {
                        return entry
                    }
                }

                entry = entry.next
            }

            if (head != null && head.hash < 0) {
                table = follow(table, bin)
                continue
            }

            // The entries of a bin change places when they move to a larger table, which can
            // hide one from a read. The bin gets another first entry before that.
            if (table.loadAt(bin) === head) {
                return null
            }
        }
    }

    /**
     * Adds [entry] unless its key has an entry already, which is then returned.
     */
    fun putIfAbsent(entry: Entry<K, V>): Entry<K, V>? {
        val key = entry.key
        val hash = entry.hash
        var table = slots

        while (true) {
            val bin = hash and (table.size - 1)
            val head = table.loadAt(bin)

            if (head == null) {
                // What an empty bin holds is passed as it was read. On JS it is undefined, which
                // a compare-and-set that expects null takes for another value.
                if (table.compareAndSetAt(bin, head, entry)) {
                    return null
                }

                continue
            }

            if (head.hash < 0) {
                table = follow(table, bin)
                continue
            }

            // The keys are compared before the lock, under which no code of the caller runs
            var last = head
            var current: Entry<K, V>? = head

            while (current != null) {
                @Suppress("SuspiciousEqualsCombination")
                if (current.hash == hash && (current.key === key || current.key == key)) {
                    return current
                }

                last = current
                current = current.next
            }

            var done = false

            exclusively(head) {
                // Another thread may have removed the first entry, or moved the bin, meanwhile.
                // The bin must also still end with the last entry that was compared: it then
                // holds no entry that was not. The new entry goes at the end, so that the entry
                // that stands for the lock of the bin stays.
                if (table.loadAt(bin) === head && last.next == null && links(head, last)) {
                    last.next = entry
                    done = true
                }
            }

            if (done) {
                return null
            }
        }
    }

    // Returns whether the bin whose first entry is head still holds entry. A removed entry
    // keeps its next, which then tells nothing.
    private fun links(head: Entry<K, V>, entry: Entry<K, V>): Boolean {
        var current: Entry<K, V>? = head

        while (current != null && current !== entry) {
            current = current.next
        }

        return current != null
    }

    /**
     * Removes [entry], if the table holds it.
     *
     * The entry keeps its [Entry.next], so that a read which stands on it goes on.
     */
    fun remove(entry: Entry<K, V>) {
        val hash = entry.hash
        var table = slots

        while (true) {
            val bin = hash and (table.size - 1)
            val head = table.loadAt(bin) ?: return

            if (head.hash < 0) {
                table = follow(table, bin)
                continue
            }

            var done = false

            exclusively(head) {
                if (table.loadAt(bin) === head) {
                    if (head === entry) {
                        table.storeAt(bin, entry.next)
                    } else {
                        var previous = head
                        var current = head.next

                        while (current != null && current !== entry) {
                            previous = current
                            current = current.next
                        }

                        if (current != null) {
                            previous.next = current.next
                        }
                    }

                    done = true
                }
            }

            if (done) {
                return
            }
        }
    }

    /**
     * Calls [action] with each entry. Returns false when the table grew meanwhile, which may
     * have hidden entries: the caller then starts again.
     */
    fun forEach(action: (Entry<K, V>) -> Unit): Boolean {
        val table = slots

        for (bin in 0..<table.size) {
            var entry = table.loadAt(bin)

            while (entry != null) {
                if (entry.hash < 0) {
                    return false
                }

                action(entry)
                entry = entry.next
            }
        }

        return slots === table
    }

    /**
     * Moves the entries to a table of twice the size. One thread at a time may call it.
     *
     * Each bin moves under the lock of its first entry. An entry of hash [MOVING] stands in the
     * bin meanwhile, then one of hash [MOVED]: a thread that finds it goes to the larger table,
     * where the entries of the bin already are.
     */
    fun grow() {
        val old = slots
        val size = old.size

        // The two entries that stand in the bins need a key, whatever it is
        var key: K? = null

        for (bin in 0..<size) {
            key = old.loadAt(bin)?.key ?: continue
            break
        }

        if (key == null) {
            return
        }

        val moving = PlainEntry<K, V>(key, MOVING)
        val moved = PlainEntry<K, V>(key, MOVED)
        val new = newSlots(2 * size)
        nextSlots = new

        for (bin in 0..<size) {
            var done = false

            while (!done) {
                val head = old.loadAt(bin)

                if (head == null) {
                    done = old.compareAndSetAt(bin, head, moved)
                    continue
                }

                exclusively(head) {
                    if (old.loadAt(bin) === head) {
                        old.storeAt(bin, moving)
                        split(head, new, bin, size)
                        old.storeAt(bin, moved)
                        done = true
                    }
                }
            }
        }

        threshold = 2 * threshold
        slots = new
        nextSlots = null
    }

    // Shares the entries of a bin between the two bins that take them in a table of twice the
    // size. Each entry keeps its place among those of its new bin, so a link only ever skips
    // entries: a read that follows the links meanwhile always reaches the end.
    private fun split(head: Entry<K, V>, new: Slots<K, V>, bin: Int, size: Int) {
        var lowFirst: Entry<K, V>? = null
        var lowLast: Entry<K, V>? = null
        var highFirst: Entry<K, V>? = null
        var highLast: Entry<K, V>? = null
        var entry: Entry<K, V>? = head

        while (entry != null) {
            val next = entry.next

            if (entry.hash and size == 0) {
                if (lowLast == null) {
                    lowFirst = entry
                } else {
                    lowLast.next = entry
                }

                lowLast = entry
            } else {
                if (highLast == null) {
                    highFirst = entry
                } else {
                    highLast.next = entry
                }

                highLast = entry
            }

            entry = next
        }

        lowLast?.next = null
        highLast?.next = null
        new.storeAt(bin, lowFirst)
        new.storeAt(bin + size, highFirst)
    }

    // Returns the table that took the entries of a bin of table, once it has them all
    private fun follow(table: Slots<K, V>, bin: Int): Slots<K, V> {
        // A bin moves within a few instructions
        while (table.loadAt(bin)?.hash == MOVING) {
            // Spins
        }

        val current = slots

        // The larger table replaces this one before it stops being the next one
        return if (current !== table) current else nextSlots ?: slots
    }

    private fun newSlots(size: Int): Slots<K, V> = AtomicArray(arrayOfNulls(size))
}

/**
 * Returns the hash that the table of a cache uses for [key]. It is never negative.
 */
internal fun hashOf(key: Any): Int {
    val hash = key.hashCode()
    return (hash xor (hash ushr 16)) and Int.MAX_VALUE
}
