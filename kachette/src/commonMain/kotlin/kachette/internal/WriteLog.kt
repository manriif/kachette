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

import kotlin.concurrent.atomics.AtomicArray
import kotlin.concurrent.atomics.AtomicIntArray
import kotlin.concurrent.atomics.AtomicLong

// The entries that a ring holds, a power of two
private const val RING_SIZE = 64
private const val RING_MASK = RING_SIZE - 1

// The counts of a ring, between unused cells: how many entries it took so far, and how many
// left it
private const val TAIL = PADDING
private const val HEAD = PADDING + 1
private const val COUNTS_LENGTH = HEAD + 1 + PADDING

// The first entry of a ring, after unused cells
private const val FIRST_SLOT = PADDING
private const val SLOTS_LENGTH = FIRST_SLOT + RING_SIZE + PADDING

/**
 * The entries that threads wrote while the policy was busy, until the policy hears of them.
 *
 * Each thread adds to a ring, the one of its stripe, which it shares with few others, if any.
 * So threads add without waiting for each other, and without the lock. The log loses no entry:
 * [offer] tells when a ring is full, and the caller decides what to do with an entry that does
 * not fit.
 *
 * A thread takes the entries out with [drain], under the lock of the policy. It takes those of
 * its own ring, which its processor already holds. So the entries of a ring wait for the threads
 * of that ring, unless a pass empties every ring.
 */
internal class WriteLog<E : Any> {

    private val rings = AtomicArray<WriteRing?>(arrayOfNulls(STRIPE_COUNT))

    // A bit for each ring that exists
    private val created = AtomicLong(0)

    /**
     * How many entries wait in the ring of the calling thread.
     */
    val held: Int
        get() {
            val counts = rings.loadAt(currentStripe())?.counts ?: return 0
            return counts.loadAt(TAIL) - counts.loadAt(HEAD)
        }

    /**
     * Adds [entry] to the ring of the calling thread. Returns how many entries the ring then
     * holds, or 0 if it was full.
     */
    fun offer(entry: E): Int {
        val stripe = currentStripe()
        val ring = rings.loadAt(stripe) ?: newRing(stripe)
        val counts = ring.counts

        while (true) {
            val tail = counts.loadAt(TAIL)
            val held = tail - counts.loadAt(HEAD)

            if (held >= RING_SIZE) {
                return 0
            }

            // The threads that share the ring compete for its next slot
            if (counts.compareAndSetAt(TAIL, tail, tail + 1)) {
                ring.slots.storeAt(FIRST_SLOT + (tail and RING_MASK), entry)
                return held + 1
            }
        }
    }

    /**
     * Takes entries out and passes each one to [action], in the order of their addition for each
     * ring. Only under the lock of the policy.
     *
     * It empties the ring of the calling thread. With [all], it empties every ring.
     */
    inline fun drain(all: Boolean, action: (E) -> Unit) {
        var bits = if (all) created.load() else 1L shl currentStripe()

        while (bits != 0L) {
            val ring = rings.loadAt(bits.countTrailingZeroBits())
            bits = bits and (bits - 1)

            if (ring == null) {
                continue
            }

            val counts = ring.counts
            val tail = counts.loadAt(TAIL)
            var head = counts.loadAt(HEAD)

            if (head == tail) {
                continue
            }

            while (head != tail) {
                val slot = FIRST_SLOT + (head and RING_MASK)

                // A thread took this slot and has not filled it yet. The rest waits for the
                // next time.
                val entry = ring.slots.loadAt(slot) ?: break

                ring.slots.storeAt(slot, null)
                head++

                @Suppress("UNCHECKED_CAST")
                action(entry as E)
            }

            counts.storeAt(HEAD, head)
        }
    }

    private fun newRing(stripe: Int): WriteRing {
        // What an empty slot holds is read, not taken for null. On JS it is undefined, which a
        // compare-and-set that expects null takes for another value.
        val empty = rings.loadAt(stripe)

        if (empty != null) {
            return empty
        }

        val ring = WriteRing()

        if (!rings.compareAndSetAt(stripe, empty, ring)) {
            return rings.loadAt(stripe)!!
        }

        while (true) {
            val bits = created.load()

            if (created.compareAndSet(bits, bits or (1L shl stripe))) {
                return ring
            }
        }
    }
}

/**
 * A ring of entries. Unused cells surround what is written in each of its arrays, so that its
 * threads share no cache line with those of another ring.
 */
internal class WriteRing {

    /**
     * The entries, which the threads of the ring store, and which a thread takes under the lock
     * of the policy.
     */
    val slots = AtomicArray<Any?>(arrayOfNulls(SLOTS_LENGTH))

    /**
     * How many entries the ring took so far, which the threads of the ring compete for, and how
     * many left it.
     */
    val counts = AtomicIntArray(COUNTS_LENGTH)
}
