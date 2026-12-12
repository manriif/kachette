# Things to know

What can surprise a user of Kachette, grouped by topic. The [README](../README.md) tells how to
use the caches, and [Design](design.md) how they work.

## Values

- **A value can leave the cache right after a read returned it.** Another thread can evict it or
  replace it, or it can expire. A listener that closes the values then closes one that a reader
  still uses. Dispose of a value in the listener only once its readers are done with it, for
  example with a count of the readers that the value keeps.
- **`getOrPut` can return a value that the cache did not keep.** A value heavier than the whole
  capacity leaves at once, or heavier than the limit after a back-off. So does a value that was
  computed while `clear` or `close` emptied the cache. The listener gets such a value before
  `getOrPut` returns it. Give the cache a capacity above the weight of any value, and do not
  dispose of a value that a caller just got.

## Several threads

- **A cache follows its strategy exactly on one thread, and closely on several.** While threads
  write at once, their writes reach the strategy in an order that may differ from the order of
  the calls by a few writes. Do not rely on which entry leaves when two threads write together.
- **LRU, MRU and LFU may miss reads while many threads read at once.** A read notes its use for
  later, and one thread applies the notes of all. The oldest notes of a thread are lost when the
  threads note faster than that thread applies. The cache then evicts by the uses that it kept.
  `SieveMemoryCache` loses none, since a read marks its entry itself. A time to idle loses none
  either, on any cache.
- **The cache may hold more than its capacity while threads write at once, and afterwards.** A
  write that finds another thread updating the strategy does not wait for it. It makes room
  later, together with the next writes of its thread: once 16 of them wait most often, and 64
  at most. Until then its entry comes on top of the capacity, and the listener has not heard of the
  entry that it will evict. A thread that stops writing leaves its last writes this way. They
  are applied by a later write of any thread, and by `size`, `weight`, `toMap`, `clear` and
  `removeExpired`. Leave that margin when the capacity is a hard limit of memory, or call `size`
  once the threads are done.
- **A heavy value never waits, so it adds nothing to that margin.** A value that weighs more
  than 1/1024 of the capacity makes room before its `put` returns. Its thread then waits while
  another one updates the strategy. This is the case of every write to a cache that holds fewer
  than 1 024 entries of weight 1, so such a cache never exceeds its capacity once the calls have
  returned. The threads that read never wait.
- **`toMap` and `clear` are not one moment of the cache.** They go through the keys one after
  the other. While other threads write, they may take some of these writes into account and not
  others. An entry written during a `clear` may stay.
- **Two threads may disagree at the instant an entry expires.** A read checks the times without
  any lock. With a time to idle, a read may renew an entry while another read finds it expired.
  A write is never mistaken: it checks under the lock of its entry. Do not rely on an expiry to
  the nanosecond between threads.

## Computations

- **The function of `getOrPut` must not update its own key.** It would wait for itself forever,
  so the cache throws `IllegalStateException` instead. Return the value, and let `getOrPut`
  store it.
- **A slow computation holds up the updates of its key.** `put`, `remove` and `getOrPut` of that
  key wait until it ends, while the reads find no value. The other keys never wait. Load slow
  values outside the cache when their key must stay writable meanwhile.
- **An interrupt ends the wait for a computation,** on the threads of the JVM, Android and
  native. The call throws the `InterruptedException` of Koncurrent, and changed nothing.

## Listener

- **The listener slows the call that runs it.** It runs on a thread that calls the cache, before
  that call returns. This includes a `put` that evicts, and a `get` that meets an expired entry.
  Keep the listener short, or hand the work over to another thread.
- **The listener may run on a thread that evicted nothing itself, and after the call that
  caused the eviction.** While several threads write, a write may make room once its call has
  returned, and a thread may make room for the writes of the others. The thread that makes room
  tells the listener of every value that leaves. Do not rely on the thread that runs the
  listener, nor on the call during which it runs.
- **An exception of the listener comes out of the call that runs it.** The change is done all the
  same: a `put` that throws this way has stored its value. Catch the exceptions in the listener,
  unless the caller expects them.

## Expiry

