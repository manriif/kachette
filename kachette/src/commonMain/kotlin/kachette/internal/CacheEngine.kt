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

import kachette.BoundedMemoryCache
import kachette.ReleaseCause
import koncurrent.locks.ReentrantLock
import koncurrent.locks.withLock
import kotlin.concurrent.Volatile
import kotlin.concurrent.atomics.AtomicInt
import kotlin.concurrent.atomics.AtomicReference
import kotlin.concurrent.atomics.decrementAndFetch
import kotlin.concurrent.atomics.incrementAndFetch
import kotlin.time.Duration
import kotlin.time.Duration.Companion.nanoseconds
import kotlin.time.TimeMark
import kotlin.time.TimeSource

private const val CLOSED_MESSAGE = "The cache is closed"

private const val RECURSION_MESSAGE =
    "The computation of the value of a key must not update that key"

// How many times a thread that needs the lock tries to take it before it sleeps. A pass is
// short, so the lock is free within that time, unless the thread that holds it lost its
// processor.
private const val LOCK_TRIES = 1024

// How many writes of a thread wait together before the thread applies them
private const val WRITE_BATCH = 16

// An entry may wait in the log when it weighs this many times less than the capacity, as a power
// of two. So what waits never weighs much against the capacity.
private const val LIGHT_SHIFT = 10

// One pass in this many empties every ring of the logs, for what waits there in less than a
// batch. A power of two.
private const val FULL_PASS_PERIOD = 16

// How many indexes the cache looks at to tell when the next entry expires
private const val EXPIRY_LOOKS = 1024

/**
 * The implementation of the built-in caches. A subclass is the policy of one cache: it follows
 * the life of the entries through the hooks of this class, and picks the entry to evict.
 *
 * A concurrent map holds the entries, and tells alone what the cache contains. Threads read it
 * and write it without any lock of the cache. What changes one entry runs under the monitor of
 * that entry: a new value, or its retirement, which makes one thread tell the listener.
 *
 * The policy follows the map. One lock guards it. It keeps the entries that it holds in a table,
 * and knows each one by its index there, so its lists are arrays of numbers. It learns what the
 * threads did in two ways. A thread that finds the lock free applies its write itself. A thread
 * that finds it taken notes its entry in a log, and applies it later with its next writes, as a
 * batch. Reads are always noted, in a log that may lose some while several threads read.
 *
 * Under the lock, the policy only picks the entries that leave. The thread takes them out of
 * the map and tells the listener once it has released the lock, before its call returns.
 *
 * @param accessOrder the order of the accesses that the policy evicts from, if any
 * @param countsReads whether the policy counts the reads, without an order of the accesses
 * @param marksUses whether a use marks its entry, for a policy that looks at the marks
 */
