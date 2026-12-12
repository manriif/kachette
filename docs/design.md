# Design

How Kachette is built, and why. The [README](../README.md) tells how to use it, and
[Things to know](things-to-know.md) what to keep in mind when using it.

Every built-in cache is a thin public class over one engine, `CacheEngine`, in
`kachette.internal`. The engine holds the entries, their expiry, the computations of `getOrPut`
and the listener. A subclass of it is the eviction policy of one cache. The module
`kachette-pressure` adds the responses to the memory pressure, as
[Memory pressure](#memory-pressure) tells.

| Class | Engine | Order that it evicts from | Victim | What a read does |
|---|---|---|---|---|
| `FifoMemoryCache` | `FifoEngine` | The arrivals | The oldest | Nothing |
| `LifoMemoryCache` | `LifoEngine` | The arrivals | The newest, before the one being written | Nothing |
| `LruMemoryCache` | `LruEngine` | The accesses | The oldest | Notes its entry in a log |
| `MruMemoryCache` | `MruEngine` | The accesses | The newest, before the one being written | Notes its entry in a log |
| `LfuMemoryCache` | `LfuEngine` | Buckets of uses | The oldest of the first bucket | Notes its entry in a log |
| `SieveMemoryCache` | `SieveEngine` | The arrivals, with a mark per entry | The first entry without a mark after the hand | Marks its entry |
| `ExpiringMemoryCache` | `ExpiringEngine` | None | None | Nothing |

No read takes a lock. With a time to idle, a read also stores its time in its entry, whatever
the cache.

## The engine

`CacheEngine` is an abstract class that implements `BoundedMemoryCache`. The public classes
delegate to it with `by`, since a public class cannot extend an internal one. It has three parts.

| Part | What it is | What guards it |
|---|---|---|
| The map | An `EntryMap`: a hash table whose bins are lists of the entries themselves | The first entry of each bin |
| The entries | The value of a key, its weight and the times that its cache needs | The monitor of each entry |
| The policy | The table of the entries that it holds, their orders, their deadlines, their count and their weight | One `ReentrantLock` |

The map alone tells what the cache contains. The policy follows it, a few writes behind at most
while several threads write. So a read never waits for the policy, and a write seldom does.

### The map

`EntryMap` is a hash table of the entries by key. Its bins are lists of the entries themselves,
linked by `Entry.next`. A `ConcurrentHashMap` wraps each value in a node of its own. Here a key
costs no object beside its entry, and a read goes from the table to the entry in one step. An
LRU cache reads 102 million entries per second on one thread, against 87 on the map of the JDK,
as [Benchmarks](benchmarks.md#the-table-of-the-entries) shows. The cost is a table that only the
engine can use, and that needs tests of its own. An LRU cache also writes 12% less on 4 threads,
where its threads wait more for the lock of the policy.

- **A read takes no lock.** It follows the entries of its bin and takes the value of the one
  that has its key, which is a volatile field. It writes nothing that other threads read, so any
  number of threads read at full speed.
- **A write locks the first entry of its bin,** with the monitor of that entry, as the map of
  the JDK locks the first node of a bin. It adds the first entry of an empty bin with one
  comparison, without any lock. A new entry goes at the end of its bin, so that the first one
  keeps standing for the lock. Writes of different bins never meet.
- **A write compares the keys before it takes the lock.** `putIfAbsent` goes through its bin as
  a read does. Under the lock, it only checks that the bin still ends with the last entry that
  it compared, and starts again otherwise. The bin then holds no entry that it did not compare.
  So no `equals` of a key runs under a lock, which [the monitors](#the-entries) ask for.
- **The table grows bin by bin, while the other threads read and write.** `grow` moves each bin
  under its lock to a table of twice the size. An entry of hash `MOVING` stands in the bin
  meanwhile, then one of hash `MOVED`. A thread that finds one goes on in the larger table,
  where the entries of the bin already are.
- **An entry keeps its place among those of its new bin.** So a link only ever skips entries,
  and a read that follows the links meanwhile always reaches the end. It may miss its key on
  the way. So a read that finds nothing checks that its bin still starts with the same entry,
  and starts again otherwise.
- **A removed entry keeps its link,** so that a read which stands on it goes on.
- **The map has no count.** The policy counts its entries, and calls `grow` under its lock once
  they pass three quarters of the bins. So a write updates no counter, and one thread at a time
  grows the table. The table starts with 16 bins and never shrinks, as the map of the JDK.

### The entries

An `Entry` holds its key and the hash of the key, its value, its weight, its link to the next
entry of its bin, and its index in the table of the policy. Threads change its value under its
monitor, with `exclusively`.

- **An entry only has the times that its cache needs.** `Entry` is a sealed class. A cache
  without expiry creates `PlainEntry`, which has no time. A cache with a time to live or a time
  to idle creates `TimedEntry`, which has the time when the entry last started its life over. A
  cache with both creates `TwiceTimedEntry`, which adds the time of the last access. A time is 8
  bytes, so a cache pays for none that it does not read. A cache with a capacity holds 65 bytes
  for an entry, against 81 with two times in each, as
  [Benchmarks](benchmarks.md#a-heap-of-deadlines) shows.
- **A write of a key that the cache holds changes its entry in place.** It takes the monitor,
  swaps the value, and gets the previous one to return. The map is not written, and nothing is
  allocated.
- **An entry leaves once, through its `retired` flag.** A thread that removes, evicts or expires
  an entry sets the flag under the monitor. Only one thread finds it unset. That thread takes the
  entry out of the map and tells the listener, so each value is released exactly once. A write
  that finds the flag set treats the key as missing.
- **A retired entry may stay in the map for a moment.** The threads that meet it there take it
  out themselves, instead of waiting for the thread that retired it.

The monitor is what each platform has.

| Platform | Monitor of an entry |
|---|---|
| JVM, Android | The monitor of the Java object, with `synchronized`. It costs an entry no field. |
| Native | One of 4 096 numbers, which the entries of all the caches share by their identity hash code |
| JS, Wasm | None, since they have one thread |

Kotlin/Native gives no monitor to an object. `Monitors` is an array of numbers, so that an entry
needs no field for its own. A thread takes a free monitor with one comparison, and frees it with
one store. A thread that finds it taken tries 128 times, then sleeps for 50 microseconds between
two tries, which leaves its processor to the thread that holds the monitor.

- **A number does less than a lock.** A lock knows its thread, counts how many times it came in,
  and wakes the threads that wait. What a thread does under a monitor is a few instructions long,
  and needs none of that. With 64 `ReentrantLock`, 8 threads write 16.8 million entries per
  second in an `ExpiringMemoryCache`, against 49.9 with the numbers, as
  [Benchmarks](benchmarks.md#monitors-made-of-numbers) shows.
- **4 096 monitors keep the threads apart.** Two entries seldom share a monitor, so the threads
  that write different entries seldom meet. [Benchmarks](benchmarks.md#measured-and-dropped) has
  the other counts and the other numbers of tries that were measured.
- **Threads that write one key share one monitor.** They wait for each other at each write,
  which is the worst case of a monitor. 2 to 8 such threads still write 1.3 to 2.6 times as much
  as with the locks, and none of them is left out, as
  [Benchmarks](benchmarks.md#monitors-made-of-numbers) shows.
- **No code of the caller runs under a monitor, and nothing there takes another monitor.** A
  number does not let its thread in twice: a thread that asks again for a monitor that it holds
  waits for itself. The `equals` of a key and a time source of the caller may call a cache,
  whose entry may share the monitor. So [the map](#the-map) compares the keys before its lock,
  and a write [reads the time](#expiry) before it looks for its entry. A monitor that knows its
  thread would let it in again, and costs a third more at each use.

### The policy

The policy keeps the entries that it holds in an `EntryTable`, and knows each one by its index
there. Its lists are `IndexList`: the two links of an entry are two numbers in an array of
`Links`, at the index of the entry. They are not references in the entry itself.

- **Moving an entry writes no reference.** A garbage collector tracks each reference that a
  thread stores in an object, at a cost that depends on the collector and on where the objects
  lie. A read of an LRU cache moves an entry, so it would pay that cost at each call. With the
  links in the entries, an LRU cache reads 26 million entries per second on one thread with G1
  and a heap of 1 GB, against 80 with the links in arrays, as
  [Benchmarks](benchmarks.md#lists-in-arrays) shows.
- **Moving an entry touches no entry.** The threads that read an entry keep it in the cache of
  their processor. A list through the entries would take it away from them at each move.
- **The arrays are dense.** The links of thousands of entries fit in the cache of the processor
  that moves them.
- **An index is 0 for no entry.** The index of an entry that leaves goes to the next one that
  joins. The table and the arrays start with 8 indexes. They return to 8 once the cache is
  empty, so a cleared cache gives their memory back.
- **A table has 24 indexes less than a power of two.** A full table grows to twice its size and
  24 indexes: 8, 40, 104, and so on. Each of its arrays then fits in a power of two of bytes
  with its header. The G1 collector of the JVM gives whole regions of its heap to an array of
  more than half a region, and the size of a region is a power of two. With arrays of a power of
  two of cells, an entry of a cache of a million entries takes 90 bytes with regions of 8 MB,
  against 73, as [Benchmarks](benchmarks.md#arrays-short-of-a-power-of-two) shows.

What a pass writes at each entry is in cells of arrays, between 32 unused cells: the counts of
the table, the two ends of each list, the entries that leave, and the hand of SIEVE. No field of
an object changes at each write.

- **The fields of the engine never change after its creation,** apart from `closed` and the
  limit of a back-off. Every thread reads them at each call. A field written at each eviction
  takes their cache line away from all the other threads, at each eviction.
- **The small objects of the policy do not change either.** A garbage collector moves the
  objects of a cache to their final place a few seconds after its creation, and puts the small
  ones next to each other. A table whose counts are fields may then share a cache line with the
  reference to the log of the writes, which every thread reads at each write. Whether it does
  differs from one launch to the next. With fields, the writes of a FIFO cache on 4 threads
  settle between 24 and 47 million per second depending on the launch. With cells, they settle
  between 45 and 47, as
  [Benchmarks](benchmarks.md#what-a-pass-writes-away-from-what-every-thread-reads) shows.
- **A list keeps its ends in its links.** It is a ring through index 0, which stands for no
  entry: the entry after index 0 is the first one, and the entry before it is the last one.
- **A thread that is alone pays up to 4% for the cells,** since it reaches them through one more
  reference.

One lock guards the policy. It learns what the threads did in three ways.

- **A write that finds the lock free applies itself.** It takes the lock with `tryLock`, gives
  its entry an index or moves it, evicts if needed, and releases the lock.
- **A write that finds the lock taken waits in a log.** Its thread applies it later, together
  with its next writes, as [Writes](#writes) tells.
- **A read is always noted in a log,** when the policy follows the reads.

A thread that applies the logs is in a pass, in `pass`. A pass applies the reads, then the
writes, then removes the expired entries. `maintain` does these steps, also for the calls that
wait for the lock: `size`, `weight`, `toMap`, `clear`, `removeExpired` and `backOff`.

- **The log of the writes holds entries, not what happened to them.** For each entry,
  `reconcile` compares its state with what the policy knows: a retired entry leaves the policy,
  an entry without an index joins it, and one that the table holds at its index was written. An
  entry whose index the table gave to another one was let go by the policy, and is left alone.
  So the order in which the writes are applied does not matter, and a write costs no object.
- **Each write makes room at once,** before the next one is applied. The next entry then takes
  the index that the evicted one just left, whose cells in the arrays are still in the cache of
  the processor. A pass that applies all its writes first and evicts afterwards gives its
  entries the indexes that an earlier pass freed, most often on another thread. The order of the
  indexes then drifts away from the order of the evictions, and each eviction loads cells that
  another processor holds. A FIFO cache then writes 23 million entries per second on 4 threads,
  against 46, as [Benchmarks](benchmarks.md#room-after-each-write) shows.
- **Under the lock, a pass only picks what leaves.** It keeps the leaving entries in the
  `Departures` without reading them: an evicted entry was most often written by another
  processor, and reading it is what costs the most in an eviction. Once the lock is released,
  the thread retires them, takes them out of the map and tells the listener. So the lock covers
  no operation of the map and no code of the application, and the threads that evict remove
  their entries at the same time. An LRU cache then writes 34 million entries per second on 4
  threads, against 29 when a pass retires its entries. A FIFO cache loses 10% there.
  [Benchmarks](benchmarks.md#entries-retired-after-the-lock) has both. An entry that expired is
  the exception: `sweep` reads its times, so it retires it under the lock.
- **The policy does not tell an entry that it let it go.** The entry keeps its index, which
  only counts while the table holds the entry there. `reconcile` and `clear` check it with
  `EntryTable.holds`.

### What Kotlin/Native asks of the code

The engine is the same code on every platform. Three habits of the Kotlin/Native compiler shape
its hot paths, within what the JVM merges. With them, one thread reads 50.1 million entries per
second in an `LruMemoryCache` on Kotlin/Native, against 30.5 without, as
[Benchmarks](benchmarks.md#a-read-with-fewer-calls) shows.

- **A small function stays a call.** The JVM merges the functions of a read into their caller
  once a cache is busy. Kotlin/Native keeps each one as a call, and a function that holds a
  reference looks up the data of its thread when it starts, to tell the collector of its frame.
  So `read` and `use` are `inline`, as the functions of `IndexList` that move an entry are.
- **A field is loaded again at each use.** After a store in an array, Kotlin/Native reads the
  fields again, where the JVM keeps them at hand. So `Links.moveToLast`, `LfuEngine.promote` and
  `applyReads` load their arrays into local variables first.
- **An open function is found at run time.** The JVM calls directly the only function that a
  busy cache reaches. Kotlin/Native looks it up at each call. So no open function runs at each
  read: a strategy that marks its entries tells the engine with `marksUses`, and `use` sets the
  mark itself.
- **The JVM only merges a short function.** An inline function makes its callers longer, and
  the JVM compiles apart a function of more than 325 bytes of bytecode, however often it runs.
  So `applyReads` leaves the reads of a ring to `applyRing`, and `reconcile` calls `moveToLast`
  instead of holding one more copy of the function of the list. `LfuMemoryCache` then reads
  through and writes 3 to 8% more on the JVM, as
  [Benchmarks](benchmarks.md#a-pass-that-the-jvm-merges) shows.

## The logs

Each log is 64 rings. A thread uses the ring that its identifier gives, by Fibonacci hashing, so
threads rarely share a ring. A ring is created by the first thread that needs it, and a Long
holds one bit per ring that exists.

| Log | Class | A ring holds | When a ring is full | A pass empties |
|---|---|---|---|---|
| Reads | `ReadLog` | The indexes of 128 entries | A read takes the place of the oldest one | The ring of its thread, and the rings that hold 64 reads |
| Writes | `WriteLog` | 64 entries | The thread waits for the lock, and applies its ring | The ring of its thread |

One pass in 16 empties every ring of both logs, and so do the calls that wait for the lock. So
what a thread left in a ring before it stopped does not stay there while the cache is in use.

### Reads

A read is noted as the index of its entry. A `ReadRing` has two arrays. `shown` holds what the
thread which empties the log reads: the count of the reads that the ring took, then the reads.
`own` is a plain array that the thread of the ring keeps for itself.

- **Noting a read takes no atomic update.** A thread stores the index, then the count, with the
  `lazySet` of `IntCells`: the other threads see the stores in their order, and the thread does
  not wait for them to be seen. `IntCells` is `AtomicIntegerArray` itself on the JVM and
  Android, an atomic array on native, and a plain array on JS and Wasm.
- **A thread reads its counts from `own`, never from `shown`.** A load of a number that the
  thread just stored for the others waits for that store, which costs more than the rest of the
  note.
- **32 unused cells surround what a thread writes, in both arrays.** They are 128 bytes, the
  longest cache line of the processors of today. So two threads never write the same line,
  wherever the collector moves their rings.
- **An index may be out of date.** Its entry may have left the table, and another one may have
  taken its place. A pass skips an index without an entry. A read may then count for the entry
  that took the index, which a policy can afford.
- **A read of an entry without an index is not noted.** Its write is still in the log of the
  writes. The index and the mark of SIEVE are the two fields of an entry that threads read
  without any lock and without `@Volatile`. A thread that does not see their last value only
  makes the policy less accurate.

A pass takes the reads of the other threads by batches of 64, and a thread that writes applies
them on its way. Among the threads that only read, one is in charge of the passes.

- **A thread looks at what the others write once in 64 reads.** The other reads load nothing
  that another thread stores. At the 64th, the thread sets the bit of its ring in a Long, which
  tells any pass that a batch waits there.
- **The thread in charge takes the lock when its ring holds 64 reads,** if the lock is free. It
  is the last thread whose read took the lock.
- **The more reads a pass applies for the other threads, the longer the thread in charge waits
  before the next one:** 3 more reads for each of theirs. So it spends a bounded share of its
  time on their reads, and it rarely takes their rings out of the caches of their processors.
  With a pass every 64 reads, an LRU cache reads 124 million entries per second on 2 threads,
  against 200, as
  [Benchmarks](benchmarks.md#the-pace-of-the-thread-in-charge-of-the-reads) shows.
- **Another thread takes the lock at twice that count.** So the thread in charge comes first
  while it reads, and loses its role once it stops.
- **A pass always empties the ring of its own thread,** whatever the bits tell. A thread that is
  alone then writes nothing that other threads watch.

One thread applies the reads for the others because a read is only a number. The cells that it
moves in the arrays of the policy then stay in the cache of one processor, and the rings change
processor once for 64 reads.

A thread that is alone loses no read: its ring holds 128 reads and it empties the log every 64.

### Writes

A write is noted as its entry. A thread takes a slot of its ring with a compare-and-set of the
count, then stores the entry. A pass stops at a slot that is taken and not stored yet, and
leaves the rest for the next one.

A thread applies its own writes, by batches, in `afterWrite`.

- **A write that finds the lock taken waits in the ring of its thread.** So do the next writes
  of that thread, even when the lock is free again, until 16 of them wait.
- **From 16 writes on, the thread tries the lock at each write,** and applies its whole ring when
  it gets it. At 64 writes the ring is full, and the next write waits for the lock.
- **An entry that weighs more than 1/1024 of the capacity never waits.** Its thread waits for the
  lock, and applies it at once. So a full ring weighs 6% of the capacity at most, and a cache of
  fewer than 1 024 entries of weight 1 applies every write before its call returns.

The entries that a thread wrote are in the cache of its processor, and so is its ring. A thread
that applies its own batch only takes the arrays of the policy from the thread that came before
it, once for 16 writes. A thread that applies the writes of the others takes each of their
entries from their processors too. A FIFO cache then writes 16 million entries per second on 2
threads, against 24, as [Benchmarks](benchmarks.md#who-applies-the-writes) shows.

- **A thread waits for a batch even when the lock is free again.** Applying its ring at each
  write when the lock is free keeps the batches small on 2 threads, where the lock is free half
  of the time. The arrays of the policy then change processor at almost every write, and a FIFO
  cache writes 21 million entries per second instead of 27.
- **A batch is 16 writes.** One of 32 gains a FIFO cache 5% on 2 threads, and leaves twice as
  many writes waiting once the threads stop. [Benchmarks](benchmarks.md#the-size-of-a-batch) has
  both measures.
- **A thread that waits for the lock tries it 1 024 times before it sleeps.** A pass is short,
  so the lock is most often free within that time.

A ring that is full holds its threads back. This bounds how far the map runs ahead of the
policy: 64 writes for each ring, whatever the number of threads.

## What several threads change

On one thread, a cache follows its strategy exactly. Each write is applied before its call
returns, and the reads are applied before the next write evicts.

With several threads at once, four things become approximate.

- **The order of the writes** is the order in which the passes meet them, which may differ from
  the order of the calls by a few writes.
- **The reads** may be lost, for the caches that follow them: LRU, MRU and LFU. It happens
  when the threads note reads faster than one thread applies them, and when two threads share a
  ring. The cache then follows the uses that it kept. A time to idle does not depend on them.
- **An expired entry** may stay in the cache for as long as its write waited in the log, when
  it took the index of another entry. No read returns it meanwhile.
- **The weight** may exceed the limit, by the writes that wait in the log: fewer than 16 for
  each thread most often, and 64 at most. They wait for the next writes of their thread, or for
  a pass that empties every ring. So some may still wait once every thread has stopped. `size`,
  `weight` and `toMap` apply them first, so what they tell is within the limit.
- **The listener** hears of an eviction when the write that causes it is applied, which may be
  after the call of that write has returned.

The calls on a key stay exact: a read, a write and a computation of a key are atomic, as
[Testing](testing.md#linearizability) checks. The cost of an exact order would be one lock for
every read and every write, which makes the threads wait for each other.

## Computations

`getOrPut` computes the value of a missing key outside any lock, once per key at a time. It puts
an entry without a value in the map, runs the function, then gives the entry its value under its
monitor.

- **Reads do not wait.** An entry without a value reads as a missing key.
- **The other callers of `getOrPut` for that key wait,** then take the value.
- **`put` and `remove` of that key wait too.** They return the previous value, which only exists
  once it is computed. Not waiting would mean returning without it, or keeping a value that a
  `remove` was meant to discard.
- **`clear` and `close` do not wait.** They retire the entry. The function still runs to its end,
  and `getOrPut` returns its value, which the cache does not keep. The listener gets it as
  `Removed`.

The threads that wait share one lock and one condition for all the caches, at the end of
`CacheEngine.kt`. Such waits are rare, so a cache holds nothing for them. A thread that writes a
value wakes them only when a counter tells that some wait.

A function that updates its own key would wait for itself forever. The entry holds the
identifier of the thread that computes its value, and a thread that would wait for itself throws
`IllegalStateException` instead. That identifier shares the field of the weight, which an entry
only gets after its value, so an entry needs no field for it.

## Listener

The listener is called by the thread that retired the entry, once the entry is out of the map
and outside every lock, before the call of that thread returns. It may call the cache.

A pass that empties every ring applies the writes of other threads, and evicts for them. So the
listener may run on a thread whose own call evicted nothing. It always runs on a thread that
calls the cache, never on one of its own.

When the listener throws, the call still hands it every other value that it has to release, then
throws the first exception, with the others suppressed. The change of the cache stays done.

## Expiry

An entry expires a fixed time after its last write, its time to live, or after its last read or
write, its time to idle. The times are in nanoseconds since the creation of the cache.
`Duration.INFINITE` stands as `Long.MAX_VALUE`, which nothing reaches. A cache without expiry
never reads the clock.

A cache with the default time source reads the time with `monotonicNanos`, the clock of the
platform: `System.nanoTime` on the JVM and Android, and `clock_gettime_nsec_np` on the Apple
platforms. A mark of `TimeSource.Monotonic` reads the same clock and gives a `Duration`, whose
arithmetic costs Kotlin/Native more than the clock. Without it, `ExpiringMemoryCache` reads 35
to 51% more there, as [Benchmarks](benchmarks.md#a-clock-without-marks) shows. The other
platforms read a mark, and so does a cache that is given another time source.

`Deadlines` tells the policy when to look for expired entries. It is a binary heap of the
indexes of the table. Each index has a time before which its entry cannot expire, and the index
with the nearest time comes first. While that time has come, `sweep` looks at the entry of the
first index. It retires the entry if it has expired. Otherwise it gives the index the time when
the entry really expires, with `postpone`.

- **A time may be earlier than the one of its entry.** A write that renews an entry, and a read
  that renews its time to idle, only store the time in the entry. The heap hears of it once the
  earlier time comes, when `sweep` finds the entry alive and postpones its index. So renewing an
  entry costs the policy nothing. No entry expires before the first time of the heap, unless a
  thread stopped between the clock and its entry. It then stores a time that is already old.
  The reads find the entry expired when that time says so, and the heap looks at it late, by
  that stop at most.
- **The heap holds every index that the table gave, with an entry or not.** An entry that takes
  the index of another one keeps the time of that index, which is not later than its own on one
  thread. An index without an entry is postponed by the shortest life of an entry, since no
  entry that takes it afterwards expires before. So an eviction and the write that causes it
  leave the heap alone.
- **A list in the order of the expiries would cost a move at each renewal,** under the lock of
  the policy. With such a list, one thread writes 26.5 million entries per second in an
  `ExpiringMemoryCache` on the JVM, against 52.2 with the heap, as
  [Benchmarks](benchmarks.md#a-heap-of-deadlines) shows. The heap costs 12 bytes for each index
  where a list costs 8, and an entry that expires leaves in a time that grows with the logarithm
  of the number of indexes.
- **A read never returns an expired entry.** It checks the times of the entry that it finds.
- **A write reads the clock first, before it looks for its entry.** No code of the caller runs
  under [a monitor](#the-entries), and a time source may be such code. Under the monitor of the
  entry, the write tells whether the entry had expired, and stores the times before the value.
  So two writes of a key never disagree on whether it had expired, and once a read has found a
  value, every read finds its times.
- **Where a write reads the clock changes its speed.** With the clock read first, one thread
  writes 10% more in an `ExpiringMemoryCache` on Kotlin/Native, and 5% less on the JVM, than
  with the clock read under the monitor, as
  [Benchmarks](benchmarks.md#no-code-of-the-caller-under-a-monitor) shows. The clock is read
  first on every platform. The engine then has one path, which the tests run with a time source
  of their own.
- **A write of an expired key retires its entry.** The value arrives in a new entry, as for a
  missing key. So a strategy handles it the same way whether the expired entry was already
  removed or not.
- **`sweep` checks the times again under the monitor.** A write may renew the entry at that
  moment, and its value must stay.
- **The expired entries leave before any eviction.** A pass sweeps before its first eviction,
  and once more at its end, when every write of its log is applied.
- **`size`, `weight` and `toMap` remove the expired entries on their way.** `containsKey` hides
  them without removing them.
- **`removeExpired` returns the time until the next expiry.** It looks at the first indexes of
  the heap until one has the time of its entry, 1 024 of them at most, and returns the time left
  to it. After more renewals than that, it returns the time left to the earliest time that the
  heap knows, which comes before the next expiry. With no entry, it is the shortest of the two
  times, since an entry written from now on cannot expire sooner. An empty cache whose entries
  live for no time has nothing to wait for, and returns `Duration.INFINITE`.

A read checks the times without any lock.
[Things to know](things-to-know.md#several-threads) tells what two threads may see at the
instant an entry expires.

## Back-off

`backOff` makes a cache give room back, then take it back with time. The cache has a `limit`,
which is its capacity unless it backed off.

- **The cache keeps a share of what it holds.** It evicts the rest at once, in the order of its
  strategy. The share applies to the weight of the entries, not to the capacity, so a cache that
  is half empty still gives half of what it uses.
- **With a recovery, it also keeps to that share of its limit.** The limit then grows back to
  the capacity in a straight line, over the recovery. `limitAt` computes it from the time when a
  pass needs it, so nothing runs in between.
- **A back-off during the recovery cuts the limit again,** from where it stands.
- **A value heavier than the limit leaves at once,** alone, as a value heavier than the capacity
  does.

So a cache that is asked again and again shrinks by the same share each time, and one that is
left alone grows back step by step. Several caches that share a memory settle this way on what
the system can give, without knowing how much it is. It is how the senders of a network share a
link: each one cuts its rate by a share when the link is full, then raises it step by step.

## Strategies

### FIFO and LIFO

`QueueEngine` keeps the entries in an `IndexList`, in the order of their arrival. A write of a
key that the cache holds changes the value and leaves the entry in place, and a read changes
nothing. FIFO evicts the first entry, and LIFO the last one before the entry being written.
Without that exception, a full LIFO cache would evict every entry that it is given.

### LRU and MRU

They evict from the order of the accesses, an `IndexList`. A read and a write move the entry to
the newest end. `containsKey` and `toMap` do not, so they can inspect the cache without changing
it.

### LFU

`LfuEngine` follows "An O(1) algorithm for implementing the LFU cache eviction scheme", by Shah,
Mitra and Matani. The entries used as many times share a bucket, and the buckets form a list in
increasing frequency. A use moves an entry from its bucket to the next one, created next to it
when missing. A bucket keeps its entries in the order of their last use, so the victim is the
first entry of the first bucket: the least recently used of the least frequently used. Each step
takes constant time.

- **A bucket is five numbers in an array:** its frequency, its first and its last entry, and the
  buckets below and above it. It is known by its place in the array, as an entry is known by its
  index. So a use stores no reference and creates no object. With buckets as objects, a use
  stores the bucket of its entry in an array, a store that the G1 collector tracks. An LFU cache
  then writes 27 million entries per second on 4 threads, against 38, as
  [Benchmarks](benchmarks.md#buckets-of-numbers) shows.
- **Bucket 0 stands for no bucket.** The bucket above it is the lowest one, so linking a bucket
  has no special case for the ends of the list. Its other cells hold the first free bucket and
  the highest one given so far.
- **The buckets share one array of links,** since an entry is in one bucket at a time.
- **An entry that is alone in its bucket takes the bucket along.** When no bucket holds the next
  frequency, the frequency of its bucket goes up instead. So the uses of a popular entry create
  no bucket.

The counts stop at `Int.MAX_VALUE`. They never decrease, as in the paper.

### SIEVE

`SieveEngine` follows "SIEVE is Simpler than LRU", by Zhang, Yang, Yue, Vigfusson and Rashmi. The
entries keep the order of their arrival, each with a mark. A use sets the mark, without any
lock: a read, or a write of a key that the cache holds. To evict, a hand walks from the oldest
entry toward the newest. It clears the mark of the entries it passes, and evicts the first entry
without one. The next eviction goes on from there, and the hand starts over at the oldest entry
after the newest.

- **A read only writes the mark of an entry that has none.** So the threads that read a popular
  entry share it without slowing each other.
- **A new entry joins the queue before the eviction,** while the paper evicts first. So the hand
  starts over at the oldest entry when the next one is the new entry, as it would at the end of
  the queue of the paper.
- **After two wraps, the hand takes the entry that it stands on.** Reads may mark the entries
  again as fast as the hand clears them, and the walk must end.

### Expiring

`ExpiringEngine` never evicts. Its capacity is `Long.MAX_VALUE`, so its entries leave only when
they expire or are removed.

## Memory pressure

The module `kachette-pressure` makes a cache give memory back when the system runs short of it.
`backOffOnMemoryPressure` and `clearOnMemoryPressure` add the cache to `Watches`, the registry of
the module, and return it. At each signal of the platform, `Watches` has every cache respond, on
the thread that received the signal.

| Platform | Source of the signals | `Moderate` | `Critical` | `Background` | Thread of the responses |
|---|---|---|---|---|---|
| Android | `ComponentCallbacks2.onTrimMemory` | `TRIM_MEMORY_RUNNING_MODERATE`, `TRIM_MEMORY_RUNNING_LOW` | `TRIM_MEMORY_RUNNING_CRITICAL` | `TRIM_MEMORY_BACKGROUND` and above | The main thread |
| Android | The heap of the app after a collection | 80% of its maximum | 90% | None | A daemon thread of the module |
| Apple | The memory pressure source of libdispatch | `DISPATCH_MEMORYPRESSURE_WARN` | `DISPATCH_MEMORYPRESSURE_CRITICAL` | None | A global queue of libdispatch, at the utility quality of service |
| iOS, tvOS | `UIApplicationDidEnterBackgroundNotification` | None | None | The app enters the background | The main thread |
| Windows | `CreateMemoryResourceNotification` | None | The low memory notification, every 10 s while it lasts | None | A daemon thread of Koncurrent |
| Linux | The triggers of Pressure Stall Information | `some 150000 2000000`, or the trigger that a service manager gives | `full 100000 2000000` | None | A daemon thread of Koncurrent |
| JVM | The collection usage threshold of the old generation | 80% of its maximum after a collection | 90% | None | The thread that sends the notifications of the JVM |
| Android native, JS, Wasm | None | None | None | None | None |

### The response

A signal tells that memory is short, not how much the system needs. So a cache gives back a
share of what it has, with [`backOff`](#back-off), and gives again if the system asks again.

| Level | Share that the cache keeps | Limit |
|---|---:|---|
| `Moderate` | 3/4 | Cut to the same share, then grows back over one minute |
| `Critical` | 1/2 | Cut to the same share, then grows back over one minute |
| `Background` | 0 | Unchanged |

- **The shares double what the cache gives from one level to the next:** a quarter, a half, then
  everything.
- **The limit holds the cache down while the pressure lasts.** A cache that only evicted would
  fill up again at once, and the system would have to ask again for the same memory.
- **In the background, the limit stays as it is.** The process shows nothing of what it caches,
  and it is among the first that the system stops, so the cache lets everything go. It must fill
  up again as soon as the application comes back.
- **A cache without capacity has nothing to cut.** `clearOnMemoryPressure` empties it from a
  given level on. That level is `Critical` by default, which every platform with a signal tells.

The shares and the recovery are arguments, since no value suits every application. The defaults
come from no measurement.

### The registry

- **The registry holds the caches weakly.** The signals last as long as the process. A strong
  reference would keep every watched cache in memory forever. A cache that the application drops
  is garbage collected, and leaves the registry at the next registration or signal. JS and Wasm
  have no signal, so the functions keep nothing there.
- **The sources start with the first watched cache, and never stop.** They belong to the whole
  process, so one source serves every cache. The trim callbacks of Android start sooner, with
  the process, as [Android](#android) tells.
- **A failure of a listener during a response is dropped.** No caller waits for the response, and
  the other caches respond all the same.

### Android

Android gives no level of pressure since version 14. Only `TRIM_MEMORY_UI_HIDDEN` and
`TRIM_MEMORY_BACKGROUND` reach an app. The first one tells that the interface is hidden, not that
memory runs short, so the module ignores it. On these versions the system tells a cache nothing
before its process is in the background.

So the module also watches the heap of the app. The caches fill it, and the app throws
`OutOfMemoryError` once it is full, whatever memory the device has left. Android has no
management API to tell of a collection. A daemon thread leaves an object to the collector, and
waits on a `ReferenceQueue` for the `PhantomReference` that the collector enqueues once it took
the object. It then compares what `Runtime` tells of the heap with its maximum, and
`HeapSignals` gives the level and its pace, as [JVM](#jvm) tells. The heap of the app does not
hold the pixels of the bitmaps since Android 8, so a cache of bitmaps hardly shows in it. This
source has run on a JVM, not on a device.

The trim callbacks need the context of the application, which the module takes itself. Its
manifest declares a content provider, `PressureInitializer`, which Android creates when the
process starts. The provider registers the callbacks at once, and provides nothing. So the trim
levels reach `Watches` whenever the first cache is watched, even a cache that is made before
the provider, like a property of the `Application` class. AndroidX App Startup does the same for
several libraries at once, at the cost of a dependency.

The responses to the trim levels run on the main thread, as `onTrimMemory` does. A cache that
backs off, and the listener that it calls, take that time from the interface. The responses to
the heap run on the thread of the module.

### Apple

The memory pressure source of libdispatch tells the shortages while the app runs. A suspended
app runs no code, so it hears nothing, and the system stops suspended apps before it warns the
running ones. Apple advises an app to release memory when it enters the background.

So on iOS and tvOS the module sends `Background` at that moment, from
`UIApplicationDidEnterBackgroundNotification`. UIKit posts it on the main thread, and the caches
respond there, before the app is suspended. `appleMain` also serves the platforms without UIKit,
so the module names the notification by its value. It never comes on macOS and watchOS.

### JVM

The JVM gives no signal of the machine, but the caches fill its heap. So the module watches the
heap: it sets a collection usage threshold on the pools of the old generation, at 80% of their
maximum, and listens to the notifications of `MemoryMXBean`. `HeapSignals` turns what a
collection left into a level: `Moderate` from 80% of the maximum, `Critical` from 90%.

- **Only the old generation counts.** A pool of the young generation is made to fill up. Its
  survivor space stays full after a collection while most of the heap is free, which is no
  shortage. The JVM gives a usage threshold to the pools that are not made to fill up, so the
  module keeps the pools that support one.
- **A level waits 10 s before it passes again.** The JVM notifies at each collection that ends
  above the threshold. So it tells a state, not an event, and what a response frees only shows
  at the next collection. A level more severe than the last one passes at once.
- **A threshold that other code set stays as it is.** The threshold belongs to the whole JVM. A
  higher one makes the signals come later.
- **A runtime image without the module `java.management` gives no signal.** jlink leaves the
  module out unless the build lists it. The source then has nothing to watch the heap with, and
  does nothing.
- **G1 signals late on JDK 11 and 17.** JDK 23 and 25 have a collector, `G1 Concurrent GC`,
  that compares the old generation with its threshold at each marking cycle. JDK 11 and 17 lack
  it, and their G1 sends almost no signal while its old generation is full of live data. The
  other versions were not tried.

### Windows and Linux

Each one waits for its signal on a daemon thread of Koncurrent, which the module starts with the
first watched cache.

- **Windows signals a state, not an event.** Its low memory notification stays signaled while
  memory is low. So the thread responds, then waits 10 s before it looks again.
- **Linux needs Pressure Stall Information, and the permission to watch it.** A window of 2 s is
  the shortest that the kernel lets an unprivileged process watch, which it does from Linux 6.4
  on. A kernel without it, or one that refuses the trigger, gives no signal. The kernel sends at
  most one event per window.
- **A service manager can name the file to watch.** The module watches the pressure of the whole
  machine, in `/proc/pressure/memory`. A service is limited through its control group, which has
  a pressure file of its own. [systemd](https://systemd.io/PRESSURE/) names that file in
  `$MEMORY_PRESSURE_WATCH`, lets the service write to it, and gives the trigger of its settings
  in `$MEMORY_PRESSURE_WRITE`. The module then watches that file, with that trigger for
  `Moderate` and its own for `Critical`. It only watches a regular file, as a pressure file is.
  So `/dev/null`, which asks for no watching, gives no signal. Neither does a FIFO or a socket,
  which the protocol also allows.