- **An idle cache keeps its expired entries.** The cache has no thread. The calls that update
  its strategy remove the expired entries: most writes, `size`, `weight`, `toMap`, and a read
  that meets one. `containsKey` only hides them. Until then, the expired values stay in memory,
  and the listener does not get them. Run `removeExpired()` in a loop when they must be released
  on time.
- **A time to idle makes every read write.** A read renews the time of its entry, which the
  other threads that read the same entry then have to load again. Popular entries are read more
  slowly by many threads for it. A time to live costs a read nothing but a look at the clock.
- **Reading the clock is slow on some systems.** A cache with a time to live or to idle reads
  the clock at each call. On macOS the JVM writes a variable that all the threads share at each
  read of the clock, so the threads slow each other there. A cache without expiry never reads
  the clock.

## Strategies

- **LRU, MRU and LFU read more slowly than the others.** Each read notes its use, and the notes
  are applied in batches. `SieveMemoryCache` keeps the popular entries as well, and its reads
  only look the key up.
- **LFU never forgets.** The counts of the uses only grow, so an entry used often long ago
  outlives the entries in use now. Give an `LfuMemoryCache` a time to idle, which removes the
  entries that are no longer read.
- **LIFO keeps the entries it got first.** A new entry replaces the newest one, so the oldest
  entries stay until they expire or are removed.
- **FIFO, LIFO and SIEVE keep an entry in its place when its key is written again.** Only the
  value changes. Remove the key first to make it arrive again. A key that had expired arrives
  again by itself.

## Closing

- **A closed cache throws on the writes.** `put` and `getOrPut` throw `IllegalStateException`,
  so that no value enters a cache that nothing will empty again. Its reads find nothing. Stop
  the code that writes to a cache before closing it.

## Memory pressure

- **On Android 14 and later, the system tells no shortage.** It only tells an app that its
  process went to the background. `Moderate` and `Critical` then come from the heap of the app
  alone, when it stays 80% or 90% full after a collection. That heap does not hold the pixels of
  the bitmaps since Android 8. So a cache of bitmaps keeps its whole capacity until the process
  is in the background.
- **A cache lets everything go when the app goes to the background, on Android and iOS.** The
  system stops the processes in the background first, and a suspended app cannot respond. So the
  cache is empty when the user comes back. Pass `background = 1.0` to
  `backOffOnMemoryPressure` to keep the entries.
- **A response runs on the thread of the signal.** That is the main thread for the trim levels
  of Android and for the background of iOS. A large cache that backs off, and the listener that
  it calls, take that time from the interface. Keep the listener short there.
- **A cache that backed off stays small for a while.** Its limit takes one minute to grow back
  by default, and each new signal cuts it again. Until then the cache evicts sooner than its
  capacity tells. Pass a shorter `recovery` to get the room back faster.
- **Some platforms never signal.** JS, Wasm and Android native have no signal. Linux signals only
  when its kernel has Pressure Stall Information and lets the process watch it, which an
  unprivileged process may from Linux 6.4 on. The functions then do nothing, and do not fail.
- **On Linux, a container hears the machine, not its own limit.** The module watches the
  pressure of the whole machine. It watches the control group of the process only when a service
  manager names its pressure file, as systemd does for its services.
- **On the JVM, the signals need a threshold of the whole JVM.** The module sets a collection
  usage threshold on the pools of the old generation. Code that sets a higher one makes the
  caches respond later.
- **On the JVM, a runtime image needs the module `java.management`.** jlink leaves it out unless
  the build lists it, and the packaging of a Compose desktop app does not find it by itself.
  Without it the caches get no signal, and nothing fails.
- **With G1 on JDK 11 and 17, the signals come late.** Their G1 sends almost no signal while its
  old generation is full of live data, where JDK 23 and 25 send one at each marking cycle. The
  other versions were not tried.
- **On Android, only the main process gets the trim levels.** The content provider of the module
  receives them, and Android creates it in the main process of the app. Another process only
  hears of its heap. Keep the provider when the manifest merger removes the providers of the
  libraries.
- **A failure of the listener during a response is lost.** No call waits for the response, so its
  exception has nowhere to go.

## Platforms

- **JS and Wasm have one thread.** The caches work as elsewhere, and never wait. A computation
  could only be waited for by the function that computes it, which throws
  `IllegalStateException` as on the other platforms.