internal abstract class CacheEngine<K : Any, V : Any>(
    settings: Settings<K, V>,
    private val accessOrder: IndexList? = null,
    private val countsReads: Boolean = false,
    private val marksUses: Boolean = false,
) : BoundedMemoryCache<K, V> {

    override val capacity: Long = settings.capacity

    // The most that an entry may weigh to wait in the log of the writes
    private val light = capacity ushr LIGHT_SHIFT

    private val weightOf = settings.weightOf
    private val onRelease = settings.onRelease
    private val timeToLive = settings.timeToLive
    private val timeToIdle = settings.timeToIdle
    private val expiresAfterWrite = timeToLive != Long.MAX_VALUE
    private val expiresAfterAccess = timeToIdle != Long.MAX_VALUE
    private val expires = expiresAfterWrite || expiresAfterAccess

    // The shortest time that an entry lives for after a write
    private val life = minOf(timeToLive, timeToIdle)

    // The mark of a time source that the caller chose. The default one is read without a mark.
    private val start: TimeMark? =
        settings.timeSource.takeUnless { it === TimeSource.Monotonic }?.markNow()

    private val origin = monotonicNanos()

    private val entries = EntryMap<K, V>()
    private val lock = ReentrantLock()

    // The writes of the threads that found the lock taken. The first of them creates it.
    private val writes = AtomicReference<WriteLog<Entry<K, V>>?>(null)

    // The lock guards the objects below. What changes under it is in them, not in this object,
    // whose fields every thread reads at each call.

    private val table = EntryTable<K, V>()
    private val leaving = Departures<K, V>()

    // When each index of the table expires at the earliest
    private val deadlines: Deadlines? = if (expires) Deadlines() else null

    // The reads, for a policy that orders or counts them
    private val reads: ReadLog? = if (accessOrder != null || countsReads) ReadLog() else null

    @Volatile
    private var closed = false

    // After a back-off: the limit that it set, when, and the time that the limit takes to grow
    // back to the capacity. No time means no back-off. The lock guards them.
    private var floor = 0L
    private var backedOffAt = 0L
    private var recovery = 0L

    override val size: Int
        get() = locked {
            maintain(now(), all = true)
            table.count
        }

    override val weight: Long
        get() = locked {
            maintain(now(), all = true)
            table.weight
        }

    override val limit: Long
        get() = locked { limitAt(elapsed()) }

    ///////////////////////////////////////////////////////////////////////////
    // Policy
    ///////////////////////////////////////////////////////////////////////////

    /**
     * Called under the lock when the entry at [index] joins the policy, once the orders of the
     * cache hold it.
     */
    protected open fun onInsert(index: Int) {}

    /**
     * Called under the lock when the entry at [index] got a new value, before the orders of the
     * cache move it.
     */
    protected open fun onWrite(index: Int) {}

    /**
     * Called under the lock for a read of the entry at [index] that the log kept, when the
     * policy counts the reads.
     */
    protected open fun onRead(index: Int) {}

    /**
     * Called under the lock when the entry at [index] leaves the policy, while the orders of the
     * cache still hold it.
     */
    protected open fun onRemove(index: Int) {}

    /**
     * Called under the lock when the table of the entries gets [size] indexes, for the policy to
     * give as many to its own lists. A table only loses indexes once it is empty.
     */
    protected open fun onResize(size: Int) {}

    /**
     * Returns the index of the next entry to evict, which must not be [excluded], or 0 if there
     * is none. [excluded] is the index of the entry that was just written, or 0.
     */
    protected open fun victim(excluded: Int): Int = 0

    /**
     * Returns the entry at [index], which the policy holds. Only under the lock.
     */
    protected fun entryAt(index: Int): Entry<K, V> = table.entryAt(index)

    ///////////////////////////////////////////////////////////////////////////
    // Reads
    ///////////////////////////////////////////////////////////////////////////

    override fun get(key: K): V? {
        val entry = entries[key] ?: return null
        return read(entry)
    }

    override fun containsKey(key: K): Boolean {
        val entry = entries[key] ?: return false
        return !closed && !(expires && isExpired(entry, elapsed())) && entry.value != null
    }

    override fun toMap(): Map<K, V> {
        val map = LinkedHashMap<K, V>()

        if (closed) {
            return map
        }

        val now = now()

        // The writes that wait are applied first, so that the copy holds what the cache may hold
        locked { maintain(now, all = true) }

        // A table that grows meanwhile may hide entries, so the copy then starts again
        do {
            map.clear()

            val complete = entries.forEach { entry ->
                val value = entry.value

                if (value != null && !entry.retired && !(expires && isExpired(entry, now))) {
                    map[entry.key] = value
                }
            }
        } while (!complete)

        return map
    }

    // Returns the value that entry gives to a read, which the policy then hears of.
    //
    // It is inline, as use is: Kotlin/Native keeps them as calls otherwise, which a read pays.
    @Suppress("NOTHING_TO_INLINE")
    private inline fun read(entry: Entry<K, V>): V? {
        // A write that started before the cache closed may still have its entry in the map
        if (closed) {
            return null
        }

        var now = 0L

        if (expires) {
            now = elapsed()

            if (isExpired(entry, now)) {
                if (entry.value != null && lock.tryLock()) {
                    conclude(pass(null, now, null))
                }

                return null
            }
        }

        val value = entry.value ?: return null

        if (expiresAfterAccess) {
            touch(entry, now)
        }

        conclude(use(entry, now, null))
        return value
    }

    // Tells the policy of a use of entry. Returns what the listener threw so far.
    @Suppress("NOTHING_TO_INLINE")
    private inline fun use(entry: Entry<K, V>, now: Long, failure: Throwable?): Throwable? {
        // A marked entry is only read, so that the threads that read it do not slow each other
        if (marksUses && !entry.marked) {
            entry.marked = true
        }

        val log = reads ?: return failure
        val index = entry.index

        // Nothing more when the policy does not hold the entry yet, when it is not time to
        // empty the log, or when another thread holds the lock
        if (index == 0 || !log.offer(index) || !lock.tryLock()) {
            return failure
        }

        log.lead()
        return pass(null, now, failure)
    }

    ///////////////////////////////////////////////////////////////////////////
    // Writes
    ///////////////////////////////////////////////////////////////////////////

    override fun getOrPut(key: K, defaultValue: () -> V): V {
        val entry = entries[key]

        if (entry != null) {
            val value = read(entry)

            if (value != null) {
                return value
            }
        }

        return compute(key, defaultValue)
    }

    @IgnorableReturnValue
    override fun put(key: K, value: V): V? {
        val weight = weigh(key, value)

        if (weight > capacity) {
            return putOverweight(key, value)
        }

        var created: Entry<K, V>? = null
        var failure: Throwable? = null

        while (true) {
            check(!closed) { CLOSED_MESSAGE }

            // Before the monitor of an entry, under which no code of the caller runs. A time
            // source is such code.
            val now = now()
            val prior = entries[key]

            if (prior == null) {
                val entry = created ?: newEntry(key).also { created = it }
                fill(entry, value, weight, now)

                if (entries.putIfAbsent(entry) == null) {
                    conclude(afterInsert(entry, now, failure))
                    return null
                }

                continue
            }

            var previous: V? = null
            var previousWeight = 0
            var expired = false

            val alive = exclusively(prior) {
                if (prior.retired) {
                    false
                } else {
                    previous = prior.value

                    // An entry without a value is left to the thread that computes it
                    if (previous != null) {
                        if (expires && isExpired(prior, now)) {
                            // An expired entry leaves, and the value arrives in a new one
                            prior.retired = true
                            expired = true
                        } else {
                            previousWeight = prior.weight

                            // The times come before the value. So once a read has found the
                            // value, every read finds its times.
                            if (expires) {
                                stamp(prior, now)
                            }

                            prior.value = value

                            if (weight != previousWeight) {
                                prior.weight = weight
                            }
                        }
                    }

                    true
                }
            }

            if (!alive) {
                // Another thread retired the entry, and may not have taken it out of the map yet
                entries.remove(prior)
                continue
            }

            val replaced = previous

            if (replaced == null) {
                await(prior)
                continue
            }

            if (expired) {
                entries.remove(prior)
                failure = afterWrite(prior, now, release(key, replaced, Expired, failure))
                continue
            }

            failure = release(key, replaced, Replaced, failure)

            // A value of the same weight is only a use. The times of the entry are all that
            // its expiry needs.
            if (weight != previousWeight) {
                conclude(afterWrite(prior, now, failure))
            } else {
                conclude(use(prior, now, failure))
            }

            return replaced
        }
    }

    @IgnorableReturnValue
    override fun remove(key: K): V? {
        val entry = detach(key) ?: return null
        val value = entry.value ?: return null
        val now = now()
        val expired = expires && isExpired(entry, now)
        val failure = release(key, value, if (expired) Expired else Removed, null)
        conclude(afterWrite(entry, now, failure))
        return if (expired) null else value
    }

    override fun clear() {
        locked(Removed) {
            maintain(now(), all = true)

            // Every entry of the map leaves, and is retired once the lock is released. The
            // table only grows under the lock, so none is missed.
            val _ = entries.forEach { entry ->
                val index = entry.index

                if (table.holds(index, entry)) {
                    unlink(index)
                }

                leaving.add(entry)
            }
        }
    }

    @IgnorableReturnValue
    override fun removeExpired(): Duration {
        if (!expires || closed) {
            return Duration.INFINITE
        }

        return locked {
            val now = elapsed()
            maintain(now, all = true)
            untilNextExpiry(now)
        }
    }

    override fun backOff(share: Double, recovery: Duration) {
        require(share in 0.0..1.0) { "The share to keep must be between 0 and 1, got $share" }
        require(!recovery.isNegative()) { "The recovery must not be negative, got $recovery" }

        if (share == 1.0) {
            return
        }

        locked {
            val now = elapsed()

            // First, so that the share is one of what the cache may hold, not of the writes that
            // other threads logged beyond it
            maintain(now, all = true)
            var target = (table.weight * share).toLong()

            if (recovery.isPositive()) {
                floor = (limitAt(now) * share).toLong()
                backedOffAt = now
                this.recovery = recovery.inWholeNanoseconds
                target = minOf(target, floor)
            }

            while (table.weight > target) {
                val victim = victim(0)

                if (victim == 0) {
                    break
                }

                evict(victim)
            }
        }
    }

    override fun close() {
        closed = true
        clear()
    }

    // Computes the value of a key that has none, unless another thread gives it one meanwhile
    private fun compute(key: K, defaultValue: () -> V): V {
        val pending = newEntry(key)
        pending.owner = currentThreadId()

        while (true) {
            check(!closed) { CLOSED_MESSAGE }
            val prior = entries.putIfAbsent(pending) ?: break

            if (prior.retired) {
                entries.remove(prior)
                continue
            }

            val value = read(prior)

            if (value != null) {
                return value
            }

            if (prior.value == null) {
                await(prior)
            } else if (expires) {
                expire(prior, elapsed())
            }
        }

        val value: V
        val weight: Int

        try {
            value = defaultValue()
            weight = weigh(key, value)
        } catch (throwable: Throwable) {
            abandon(pending)
            throw throwable
        }

        if (weight > capacity) {
            // A value that can never fit leaves at once
            abandon(pending)
            conclude(release(key, value, Evicted, null))
            return value
        }

        val now = now()

        val stored = exclusively(pending) {
            if (pending.retired) {
                false
            } else {
                fill(pending, value, weight, now)
                true
            }
        }

        wake()

        // A clear or a close let the key go meanwhile, so the cache does not keep the value
        if (stored) {
            conclude(afterInsert(pending, now, null))
        } else {
            conclude(release(key, value, Removed, null))
        }

        return value
    }

    // Gives entry its first value. The times come first, since a thread that reads without a
    // lock looks at them before the value. The weight comes last, since it takes the place of
    // the owner.
    private fun fill(entry: Entry<K, V>, value: V, weight: Int, now: Long) {
        if (expires) {
            stamp(entry, now)
        }

        entry.value = value
        entry.weight = weight
    }

    // Tells the policy of an entry that just joined the map, which leaves at once if the cache
    // closed meanwhile. Returns what the listener threw so far.
    private fun afterInsert(entry: Entry<K, V>, now: Long, failure: Throwable?): Throwable? {
        var failures = failure

        // A close that came before this read missed the entry. The policy still hears of it:
        // another write of the key may have made it hold the entry.
        if (closed && retire(entry)) {
            entries.remove(entry)
            failures = release(entry.key, entry.value, Removed, failures)
        }

        return afterWrite(entry, now, failures)
    }

    // A value heavier than the capacity leaves at once, and takes the place of the previous one
    private fun putOverweight(key: K, value: V): V? {
        check(!closed) { CLOSED_MESSAGE }
        val entry = detach(key)
        var previous: V? = null
        var failure: Throwable? = null

        if (entry != null) {
            val now = now()
            val expired = expires && isExpired(entry, now)
            val replaced = entry.value
            failure = release(key, replaced, if (expired) Expired else Replaced, null)
            failure = afterWrite(entry, now, failure)
            previous = if (expired) null else replaced
        }

        conclude(release(key, value, Evicted, failure))
        return previous
    }

    // Retires the entry of key and takes it out of the map, once it has a value. Returns null
    // if the key has no entry.
    private fun detach(key: K): Entry<K, V>? {
        while (true) {
            val prior = entries[key] ?: return null
            var computing = false

            val claimed = exclusively(prior) {
                if (prior.retired) {
                    false
                } else if (prior.value == null) {
                    computing = true
                    false
                } else {
                    prior.retired = true
                    true
                }
            }

            if (computing) {
                await(prior)
                continue
            }

            // Its own entry, or the one that another thread retired and still has to take out
            entries.remove(prior)

            if (claimed) {
                return prior
            }
        }
    }

    // Removes entry if it has expired and no other thread removed it
    private fun expire(entry: Entry<K, V>, now: Long) {
        val claimed = exclusively(entry) {
            if (entry.retired || entry.value == null || !isExpired(entry, now)) {
                false
            } else {
                entry.retired = true
                true
            }
        }

        if (claimed) {
            entries.remove(entry)
            conclude(afterWrite(entry, now, release(entry.key, entry.value, Expired, null)))
        }
    }

    // Gives up the computation of the value of pending, whose key gets none
    private fun abandon(pending: Entry<K, V>) {
        if (retire(pending)) {
            entries.remove(pending)
        }

        wake()
    }

    // Returns whether this thread is the one that retired entry
    private fun retire(entry: Entry<K, V>): Boolean = exclusively(entry) {
        if (entry.retired) {
            false
        } else {
            entry.retired = true
            true
        }
    }

    private fun weigh(key: K, value: V): Int {
        val weight = weightOf(key, value)
        require(weight >= 0) { "The weight of an entry must not be negative, got $weight" }
        return weight
    }

    ///////////////////////////////////////////////////////////////////////////
    // Computations
    ///////////////////////////////////////////////////////////////////////////

    // Waits until another thread has computed the value of pending, or given it up
    private fun await(pending: Entry<K, V>) {
        // The owner is read first: the weight of the value takes its place, after the value
        val owned = pending.owner == currentThreadId()

        // Waiting for itself would never end
        check(!owned || pending.value != null || pending.retired) { RECURSION_MESSAGE }
        val _ = Waiting.incrementAndFetch()

        try {
            Computations.withLock {
                while (pending.value == null && !pending.retired) {
                    Computed.await()
                }
            }
        } finally {
            val _ = Waiting.decrementAndFetch()
        }
    }

    // Wakes the threads that wait for a value, after one was computed or given up
    private fun wake() {
        if (Waiting.load() != 0) {
            Computations.withLock { Computed.signalAll() }
        }
    }

    ///////////////////////////////////////////////////////////////////////////
    // Lock
    ///////////////////////////////////////////////////////////////////////////

    // Tells the policy that written changed. Returns what the listener threw so far.
    //
    // The thread applies the write itself when the lock is free and no write of its own waits.
    // Otherwise the write waits in the log, after the previous ones of the thread, which applies
    // them together once they make a batch. So while threads compete, each of them takes the
    // lock once for many writes, and applies entries that its own processor already holds.
    private fun afterWrite(written: Entry<K, V>, now: Long, failure: Throwable?): Throwable? {
        val log = writes.load()

        if ((log == null || log.held == 0) && lock.tryLock()) {
            return pass(written, now, failure)
        }

        // A heavy entry never waits: the cache would hold too much beyond its capacity meanwhile
        if (written.weight <= light) {
            val held = (log ?: newWriteLog()).offer(written)

            if (held != 0) {
                // The lock is tried at each write from the batch on, until the ring is full
                if (held < WRITE_BATCH || !lock.tryLock()) {
                    return failure
                }

                return pass(null, now, failure)
            }
        }

        lockPatiently()
        return pass(written, now, failure)
    }

    // Holding the lock: brings the policy up to date, then releases the lock. Returns what the
    // listener threw so far.
    private fun pass(written: Entry<K, V>?, now: Long, failure: Throwable?): Throwable? {
        var failures = failure

        try {
            maintain(now, written)
        } finally {
            failures = unlock(Evicted, failures)
        }

        return failures
    }

    // Runs action under the lock, waiting for it if needed. cause is why the entries that
    // action lets go leave, unless they expired.
    private inline fun <R> locked(cause: ReleaseCause = Evicted, action: () -> R): R {
        lockPatiently()
        val result: R

        @Suppress("VariableInitializerIsRedundant")
        var failure: Throwable? = null

        try {
            result = action()
        } finally {
            failure = unlock(cause, null)
        }

        conclude(failure)
        return result
    }

    // Takes the lock, which another thread most likely holds
    private fun lockPatiently() {
        var tries = LOCK_TRIES

        while (!lock.tryLock()) {
            if (--tries == 0) {
                lock.lock()
                return
            }
        }
    }

    // Releases the lock, then takes out of the map the entries that the policy let go, and
    // tells the listener. Returns what it threw so far.
    private fun unlock(cause: ReleaseCause, failure: Throwable?): Throwable? {
        val first = leaving.first

        if (first == null) {
            lock.unlock()
            return failure
        }

        val others = leaving.others
        var expired = leaving.expired
        leaving.clear()
        lock.unlock()
        var failures = depart(first, expired-- > 0, cause, failure)

        if (others != null) {
            for (other in others) {
                // The array is filled from its start
                val entry = other ?: break
                failures = depart(entry, expired-- > 0, cause, failures)
            }
        }

        return failures
    }

    // Takes out of the map an entry that the policy let go, and tells the listener. Returns
    // what it threw so far.
    //
    // The sweep retired an expired entry, since it had to check its times. Any other entry is
    // retired here, out of the lock: reading an entry that another processor wrote is what
    // costs the most in an eviction.
    private fun depart(
        entry: Entry<K, V>,
        swept: Boolean,
        cause: ReleaseCause,
        failure: Throwable?,
    ): Throwable? {
        // An entry that another thread retired is told to the listener by that thread
        if (!swept && !retire(entry)) {
            return failure
        }

        entries.remove(entry)
        val value = entry.value

        if (value == null) {
            // A thread was computing the value, which the cache no longer waits for
            wake()
            return failure
        }

        return release(entry.key, value, if (swept) Expired else cause, failure)
    }

    // Ends a call: throws what the listener threw, if anything
    private fun conclude(failure: Throwable?) {
        if (failure != null) {
            throw failure
        }
    }

    // Tells the listener that a value left, if there is one of each. Returns what it threw so
    // far: its first failure, with the next ones suppressed.
    private fun release(key: K, value: V?, cause: ReleaseCause, failure: Throwable?): Throwable? {
        val listener = onRelease

        if (listener == null || value == null) {
            return failure
        }

        try {
            listener(key, value, cause)
        } catch (throwable: Throwable) {
            if (failure == null) {
                return throwable
            }

            failure.addSuppressed(throwable)
        }

        return failure
    }

    private fun newWriteLog(): WriteLog<Entry<K, V>> {
        val log = WriteLog<Entry<K, V>>()
        return if (writes.compareAndSet(null, log)) log else writes.load()!!
    }

    ///////////////////////////////////////////////////////////////////////////
    // Under the lock
    ///////////////////////////////////////////////////////////////////////////

    // Brings the policy up to date with the logs and with written, if any, and lets go of the
    // expired entries.
    //
    // Each write makes room at once. So its entry takes the place that the evicted one just left
    // in the tables of the policy, which the processor of the thread still holds.
    //
    // A pass applies what its own thread noted, and the reads of the other threads by batches.
    // With all, and once in a few passes anyway, it empties every ring of the logs, so that
    // nothing waits there for a thread that stopped.
    private fun maintain(now: Long, written: Entry<K, V>? = null, all: Boolean = false) {
        applyLogs(all || ++table.passes and (FULL_PASS_PERIOD - 1) == 0, now)

        if (written != null) {
            makeRoom(reconcile(written), now)
        }

        if (expires) {
            sweep(now)
            leaving.swept = false
        }
    }

    // Each log is applied by a function of its own, which is only called once the log exists.
    // So a virtual machine compiles each loop when that loop runs, not when the cache gets its
    // first writes.
    private fun applyLogs(all: Boolean, now: Long) {
        val read = reads

        if (read != null && read.mayHoldReads) {
            applyReads(read, all)
        }

        val written = writes.load()

        if (written != null) {
            applyWrites(written, all, now)
        }
    }

    private fun applyReads(log: ReadLog, all: Boolean) {
        log.drain(all) { ring, head, tail -> applyRing(log, ring, head, tail) }
    }

    private fun applyRing(log: ReadLog, ring: IntCells, head: Int, tail: Int) {
        // Kotlin/Native loads a field again at each use, which the loop would pay for each read
        val table = table
        val order = accessOrder
        val counts = countsReads

        log.forEach(ring, head, tail) { index ->
            // The entry may have left since its read
            if (table.holds(index)) {
                if (counts) {
                    onRead(index)
                }

                order?.moveToLast(index)
            }
        }
    }

    private fun applyWrites(log: WriteLog<Entry<K, V>>, all: Boolean, now: Long) {
        log.drain(all) { makeRoom(reconcile(it), now) }
    }

    // Brings the policy up to date with entry, whatever happened to it. Returns the index of
    // the entry, or 0 when the policy does not hold it.
    private fun reconcile(entry: Entry<K, V>): Int {
        var index = entry.index

        // The policy lets an entry go without telling it, so its index only counts while the
        // table holds it there
        val held = index != 0 && table.holds(index, entry)

        if (entry.retired) {
            if (held) {
                unlink(index)
            }

            return 0
        }

        val weight = entry.weight

        if (held) {
            table.reweigh(index, weight)
            onWrite(index)
            moveToLast(index)
            return index
        }

        // The policy let the entry go, and the thread that did is about to retire it
        if (index != 0) {
            return 0
        }

        if (table.isFull) {
            resize(nextSize(table.size))
        }

        index = table.add(entry, weight)
        entry.index = index
        val deadlines = deadlines

        // An index that the table gives for the first time gets its time. Any other one has a
        // time already, which is the one of an entry that came before.
        if (deadlines != null && index > deadlines.count) {
            deadlines.add(index, deadlineOf(entry))
        }

        accessOrder?.addLast(index)
        onInsert(index)

        // The map has no count of its own: the policy tells when its table gets crowded
        if (table.count > entries.threshold) {
            entries.grow()
        }

        return index
    }

    // Moves an entry that is written again. It is a call, where applyReads has its own copy of
    // the function of the list: with a second copy, reconcile is too large for a JVM to merge
    // it into a pass, and every write pays for the call.
    private fun moveToLast(index: Int) {
        accessOrder?.moveToLast(index)
    }

    private fun unlink(index: Int) {
        onRemove(index)
        accessOrder?.remove(index)
        table.remove(index)

        if (table.count == 0) {
            // The table gives its indexes from the start again
            deadlines?.clear()

            // An empty cache gives back what its tables took
            if (table.size > INITIAL_SLOTS) {
                resize(INITIAL_SLOTS)
            }
        }
    }

    private fun resize(size: Int) {
        table.resize(size)
        deadlines?.resize(size)
        accessOrder?.links?.resize(size)
        onResize(size)
    }

    // Lets go of entries until the others weigh no more than the limit. written is the index of
    // the entry that was just written, which stays, or 0.
    private fun makeRoom(written: Int, now: Long) {
        var limit = capacity

        if (recovery != 0L) {
            limit = limitAt(elapsed())

            // After a back-off, the written entry may weigh more than the limit by itself. It
            // then leaves alone, as a value heavier than the capacity does.
            if (table.holds(written) && table.weightAt(written) > limit) {
                evict(written)
            }
        }

        while (table.weight > limit) {
            // The expired entries leave before any other one. Once is enough for a pass.
            if (expires && !leaving.swept) {
                leaving.swept = true
                sweep(now)
                continue
            }

            val victim = victim(written)

            if (victim == 0) {
                return
            }

            evict(victim)
        }
    }

    // Lets go of the entry at index, without reading it: it is retired once the lock is released
    private fun evict(index: Int) {
        leaving.add(table.entryAt(index))
        unlink(index)
    }

    // The most that the entries may weigh at now: the capacity, or less after a back-off
    private fun limitAt(now: Long): Long {
        if (recovery == 0L) {
            return capacity
        }

        val elapsed = now - backedOffAt

        if (elapsed >= recovery) {
            recovery = 0
            return capacity
        }

        return floor + ((capacity - floor) * (elapsed.toDouble() / recovery)).toLong()
    }

    ///////////////////////////////////////////////////////////////////////////
    // Expiry
    ///////////////////////////////////////////////////////////////////////////

    private fun elapsed(): Long {
        val start = start ?: return monotonicNanos() - origin
        return start.elapsedNow().inWholeNanoseconds
    }

    // Without expiry, the entries need no time
    private fun now(): Long = if (expires) elapsed() else 0

    // An entry has the times that its cache needs
    private fun newEntry(key: K): Entry<K, V> = when {
        !expires -> PlainEntry(key)
        expiresAfterWrite && expiresAfterAccess -> TwiceTimedEntry(key)
        else -> TimedEntry(key)
    }

    // Gives entry the times of a write
    private fun stamp(entry: Entry<K, V>, now: Long) {
        when (entry) {
            is PlainEntry -> {}

            is TwiceTimedEntry -> {
                entry.time = now
                entry.accessTime = now
            }

            is TimedEntry -> entry.time = now
        }
    }

    // Gives entry the time of a read, in a cache with a time to idle
    private fun touch(entry: Entry<K, V>, now: Long) {
        when (entry) {
            is PlainEntry -> {}
            is TwiceTimedEntry -> entry.accessTime = now
            is TimedEntry -> entry.time = now
        }
    }

    private fun isExpired(entry: Entry<K, V>, now: Long): Boolean = when (entry) {
        is PlainEntry -> false

        is TwiceTimedEntry -> {
            now - entry.time >= timeToLive || now - entry.accessTime >= timeToIdle
        }

        is TimedEntry -> now - entry.time >= life
    }

    // When entry expires, unless a read or a write renews it first
    private fun deadlineOf(entry: Entry<K, V>): Long = when (entry) {
        is PlainEntry -> Long.MAX_VALUE

        is TwiceTimedEntry -> {
            minOf(later(entry.time, timeToLive), later(entry.accessTime, timeToIdle))
        }

        is TimedEntry -> later(entry.time, life)
    }

    // The time that comes a duration after time. Centuries would take it past the last number.
    private fun later(time: Long, duration: Long): Long {
        return if (duration > Long.MAX_VALUE - time) Long.MAX_VALUE else time + duration
    }

    // Under the lock: lets go of the expired entries.
    //
    // A read or a write renews an entry without the policy, so the time of an index may be
    // earlier than the one of its entry. An index whose time has come is only worth a look.
    private fun sweep(now: Long) {
        val deadlines = deadlines ?: return

        while (deadlines.firstTime <= now) {
            val index = deadlines.first

            if (!table.holds(index)) {
                // No entry that takes the index from now on expires before this. A cache whose
                // entries live for no time still has to move on to the next index.
                deadlines.postpone(later(now, maxOf(life, 1)))
                continue
            }

            val entry = table.entryAt(index)

            // A write may give the entry a new value at this moment, which it must keep
            val claimed = isExpired(entry, now) && exclusively(entry) {
                if (entry.retired || !isExpired(entry, now)) {
                    false
                } else {
                    entry.retired = true
                    true
                }
            }

            if (claimed) {
                unlink(index)
                leaving.addExpired(entry)
            } else if (entry.retired) {
                unlink(index)
            } else {
                // The entry was renewed since the policy last looked at it
                deadlines.postpone(deadlineOf(entry))
            }
        }
    }

    // Under the lock, after a sweep. An entry written or read from now on lives for the whole
    // time, never less.
    //
    // The first time may be earlier than the one of its entry. A few looks tell the real one in
    // most cases. After many renewals, the answer stays the earliest time that the policy
    // knows, which is sooner than the next expiry.
    private fun untilNextExpiry(now: Long): Duration {
        val deadlines = deadlines ?: return Duration.INFINITE

        if (table.count == 0) {
            // An empty cache whose entries live for no time has nothing to wait for
            return if (life == 0L) Duration.INFINITE else life.nanoseconds
        }

        repeat(EXPIRY_LOOKS) {
            val index = deadlines.first
            val time = deadlines.firstTime

            val real = if (table.holds(index)) {
                deadlineOf(table.entryAt(index))
            } else {
                later(now, maxOf(life, 1))
            }

            if (real <= time) {
                return (time - now).nanoseconds
            }

            deadlines.postpone(real)
        }

        return (deadlines.firstTime - now).nanoseconds
    }
}

///////////////////////////////////////////////////////////////////////////
// Computations
///////////////////////////////////////////////////////////////////////////

// The threads that wait for a value that another thread computes share one lock and one
// condition for all the caches, since such waits are rare. So a cache holds nothing for them.

private val Computations = ReentrantLock()
private val Computed = Computations.newCondition()
private val Waiting = AtomicInt(0)
