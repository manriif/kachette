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
import kotlin.concurrent.atomics.AtomicLongArray

// The reads that a ring holds, a power of two
private const val RING_SIZE = 128
private const val RING_MASK = RING_SIZE - 1

// How many reads make a batch, a power of two. It is half a ring, so that a thread that is alone
// loses none: it looks at its ring once in a batch, and then finds two batches at most.
private const val BATCH = 64

// How many more reads the thread in charge notes before its next pass, for each read that its
// last pass applied for another thread
private const val RESTRAINT = 3

// What a ring shows: how many reads had left it when it was last emptied, how many it took so
// far, then the reads. The first one is a cache line away from the others, since the thread
// that empties the ring writes it.
private const val HEAD = 0
private const val TAIL = PADDING
private const val FIRST_SLOT = PADDING + 1
private const val SHOWN_LENGTH = FIRST_SLOT + RING_SIZE + PADDING

// What the thread of a ring keeps for itself: how many reads the ring took so far
private const val OWN_TAIL = PADDING
private const val OWN_LENGTH = PADDING + 1 + PADDING

// What a thread looks at when its ring holds a batch: the ring of the thread in charge of
// emptying the log, and how many reads that thread notes between two passes
private const val LEADER = PADDING
private const val GAP = PADDING + 1
private const val SIGNALS_LENGTH = PADDING + 2 + PADDING
private const val NO_LEADER = -1

// A bit for each ring that holds a batch, between unused cells too
private const val FLAGS = PADDING / 2
private const val FLAGS_LENGTH = PADDING + 1

/**
 * The reads that threads note for the policy. A read is the index of its entry in the
 * [EntryTable] of the policy.
 *
 * Each thread notes in a ring, the one of its stripe, which it shares with few others, if any.
 * It writes no reference and waits for no one, so a read costs a few instructions.
 *
 * A thread empties the log with [drain], under the lock of the policy. A thread that writes does
 * it on its way. Among the threads that only read, one is in charge: [offer] tells it when, and
 * tells another thread to take over once the one in charge stopped reading. So the arrays of
 * the policy stay with one processor, instead of following each thread that reads.
 *
 * A pass takes the reads of the other threads by batches of 64, so that it seldom takes their
 * rings out of the caches of their processors. What waits in less than a batch leaves with the
 * next batch, with the next pass of its own thread, or with a pass that looks at every ring.
 *
 * A ring that is full takes the place of its oldest reads. A thread that is alone loses none,
 * since it empties the log in time. Several threads lose reads when they note them faster than
 * one thread applies them. Two threads that share a ring may also lose a read of each other, or
 * note one twice. A policy can afford all of that.
 */
internal class ReadLog {

    private val rings = AtomicArray<ReadRing?>(arrayOfNulls(STRIPE_COUNT))

    // A bit for each ring that exists
    private val created = AtomicLong(0)

    // A bit for each ring that holds a batch which no pass took yet
    private val flags = AtomicLongArray(FLAGS_LENGTH)

    private val signals = AtomicIntArray(SIGNALS_LENGTH)

    init {
        signals.storeAt(LEADER, NO_LEADER)
        signals.storeAt(GAP, BATCH)
    }

    /**
     * Whether a ring may hold reads. It is `false` until a thread notes its first read.
     */
    val mayHoldReads: Boolean
        get() = created.load() != 0L

    /**
     * Notes a read of the entry at [index]. Returns `true` when the calling thread should take
     * the lock of the policy if it is free, then call [lead] and [drain].
     */
    fun offer(index: Int): Boolean {
        val stripe = currentStripe()
        val ring = rings.loadAt(stripe) ?: newRing(stripe)
        val own = ring.own
        val shown = ring.shown
        val tail = own[OWN_TAIL]
        shown.lazySet(FIRST_SLOT + (tail and RING_MASK), index)
        shown.lazySet(TAIL, tail + 1)
        own[OWN_TAIL] = tail + 1

        // The rest once in a batch, so that a read loads nothing that another thread writes
        if ((tail + 1) and (BATCH - 1) != 0) {
            return false
        }

        val held = tail + 1 - shown.get(HEAD)

        // A pass emptied the ring during this batch
        if (held < BATCH) {
            return false
        }

        // A batch waits, which any pass takes from now on
        flag(1L shl stripe)
        val leader = signals.loadAt(LEADER)
        val gap = signals.loadAt(GAP)

        // Another thread waits twice as long, so that the one in charge comes first while it
        // reads
        return held >= if (leader == stripe || leader == NO_LEADER) gap else 2 * gap
    }

    /**
     * Puts the calling thread in charge of emptying the log. Only under the lock of the policy.
     */
    fun lead() {
        val stripe = currentStripe()

        if (signals.loadAt(LEADER) != stripe) {
            signals.storeAt(LEADER, stripe)
        }
    }

    /**
     * Takes reads out of the rings and passes the index of each one to [action], in the order
     * of the reads for each ring. Only under the lock of the policy.
     *
     * It empties the ring of the calling thread and the rings that hold a batch. With [all], it
     * empties every ring.
     *
     * An index may be out of date: its entry may have left the table, and another one may have
     * taken its place.
     */
    inline fun drain(all: Boolean, action: (ring: IntCells, head: Int, tail: Int) -> Unit) {
        val own = currentStripe()
        var bits = if (all) created.load() else 1L shl own

        if (flags.loadAt(FLAGS) != 0L) {
            bits = bits or flags.exchangeAt(FLAGS, 0)
        }

        var others = 0

        while (bits != 0L) {
            val stripe = bits.countTrailingZeroBits()
            bits = bits and (bits - 1)
            val shown = rings.loadAt(stripe)?.shown ?: continue
            val tail = shown.get(TAIL)
            var head = shown.get(HEAD)

            if (head == tail) {
                continue
            }

            // A ring that was written all around holds its latest reads only. Two threads that
            // share a ring may also have moved its count backward.
            if (tail - head !in 0..RING_SIZE) {
                head = tail - RING_SIZE
            }

            shown.lazySet(HEAD, tail)

            if (stripe != own) {
                others += tail - head
            }

            action(shown, head, tail)
        }

        // The more reads the thread in charge applies for the others, the longer it waits
        // before its next pass. So it spends a bounded share of its time on their reads.
        if (signals.loadAt(LEADER) == own) {
            val gap = BATCH + RESTRAINT * others

            if (signals.loadAt(GAP) != gap) {
                signals.storeAt(GAP, gap)
            }
        }
    }

    /**
     * Passes to [action] the index of each read that [ring] holds from [head] to [tail], in the
     * order of the reads.
     */
    inline fun forEach(ring: IntCells, head: Int, tail: Int, action: (index: Int) -> Unit) {
        var at = head

        while (at != tail) {
            action(ring.get(FIRST_SLOT + (at and RING_MASK)))
            at++
        }
    }

    private fun flag(bit: Long) {
        while (true) {
            val bits = flags.loadAt(FLAGS)

            if (bits and bit != 0L || flags.compareAndSetAt(FLAGS, bits, bits or bit)) {
                return
            }
        }
    }

    private fun newRing(stripe: Int): ReadRing {
        // What an empty slot holds is read, not taken for null. On JS it is undefined, which a
        // compare-and-set that expects null takes for another value.
        val empty = rings.loadAt(stripe)

        if (empty != null) {
            return empty
        }

        val ring = ReadRing()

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
 * A ring of reads, in two arrays. Unused cells surround what is written in each of them, so that
 * no two threads write the same cache line.
 */
internal class ReadRing {

    /**
     * What the other threads read: the counts of the ring and its reads. The thread of the ring
     * only stores its reads and their count there, and the thread that empties the ring stores
     * how many it took.
     */
    val shown = IntCells(SHOWN_LENGTH)

    /**
     * What the thread of the ring keeps for itself, as a plain number. Reading back a number
     * that it just stored in [shown] would make it wait for that store.
     */
    val own = IntArray(OWN_LENGTH)
}
