# Benchmarks

What the caches of Kachette cost, next to Caffeine and cache4k. [Design](design.md) tells how the
engine works, and [Things to know](things-to-know.md) what to keep in mind when using it.

## Summary

These figures tell what an operation of a Kachette cache costs on one machine, when the threads do
nothing but call the cache. [Setup](#setup) describes the three workloads, and [Results](#results)
has the tables.

Two other libraries go through the same workloads, as points of reference. Each one is here for a
reason of its own.

- **Caffeine is the reference on the JVM.** It is a Java library, so it only runs there. Its figures
  tell what a cache written for one platform does on it, and those of Kachette what a cache written
  in common code costs next to it.
- **cache4k is a cache for Kotlin Multiplatform, as Kachette is.** It is here because threads can
  call it without coroutines: its reads and its writes are plain functions, where a cache whose
  functions all suspend could not go through these workloads. Only its computation of a missing
  value needs a coroutine, so `readThrough` does not measure that function.
  [Reads through](#reads-through) tells what it measures instead.

These figures do not rank the libraries.

- **One machine, one JVM and three workloads.** Another processor, another garbage collector or
  other keys give other figures. [Reading](#reading) tells what moved them here.
- **The threads do nothing but call the cache.** An application works between two calls, so the gaps
  of these tables weigh less there.
- **Each cache is set up for what all the libraries offer:** a capacity, or a time to live. What a
  library offers beyond that is not measured.
- **The three libraries only meet on the JVM.** [Native](#native) measures Kachette alone, on macOS,
  to tell what its engine does once compiled by Kotlin/Native. The other platforms have no figure.
- **How fast a cache is and what its strategy keeps are two questions.** `read` and `write` answer
  the first one. `readThrough` depends on both, so its figures come with
  [what each cache keeps](#what-each-cache-keeps).

What the tables show:

- **Reads through.** `SieveMemoryCache` finds 79.6 to 80.8% of its keys, where Caffeine finds 79.0%
  on one thread and 71.7% on 8 threads. `SieveMemoryCache` reads through 1.3 to 2.1 times as many
  keys per second as Caffeine. `LruMemoryCache` finds 73.8 to 74.5% of its keys. It reads through 6%
  more than Caffeine on one thread, as much on 2 threads, and 23 to 25% more on 4 and 8 threads.
  `LfuMemoryCache` is 9% behind Caffeine on one thread, and 19 to 52% ahead on more.
  `MruMemoryCache` evicts the keys that were just used, and misses most of its reads.
- **Reads.** A read of `SieveMemoryCache`, `FifoMemoryCache` and `LifoMemoryCache` is a look in the
  table of the entries. They read 244 to 257 million entries per second on one thread and 1.4
  billion on 8 threads, which is 2.3 to 3.7 times what Caffeine reads. `LruMemoryCache` and
  `MruMemoryCache` note each read for their order, and read 26 to 61% more than Caffeine.
  `LfuMemoryCache` reads 5% more than Caffeine on one thread, and 13 to 22% more on 2 to 8 threads.
- **Writes.** On one thread, the six caches with a capacity write as much as Caffeine or more, up to
  35% more for `FifoMemoryCache` and `LifoMemoryCache`. On 2 threads, `LruMemoryCache` is 5% behind
  Caffeine, `SieveMemoryCache` and `LfuMemoryCache` are level with it, and the three others are 12
  to 21% ahead. On 4 threads, a launch of Caffeine writes 23.7 to 44.9 million entries per second,
  and one of `LruMemoryCache` 33.0 to 34.2. `LruMemoryCache` is then level with the mean of
  Caffeine, ahead of its slow launches and behind its fast ones. The five others write 24 to 76%
  more than that mean. On 8 threads, the six write 1.3 to 2.6 times as much as Caffeine.
- **Processor time.** Caffeine does its upkeep on a thread of a pool, and uses 1.75 to 2.21
  processors when one thread calls it. Kachette does its upkeep on the calling thread. On one
  thread, a write then costs a Kachette cache with a capacity 24.7 to 33.5 ns of processor, and
  Caffeine 67.6. The gap narrows on more threads. A write of `LruMemoryCache` on 4 threads takes 100
  ns against 101, and one of `FifoMemoryCache` on 8 threads 113 against 114.
- **Expiry.** On one thread, `ExpiringMemoryCache` reads 35% more than Caffeine with expiry, and
  writes 31% more. On 2 to 8 threads, where the clock of the JVM sets the pace, it reads as much,
  and writes as much or up to 8% less.
- **Memory.** A Kachette cache with a capacity holds 65 bytes for an entry beyond its key and its
  value, `LfuMemoryCache` 69 and `ExpiringMemoryCache` 77. Caffeine holds 81 with a capacity and 81
  with expiry only, and cache4k 217. In a cache of a million entries, the G1 collector gives whole
  regions of the heap to each big array. With regions of 8 MB, a Kachette cache with a capacity then
  takes 73 bytes for an entry and Caffeine 98, and `ExpiringMemoryCache` takes 85 where Caffeine
  with expiry takes 88.
- **cache4k** handles 0.1 to 0.6 million operations per second, on every workload. Its `readThrough`
  is a read followed by a write, since its function that computes a missing value needs a coroutine.
- **Native.** Compiled by Kotlin/Native for macOS, the six caches with a capacity do 35 to 70% of
  their operations on the JVM. `ExpiringMemoryCache` reads 352 million entries per second on 8
  threads there, 11.5 times what it reads on the JVM, where the clock holds the threads back.

## Setup

| | |
|---|---|
| Machine | Apple M5 Pro, 18 cores, 64 GB of memory, macOS 27.3 |
| Kotlin | 2.5.0 |
| JVM | OpenJDK 17.0.18 of Homebrew, with the G1 collector and a heap of 2 GB |
| JMH | 1.37, through kotlinx-benchmark 0.5.0 |
| Koncurrent | 1.0.0-rc1 |
| Caffeine | 3.3.1 |
| cache4k | 0.14.0 |

**Caches.** Each cache has a capacity of 10 000 entries, weights of 1, no expiry and no listener.
The keys are 100 000 boxed integers, created before the measure, and a value is its key.
`ExpiringMemoryCache` has no capacity and a time to live of one hour, which no entry reaches. It is
measured next to a Caffeine cache built the same way, since both read the clock at each call.

Caffeine runs as its builder sets it up, with its upkeep on the common pool of the JVM.
[One table](#caffeine-with-its-upkeep-on-the-calling-thread) measures it with
`executor(Runnable::run)`, which keeps the upkeep on the calling thread.

**Workloads.**

| Benchmark | What each operation does |
|---|---|
| `read` | Reads a key that the full cache holds, drawn uniformly |
| `readThrough` | Reads a key through the cache, which computes and stores a missing value. The keys follow Zipf's law over the 100 000 keys, so the misses evict. The cache starts empty. |
| `write` | Writes a key drawn uniformly among 20 000 into a full cache. Half of the writes replace a value, and the others evict an entry. |

The keys of a workload are drawn before the measure. Each thread starts at a place of its own among
them, and goes through them by a step of its own, so that no thread follows another one through the
same keys.

cache4k computes a missing value only in a suspending function. So its `readThrough` reads, then
writes, as a caller without coroutines does.

**Method.** A cell is a cache with a workload on a number of threads. JMH runs each cell in 5 JVMs
in turn. Each JVM does 3 warm-up iterations and 5 measured iterations of 2 seconds, on one cache
that all its threads share. A figure is the mean of the 5 launches. When the lowest launch is more
than 10% below the highest one, both follow the mean in brackets. No other program built or measured
on the machine meanwhile.

**Native.** A program of the benchmarks module measures the caches of Kachette on Kotlin/Native,
with the same workloads, on real threads. It is built in release mode for macOS on ARM 64. A launch
measures each cell for 5 rounds of one second, after 2 rounds of warm-up, and keeps the median
round. A figure is the mean of 5 launches, with the same brackets. The program counts the operations
only.

**Measures.**

| Measure | How it is taken |
|---|---|
| Operations per second | The calls that all the threads complete, as JMH counts them |
| Hit ratio | Each thread of `readThrough` counts the reads that compute their value. The ratio comes from the launches that give the operations. |
| Processor time | The processor time of the whole JVM during an iteration: the threads of the benchmark, the pool of Caffeine, the garbage collector and the compiler. Divided by the operations, it gives the nanoseconds of processor for an operation. |
| Capacity | When a launch ends, the cache must hold no more than its capacity, or the run fails. No launch of these tables failed. |
| Memory | `jvmFootprint` puts a million entries in each cache, and divides the heap that the cache holds after a full collection by their number. A value is its key, created before, so the figure leaves out the keys and the values. It runs twice, on a heap of 16 GB at most: with the regions of 8 MB that G1 picks for such a heap, and with regions of 32 MB, set by `JAVA_TOOL_OPTIONS=-XX:G1HeapRegionSize=32m`. |

## Results

Each figure is the mean of 5 launches. Where the lowest launch is more than 10% below the highest
one, both follow in brackets.

### What each cache keeps

The share of the reads of `readThrough` that find their key. Higher is better.

| | 1 thread | 2 threads | 4 threads | 8 threads |
|---|---:|---:|---:|---:|
| `LruMemoryCache` | 73.8% | 74.2% | 74.4% | 74.5% |
| `MruMemoryCache` | 13.3% | 22.2% | 30.6% | 37.8% |
| `LfuMemoryCache` | 79.6% | 79.5% | 79.5% | 79.4% |
| `SieveMemoryCache` | 79.6% | 80.3% | 80.8% | 80.8% |
| `FifoMemoryCache` | 70.1% | 70.7% | 70.8% | 71.1% |
| `LifoMemoryCache` | 74.5% | 74.5% | 74.5% | 74.8% |
| Caffeine | 79.0% | 78.3% | 77.3% | 71.7% |
| cache4k | 73.8% | 74.1% | 74.4% | 74.2% |

The two caches with expiry have no capacity, so they keep every key. `read` only asks for keys that
the cache holds, and every cache finds all of them. The row of cache4k comes from a read followed by
a write, as [Reads through](#reads-through) tells.

### Reads through

**cache4k is not measured through its own function here.** It computes a missing value only in
`get(key, loader)`, a suspending function that a thread cannot call without a coroutine. Its row
reads a key, then writes the value of a missing one, in two calls. So the row tells what a caller
without coroutines gets, and nothing about that function.

`readThrough`. Millions of operations per second, all threads together. Higher is better.

| | 1 thread | 2 threads | 4 threads | 8 threads |
|---|---:|---:|---:|---:|
| `LruMemoryCache` | 44.1 | 42.2 | 54.1 | 54.9 |
| `MruMemoryCache` | 24.3 | 19.3 | 37.5 | 45.9 |
| `LfuMemoryCache` | 38.2 | 49.3 | 66.7 | 64.9 |
| `SieveMemoryCache` | 68.5 | 54.3 | 94.2 | 92.7 |
| `FifoMemoryCache` | 48.8 | 44.5 (41.3 to 46.6) | 79.2 | 103 |
| `LifoMemoryCache` | 64.8 | 57.8 | 104 (87.1 to 111) | 132 (117 to 142) |
| Caffeine | 41.8 | 41.5 (36.1 to 45.5) | 44.1 | 43.8 |
| cache4k | 0.1 | 0.2 | 0.4 | 0.5 |
| `ExpiringMemoryCache` | 74.3 | 27.2 | 31.1 | 30.3 |
| Caffeine with expiry | 61.6 | 27.5 | 31.1 | 29.8 |

Nanoseconds of processor for an operation, all the threads of the JVM together. Lower is better.

| | 1 thread | 2 threads | 4 threads | 8 threads |
|---|---:|---:|---:|---:|
| `LruMemoryCache` | 22.9 | 47.5 | 60.0 | 59.9 |
| `MruMemoryCache` | 41.5 | 104 | 107 | 116 |
| `LfuMemoryCache` | 26.4 | 40.8 | 47.3 | 49.7 |
| `SieveMemoryCache` | 14.8 | 36.9 | 42.2 | 47.2 |
| `FifoMemoryCache` | 20.7 | 45.1 | 50.5 | 58.8 |
| `LifoMemoryCache` | 15.6 | 34.7 | 38.3 | 46.6 |
| Caffeine | 52.9 | 74.2 | 82.4 | 72.6 |
| cache4k | 7410 | 7206 | 6750 | 6460 |
| `ExpiringMemoryCache` | 13.5 | 73.7 | 129 | 263 |
| Caffeine with expiry | 16.3 | 72.9 | 129 | 268 |

### Reads

`read`. Millions of operations per second, all threads together. Higher is better.

| | 1 thread | 2 threads | 4 threads | 8 threads |
|---|---:|---:|---:|---:|
| `LruMemoryCache` | 108 (100.0 to 111) | 221 (213 to 241) | 488 (456 to 514) | 788 (713 to 823) |
| `MruMemoryCache` | 111 | 235 | 458 (424 to 500) | 823 |
| `LfuMemoryCache` | 72.7 | 177 | 407 (381 to 426) | 761 |
| `SieveMemoryCache` | 244 | 426 (405 to 458) | 899 | 1408 |
| `FifoMemoryCache` | 256 | 464 (410 to 489) | 918 | 1467 |
| `LifoMemoryCache` | 257 | 470 (428 to 488) | 917 | 1455 |
| Caffeine | 68.9 | 157 | 337 (321 to 360) | 626 |
| cache4k | 0.2 | 0.3 | 0.5 | 0.6 |
| `ExpiringMemoryCache` | 93.2 | 27.1 | 31.0 | 30.5 |
| Caffeine with expiry | 69.3 | 27.4 | 31.1 | 30.4 |

Nanoseconds of processor for an operation, all the threads of the JVM together. Lower is better.

| | 1 thread | 2 threads | 4 threads | 8 threads |
|---|---:|---:|---:|---:|
| `LruMemoryCache` | 9.2 | 9.0 | 8.2 | 10.1 |
| `MruMemoryCache` | 9.0 | 8.5 | 8.7 | 9.7 |
| `LfuMemoryCache` | 13.7 | 11.3 | 9.8 | 10.5 |
| `SieveMemoryCache` | 4.1 | 4.7 | 4.4 | 5.7 |
| `FifoMemoryCache` | 3.9 | 4.3 | 4.4 | 5.4 |
| `LifoMemoryCache` | 3.9 | 4.3 | 4.4 | 5.5 |
| Caffeine | 25.4 | 16.9 | 14.0 | 14.3 |
| cache4k | 5341 | 5698 | 5322 | 5109 |
| `ExpiringMemoryCache` | 10.7 | 73.8 | 129 | 262 |
| Caffeine with expiry | 14.4 | 72.8 | 129 | 263 |

### Writes

`write`. Millions of operations per second, all threads together. Higher is better.

| | 1 thread | 2 threads | 4 threads | 8 threads |
|---|---:|---:|---:|---:|
| `LruMemoryCache` | 31.4 | 24.9 | 33.4 | 33.3 |
| `MruMemoryCache` | 31.5 | 30.3 | 57.5 | 56.7 |
| `LfuMemoryCache` | 30.0 | 27.2 | 40.6 | 39.1 |
| `SieveMemoryCache` | 35.1 | 26.9 | 41.5 | 39.7 |
| `FifoMemoryCache` | 40.7 | 29.4 | 46.1 | 58.7 |
| `LifoMemoryCache` | 40.1 | 31.6 | 55.0 | 66.1 (60.1 to 70.8) |
| Caffeine | 30.1 | 26.1 | 32.7 (23.7 to 44.9) | 25.3 (23.2 to 28.4) |
| cache4k | 0.1 | 0.2 | 0.3 | 0.4 |
| `ExpiringMemoryCache` | 60.3 | 21.8 | 26.8 | 25.9 |
| Caffeine with expiry | 45.9 | 22.6 | 29.2 | 25.4 |

Nanoseconds of processor for an operation, all the threads of the JVM together. Lower is better.

| | 1 thread | 2 threads | 4 threads | 8 threads |
|---|---:|---:|---:|---:|
| `LruMemoryCache` | 32.0 | 80.4 | 100 | 105 |
| `MruMemoryCache` | 31.9 | 66.1 | 69.4 | 84.7 |
| `LfuMemoryCache` | 33.5 | 73.7 | 85.3 | 93.6 |
| `SieveMemoryCache` | 28.6 | 73.9 | 87.5 | 97.0 |
| `FifoMemoryCache` | 24.7 | 68.3 | 86.8 | 113 |
| `LifoMemoryCache` | 25.1 | 63.5 | 72.7 | 97.5 |
| Caffeine | 67.6 | 116 | 101 | 114 |
| cache4k | 8888 | 8629 | 8067 | 7697 |
| `ExpiringMemoryCache` | 16.6 | 91.6 | 149 | 309 |
| Caffeine with expiry | 22.2 | 89.4 | 138 | 316 |

### Caffeine with its upkeep on the calling thread

One thread calls Caffeine as its builder sets it up, then with `executor(Runnable::run)`. Millions
of operations per second, and the processors that the JVM uses.

| | `read` | `readThrough` | `write` |
|---|---:|---:|---:|
| Caffeine, operations | 68.9 | 41.8 | 30.1 |
| Caffeine, processors | 1.75 | 2.21 | 2.04 |
| Caffeine, upkeep on the calling thread, operations | 28.7 (25.4 to 30.9) | 15.9 | 12.4 |
| Caffeine, upkeep on the calling thread, processors | 1.00 | 1.01 | 1.01 |

### Memory

Bytes for an entry, beyond its key and its value, in a cache of a million entries. Lower is better.

| | What the cache holds | With whole regions for its arrays |
|---|---:|---:|
| `LruMemoryCache` | 65 | 73 |
| `MruMemoryCache` | 65 | 73 |
| `LfuMemoryCache` | 69 | 77 |
| `SieveMemoryCache` | 65 | 73 |
| `FifoMemoryCache` | 65 | 73 |
| `LifoMemoryCache` | 65 | 73 |
| Caffeine | 81 | 98 |
| cache4k | 217 | 234 |
| `ExpiringMemoryCache` | 77 | 85 |
| Caffeine with expiry | 81 | 88 |

The first column is measured with regions of 32 MB, which no array of these caches fills by half. G1
gives whole regions to an array that fills more than half of one. The second column is measured with
regions of 8 MB, where it does so for the arrays of these caches.

### Native

What the caches of Kachette do once compiled by Kotlin/Native, on macOS. These tables are not a
comparison with another library, since the program that measures them only runs the caches of
Kachette. They tell how the engine carries over to another runtime: what an operation costs there,
and how it scales with the threads. Next to the tables of the JVM, they compare Kachette with
itself.

Each figure is the mean of 5 launches. Millions of operations per second, all threads together.
Higher is better.

`readThrough`:

| | 1 thread | 2 threads | 4 threads | 8 threads |
|---|---:|---:|---:|---:|
| `LruMemoryCache` | 18.8 | 22.5 | 36.8 (33.3 to 38.0) | 37.5 |
| `MruMemoryCache` | 9.6 | 11.0 | 19.6 | 23.6 |
| `LfuMemoryCache` | 18.7 | 25.9 | 43.4 | 42.4 |
| `SieveMemoryCache` | 26.5 | 29.6 | 46.7 | 49.2 |
| `FifoMemoryCache` | 22.2 | 24.3 | 38.5 | 38.6 |
| `LifoMemoryCache` | 24.7 | 29.9 | 47.2 | 45.9 |
| `ExpiringMemoryCache` | 37.0 | 60.9 | 90.8 | 97.9 |

`read`:

| | 1 thread | 2 threads | 4 threads | 8 threads |
|---|---:|---:|---:|---:|
| `LruMemoryCache` | 50.4 | 115 | 232 | 410 |
| `MruMemoryCache` | 49.8 | 115 | 231 | 409 |
| `LfuMemoryCache` | 33.0 | 93.3 | 183 (175 to 202) | 385 |
| `SieveMemoryCache` | 100 | 194 | 368 | 629 |
| `FifoMemoryCache` | 101 | 197 | 367 | 623 |
| `LifoMemoryCache` | 101 | 196 | 367 | 627 |
| `ExpiringMemoryCache` | 50.0 | 99.3 | 191 | 352 |

`write`:

| | 1 thread | 2 threads | 4 threads | 8 threads |
|---|---:|---:|---:|---:|
| `LruMemoryCache` | 13.7 | 13.9 | 23.4 | 23.2 |
| `MruMemoryCache` | 13.9 | 16.1 | 28.1 | 29.3 |
| `LfuMemoryCache` | 13.0 | 14.9 | 26.2 | 25.5 |
| `SieveMemoryCache` | 15.1 | 14.0 | 23.1 | 23.1 |
| `FifoMemoryCache` | 16.6 | 15.7 | 25.8 | 29.8 |
| `LifoMemoryCache` | 16.3 | 16.9 | 28.4 | 33.6 |
| `ExpiringMemoryCache` | 34.2 | 32.5 | 50.0 | 57.0 |

## Reading

- **A miss costs many times a hit.** A read through that misses computes its value, stores it and
  evicts another one. So a cache that keeps more of the keys reads through faster, whatever its
  engine costs. `MruMemoryCache` evicts the keys that were just used, so it misses most of the time.
- **The hit ratio of Caffeine goes down as the threads go up,** from 79.0% on one thread to 71.7% on
  8 threads. The one of `MruMemoryCache` goes up, from 13.3% to 37.8%. Those of the other caches of
  Kachette stay within 1.2 points. Both move because calls run at the same time, not because of the
  keys. With the calls of the 8 threads made one at a time, under one lock, Caffeine finds 78.9% of
  its keys and `MruMemoryCache` 13.2%, as on one thread. That was measured in shorter runs, of 5
  measured iterations of 1 second in 6 JVMs, where Caffeine finds 62.8% on 8 threads without the
  lock: that ratio moves from run to run. The policy of `MruMemoryCache` hears of the reads and the
  writes of several threads by batches, so its newest entry is less often the one that was just
  read. This is the likely reason, and was not verified.
- **Caffeine keeps its policy up to date on another thread.** A read or a write only notes what it
  did, and a thread of the common pool of the JVM applies the notes. So the operations per second of
  Caffeine leave out a part of its work, which the processor time holds. On one thread, Caffeine
  uses 1.75 to 2.21 processors. Kachette does that work on the threads that call it, and uses one.
- **With its upkeep on the calling thread, Caffeine does 38 to 42% of the operations that it does
  with its pool,** on one processor. It is measured on one thread only. On 8 threads that write,
  Caffeine then warns that threads wait for its eviction lock for more than 30 seconds. An iteration
  lasts as long as its slowest call, and gives no figure to compare.
- **`LfuMemoryCache` counts every use.** Each read moves its entry from one bucket to the next,
  where an LRU cache moves an entry in one list. So a read on one thread costs it 13.7 ns of
  processor, against 9.2 for `LruMemoryCache`.
- **The writes of a Kachette cache go through the lock of its policy.** A thread that waits for it
  sleeps, so 8 threads write little more than 4, or no more. `FifoMemoryCache` and `LifoMemoryCache`
  write 20 to 27% more, and the four others do not gain. `LruMemoryCache` writes 33.4 million
  entries per second on 4 threads and 33.3 on 8 threads, with 3.4 and 3.5 processors.
- **An expiring cache reads the clock at each call.** On macOS the JVM writes a variable that all
  the threads share each time it reads the clock, so the threads slow each other: 8 threads read
  less than one. `ExpiringMemoryCache` and the Caffeine cache with expiry then read at the same
  speed.
- **No write of the benchmark evicts from `ExpiringMemoryCache`.** It has no capacity, so it soon
  holds the 20 000 keys of `write`, and every write replaces a value. Such a write gives its entry a
  new time and leaves the policy alone. One thread then writes 60.3 million entries per second, more
  than in any cache with a capacity, where half of the writes evict. The Caffeine cache with expiry
  is in the same case.
- **A launch draws the speed of its writes on several threads.** The collector leaves the objects of
  a cache in their final place about ten seconds into a run, in the middle of the measured
  iterations, and the writes change speed there. The 5 launches of `LifoMemoryCache` on 8 threads
  write 66.2 to 69.4 million entries per second in their first iteration, and 53.8 to 74.1 in their
  last one. The launches of Caffeine on 4 threads give 23.7 to 44.9 million.
  [Evolution](#the-launches-that-write-slower) has what was measured about it. In all, 17 of the 120
  cells have brackets, reads on several threads among them.
- **Kotlin/Native runs the same code at 35 to 70% of the speed of the JVM.** A read of
  `FifoMemoryCache` on one thread takes 9.9 ns there, against 3.9 on the JVM. A sample of that read
  finds 29% of its time in `EntryMap.get`, and the rest spread over the functions around it, each a
  call of its own there.
- **The clock of Kotlin/Native does not hold the threads back.** `ExpiringMemoryCache` reads 50.0
  million entries per second on one thread there and 352 on 8 threads, where the JVM reads 93.2 and
  30.5 on macOS.
- **No cost stands out in a write on Kotlin/Native.** A sample of the writes of `FifoMemoryCache` on
  one thread finds 22% of the time of the thread in `EntryMap.get`, and 8% in the lookup of the data
  of the thread. Each function of Kotlin/Native that holds a reference does that lookup when it
  starts, to tell the collector of its frame, where the JVM merges most of these functions into one.
  No other function takes more than 7%.
- **The memory of an entry moves with the number of entries, and with the heap.** The arrays of a
  cache double when they are full, so the figure depends on how full they are. Under G1 it also
  depends on the regions, which are 1 to 32 MB each, by the size of the heap. An array of more than
  half a region takes whole regions. The arrays of the policy fit in a power of two of bytes with
  their header, so they waste nothing there. The table of the map has a power of two of bins. At a
  million entries it is 8 MB and its header, and takes two regions of 8 MB. Only a million entries
  were measured.

## Evolution

What the engine gained on the way, and what was measured to decide how it is built.
[Design](design.md) tells how each of these works.

Each table comes from one session, where its rows ran in turn, and a figure only compares with
the others of its table. None compares with [Results](#results), which measure the engine as it
is released. Millions of operations per second, all threads together. Higher is better.

Unless a part names JMH or Kotlin/Native, its figures come from a probe that starts one JVM for
each cache in turn, with the G1 collector. The probe is not in the repository. It measured in two
ways.

- **Short runs,** for the first six tables. On a heap of 1 GB, it warms the cache up for 4
  measures of 0.3 s, and keeps the median of the 5 next ones. A figure is the median of 3 to 5
  such JVMs, unless its table tells otherwise.
- **Steady runs,** for the others. A run lasts 4 or 5 s, on a heap that makes the collector
  move the cache to its final place within the first second, and its last seconds count. The
  short runs end before that move, so they do not show
  [what it changes](#what-a-pass-writes-away-from-what-every-thread-reads).

### Lists in arrays

The lists of the policy linked the entries through references in the entries themselves. A read
of an LRU cache moves its entry, so it stored references, and what such a store costs follows
the garbage collector and the size of its heap. `read` on 1 thread, one JVM for each figure of
the first two rows and two for the others. The two halves of the table come from two sessions.

| | G1, heap of 1 GB | G1, default heap | Parallel, heap of 1 GB |
|---|---:|---:|---:|
| `LruMemoryCache`, links in the entries | 26.0 | 46.1 | 55.7 |
| Caffeine, in that session | 63.3 | 69.2 | 73.2 |
| `LruMemoryCache`, links in arrays | 80.1 | 81.5 | 60.9 |
| Caffeine, in that session | 70.3 | 68.3 | 70.7 |

### A read log that the JVM always inlines

A read stored its index with the `lazySet` of the Java array behind an `AtomicIntArray` of
Kotlin, which `asJavaAtomicArray()` gives. The JVM does not inline a function whose signature
names a class that the calling code has not loaded yet, and it does not look again once it has
compiled the caller. So a launch was fast or slow for its whole run, depending on when the JVM
compiled the read. `IntCells` is the Java array itself on the JVM, and leaves no such call.
`read` on 1 thread, one figure for each launch.

| | Launches | Slow launches | Their figures | Figures of the others |
|---|---:|---:|---:|---:|
| `LruMemoryCache`, through `asJavaAtomicArray()` | 24 | 14 | 62.9 to 65.3 | 89.6 to 91.9 |
| `LruMemoryCache`, with `IntCells` | 20 | 0 | | 88.6 to 93.2 |
| `LfuMemoryCache`, through `asJavaAtomicArray()` | 24 | 12 | 46.6 to 48.3 | 56.0 to 59.0 |
| `LfuMemoryCache`, with `IntCells` | 20 | 0 | | 55.1 to 59.9 |

### The pace of the thread in charge of the reads

The thread in charge of the reads takes the lock when its ring holds 64 reads, plus 3 for each
read that its last pass applied for another thread. With a fixed 64, it spends its time on the
reads of the others, and takes their rings from their processors at each pass. `read` of
`LruMemoryCache`, 4 JVMs for each figure.

| | 2 threads | 4 threads | 8 threads |
|---|---:|---:|---:|
| A pass every 64 reads | 124 | 291 | 543 |
| A pass that waits for 3 more reads for each read of the others | 200 | 370 | 654 |

### Room after each write

A pass applied all its writes, then evicted until the entries fit. Its entries then took the
indexes that the pass before had freed, most often on another thread. Within seconds, the order
of the indexes had nothing left of the order of the evictions, and each eviction loaded cells
that another processor held. A pass that makes room after each write gives the next entry the
index that was just freed. `write`, 4 JVMs for each figure.

| | 2 threads | 4 threads | 8 threads |
|---|---:|---:|---:|
| `FifoMemoryCache`, room at the end of a pass | 20.3 | 23.2 | 22.7 |
| `FifoMemoryCache`, room after each write | 26.1 | 45.9 | 40.0 |
| `LruMemoryCache`, room at the end of a pass | 19.4 | 20.4 | 20.4 |
| `LruMemoryCache`, room after each write | 22.4 | 28.6 | 28.6 |

An LRU cache gains less, since the entry that it evicts is anywhere in the arrays, whatever the
order of the indexes.

### Who applies the writes

The thread that held the lock applied the writes that the others had noted meanwhile, and looked
at the log again after it released the lock. So no write waited once every call had returned.
Each entry then changed processor to be applied, and so did the lines of the rings. A thread
that applies its own writes, 16 at a time, keeps them. Both ways are in one build made for this
measure, which also times its passes, so its figures are below those of the other tables. 5
JVMs for each figure.

| | FIFO `write`, 2 threads | FIFO `write`, 4 threads | FIFO `write`, 8 threads | LRU `write`, 2 threads | LRU `readThrough`, 2 threads | SIEVE `readThrough`, 2 threads |
|---|---:|---:|---:|---:|---:|---:|
| The thread that holds the lock applies the writes of all | 15.8 | 39.2 | 38.7 | 15.0 | 23.1 | 31.4 |
| Each thread applies its own writes, by batches | 24.3 | 43.3 | 51.1 | 20.9 | 34.2 | 49.6 |

What this gives up is in [Things to know](things-to-know.md#several-threads): a write may wait
for the next ones of its thread.

### The size of a batch

A thread whose ring holds a write waits for a batch before it tries the lock, even when the lock
is free again. The last row tries the lock at each write instead. 3 JVMs for each figure.

| | FIFO `write`, 2 threads | LRU `write`, 2 threads | LRU `readThrough`, 2 threads | SIEVE `readThrough`, 2 threads | FIFO `write`, 4 threads | LRU `write`, 4 threads |
|---|---:|---:|---:|---:|---:|---:|
| Batches of 4 | 21.4 | 18.7 | 30.6 | 36.5 | 42.8 | 26.4 |
| Batches of 8 | 23.5 | 20.0 | 34.0 | 41.3 | 44.4 | 27.6 |
| Batches of 16 | 27.3 | 20.1 | 36.3 | 45.2 | 43.7 | 27.9 |
| Batches of 32 | 28.6 | 23.5 | 38.1 | 49.3 | 48.5 | 23.4 |
| The lock tried at each write | 20.7 | 16.7 | 32.2 | 35.6 | 38.3 | 27.6 |

A batch of 32 is a little faster on 2 threads, and leaves twice as many writes waiting once the
threads stop. The figures of 4 threads vary more from one JVM to the next than they differ
between the rows.

### What a pass writes, away from what every thread reads

Every thread reads the fields of the engine at each call. The hand of SIEVE was one of them, and
changed at each eviction, which took the cache line of the engine away from all the other
threads. `SieveMemoryCache`, short runs, 5 JVMs for each figure.

| | `write`, 2 threads | `write`, 4 threads | `write`, 8 threads | `readThrough`, 2 threads | `readThrough`, 4 threads | `readThrough`, 8 threads |
|---|---:|---:|---:|---:|---:|---:|
| The hand as a field of the engine | 20.1 | 24.7 | 29.5 | 47.1 | 68.9 | 62.0 |
| The hand in a cell of an array, between unused cells | 23.6 | 33.1 | 30.4 | 52.0 | 77.2 | 74.0 |

The same held for what the other objects of the policy kept in their fields: the two ends of a
list, the counts of the table, and the entries that leave. These objects are small, and the
collector puts them where it sees fit when it moves them for the last time, a few seconds after
the cache was created. In the slow launches below, the addresses of the objects showed the list
and the departures on the cache line of the reference to the log of the writes, which every
thread reads at each write. A launch was then slow for its whole run. Steady runs of 4 s on a
heap of 512 MB, 8 launches for each row, of which the slowest, the median and the fastest.

| | Fields: slowest | Median | Fastest | Cells between unused cells: slowest | Median | Fastest |
|---|---:|---:|---:|---:|---:|---:|
| FIFO `readThrough`, 8 threads | 48.0 | 88.6 | 92.9 | 86.7 | 87.8 | 88.8 |
| FIFO `write`, 8 threads | 32.8 | 54.0 | 55.1 | 49.2 | 52.3 | 53.4 |
| FIFO `write`, 4 threads | 23.9 | 45.3 | 47.4 | 45.5 | 47.1 | 47.3 |
| LRU `write`, 4 threads | 21.5 | 28.4 | 28.6 | 28.2 | 28.4 | 28.7 |
| SIEVE `write`, 4 threads | 22.8 | 30.4 | 31.9 | 31.3 | 31.6 | 34.7 |

The cells cost a thread that is alone a little, since it reaches them through one more reference.
Steady runs on a heap of 2 GB, median of 5 launches: the reads of an LRU cache go from 93.1 to 89.3,
its reads through from 36.0 to 34.6, and the writes of a FIFO cache stay at 32.4 and 32.3.

### Buckets of numbers

A bucket of `LfuMemoryCache` was an object, and an array held the bucket of each entry. A use
moves an entry to the next bucket, so it stored references in objects that the collector had
long moved to its old generation, which G1 tracks at each store. A bucket is five numbers in an
array, and a use stores no reference. Steady runs of 5 s on a heap of 2 GB, where the JVM moves
the cache at its first collection (`-XX:MaxTenuringThreshold=0`). Median of 4 launches.

| | `write`, 2 threads | `write`, 4 threads | `write`, 8 threads | `readThrough`, 4 threads | `read`, 1 thread | `read`, 8 threads |
|---|---:|---:|---:|---:|---:|---:|
| Buckets as objects | 22.8 | 26.6 | 25.9 | 54.6 | 58.7 | 607 |
| Buckets as numbers | 25.0 | 37.8 | 36.5 | 50.6 | 64.0 | 660 |

### The writes, before and after

The changes of the parts above together, from room after each write on. Before them, a pass
made room at its end, the thread that held the lock applied the writes of all, and what a pass
wrote was in fields. Steady runs of 5 s on a heap of 512 MB, of which the last 3 s count. Median
of 3 launches.

`write`:

| | 1 thread | 2 threads | 4 threads | 8 threads |
|---|---:|---:|---:|---:|
| `FifoMemoryCache`, before | 32.8 | 19.7 | 16.2 | 18.0 |
| `FifoMemoryCache`, after | 31.6 | 26.0 | 46.9 | 52.7 |
| `LruMemoryCache`, before | 25.0 | 17.7 | 16.3 | 16.2 |
| `LruMemoryCache`, after | 24.5 | 22.2 | 28.6 | 28.4 |
| `SieveMemoryCache`, before | 31.1 | 17.5 | 15.7 | 16.3 |
| `SieveMemoryCache`, after | 29.5 | 24.4 | 31.6 | 31.1 |
| `LfuMemoryCache`, before | 23.5 | 17.3 | 16.5 | 16.1 |
| `LfuMemoryCache`, after | 25.2 | 25.4 | 39.2 | 38.3 |

`readThrough`:

| | 1 thread | 2 threads | 4 threads | 8 threads |
|---|---:|---:|---:|---:|
| `FifoMemoryCache`, before | 37.6 | 28.2 | 27.7 | 28.7 |
| `FifoMemoryCache`, after | 38.0 | 39.2 | 73.0 | 88.3 |
| `LruMemoryCache`, before | 35.5 | 24.0 | 27.8 | 28.0 |
| `LruMemoryCache`, after | 34.9 | 37.0 | 50.0 | 50.0 |
| `SieveMemoryCache`, before | 62.9 | 33.8 | 38.6 | 39.0 |
| `SieveMemoryCache`, after | 61.5 | 51.6 | 75.7 | 74.4 |
| `LfuMemoryCache`, before | 33.3 | 30.7 | 32.6 | 32.2 |
| `LfuMemoryCache`, after | 35.6 | 43.9 | 61.9 | 61.9 |

### The launches that write slower

A launch draws the speed of its writes on several threads when its objects settle. The collector
moves the objects of a cache a few times, then leaves them in their final place. With G1 and a heap
of 2 GB, that is about ten seconds into a run, so a run can change speed during its measure. What a
pass writes is [kept away](#what-a-pass-writes-away-from-what-every-thread-reads) from what every
thread reads, which ended the slowest launches. What is left does not come from the lock of the
policy, which [was measured](#measured-and-dropped). In a slow launch the threads do not sleep more
than in a fast one, and their processors run a fixed computation in the same time. Which objects
make a launch slow was not found.

The collector weighs more than the launch. G1 tracks each reference that a thread stores in an old
object, and cleans what it tracked on threads of its own. Without its conditional card marks, the
Parallel collector writes in a table that all the threads share each time one of them stores a
reference. On the probe, a second of Caffeine writes on 4 threads gives 28.9 to 46.1 million entries
with G1, and 44.5 to 46.0 with the Parallel collector and its conditional card marks.

`write` on JMH, with 3 warm-up iterations and 5 measured iterations of 2 seconds. The lowest and the
highest launch, out of 5 launches with G1, 5 with the Parallel collector and 4 with its conditional
card marks.

| | FIFO, 4 threads | MRU, 4 threads | LIFO, 4 threads | FIFO, 8 threads | MRU, 8 threads | LIFO, 8 threads |
|---|---:|---:|---:|---:|---:|---:|
| G1 | 43.1 to 46.1 | 48.5 to 51.8 | 49.7 to 53.1 | 46.5 to 51.5 | 48.3 to 53.5 | 47.1 to 64.4 |
| Parallel | 27.9 to 31.6 | 33.3 to 36.9 | 30.4 to 33.5 | 28.3 to 31.1 | 32.4 to 36.2 | 28.6 to 33.4 |
| Parallel, with conditional card marks | 38.8 to 46.3 | 45.2 to 52.6 | 50.9 to 54.7 | 49.1 to 54.7 | 52.0 to 55.9 | 62.8 to 67.8 |

### Entries retired after the lock

A pass retired each entry that it evicted while it held the lock of the policy: it took the monitor
of the entry and wrote in it. Another thread wrote that entry last, most often, so the pass waited
for it to come from another processor, and every other writer waited for the lock. A pass that only
moves indexes hands its entries to `depart`, which retires them once the lock is released. `write`
on JMH, with 3 warm-up iterations and 5 measured iterations of 2 seconds, and 4 launches of each
engine in turn. The mean, then the lowest and the highest launch when they differ by more than 10%.

| | 1 thread | 2 threads | 4 threads | 8 threads |
|---|---:|---:|---:|---:|
| `FifoMemoryCache`, retired under the lock | 29.9 | 26.1 | 44.6 (40.0 to 47.0) | 52.4 (47.1 to 54.8) |
| `FifoMemoryCache`, retired after the lock | 31.4 | 26.1 | 40.2 (37.2 to 42.1) | 51.8 |
| `LruMemoryCache`, retired under the lock | 24.9 | 22.6 | 29.0 | 29.1 |
| `LruMemoryCache`, retired after the lock | 24.7 | 22.2 | 34.2 | 32.8 |

The processors that the JVM used:

| | 1 thread | 2 threads | 4 threads | 8 threads |
|---|---:|---:|---:|---:|
| `FifoMemoryCache`, retired under the lock | 1.00 | 2.01 | 4.00 | 5.57 |
| `FifoMemoryCache`, retired after the lock | 1.01 | 2.01 | 4.00 | 7.01 |
| `LruMemoryCache`, retired under the lock | 1.01 | 2.00 | 3.16 | 3.24 |
| `LruMemoryCache`, retired after the lock | 1.01 | 2.00 | 3.82 | 3.88 |

An LRU cache writes 18% more on 4 threads and 13% more on 8. A FIFO cache writes 10% less on 4
threads. On 8 threads it writes as much, with 7.0 processors instead of 5.6. On 1 and 2 threads, the
figures stay within 5% of each other.

### The table of the entries

The entries were the values of the `ConcurrentHashMap` of Koncurrent, which is the one of the JDK on
the JVM. Such a map keeps a node of its own for each key. A read went through the node to reach the
entry, and a write that added a key created both. In `EntryMap` the entry is the node, so a read
loads one object less and a new key creates one less. An entry of `LruMemoryCache` then takes 106
bytes instead of 130, as `jvmFootprint` measures them with regions of 8 MB. JMH, with 2 warm-up
iterations and 3 measured iterations of 1 second, and 2 launches of each engine in turn, of which
the mean.

`read`:

| | 1 thread | 2 threads | 4 threads | 8 threads |
|---|---:|---:|---:|---:|
| `FifoMemoryCache`, on the map of the JDK | 175 | 349 | 661 | 1093 |
| `FifoMemoryCache`, on `EntryMap` | 237 | 437 | 824 | 1438 |
| `LruMemoryCache`, on the map of the JDK | 87.1 | 188 | 407 | 674 |
| `LruMemoryCache`, on `EntryMap` | 102 | 213 | 469 | 772 |

`readThrough`:

| | 1 thread | 2 threads | 4 threads | 8 threads |
|---|---:|---:|---:|---:|
| `FifoMemoryCache`, on the map of the JDK | 34.9 | 40.0 | 68.0 | 80.9 |
| `FifoMemoryCache`, on `EntryMap` | 47.5 | 46.8 | 78.5 | 100 |
| `LruMemoryCache`, on the map of the JDK | 30.9 | 36.3 | 59.6 | 57.6 |
| `LruMemoryCache`, on `EntryMap` | 42.4 | 42.8 | 58.6 | 54.7 |

`write`:

| | 1 thread | 2 threads | 4 threads | 8 threads |
|---|---:|---:|---:|---:|
| `FifoMemoryCache`, on the map of the JDK | 31.7 | 25.8 | 42.7 | 52.7 |
| `FifoMemoryCache`, on `EntryMap` | 40.2 | 27.9 | 43.4 | 54.9 |
| `LruMemoryCache`, on the map of the JDK | 24.2 | 22.5 | 37.0 | 33.7 |
| `LruMemoryCache`, on `EntryMap` | 29.8 | 23.2 | 32.6 | 33.0 |

Every figure of a FIFO cache gains, and so do those of an LRU cache on 1 and 2 threads. An LRU cache
loses 12% of its writes on 4 threads. Its writes on 8 threads and its reads through on 4 and 8 lose
2 to 5%. Its threads then wait more for the lock of the policy: the writes of 4 threads use 3.4
processors instead of 4.0.

### A heap of deadlines

An expiring cache kept its entries in a list, in the order of their expiries. A write that renewed a
time to live moved its entry to the end of the list, under the lock of the policy. A read that
renewed a time to idle left a note for the same move in the read log, which drops notes when it is
full. An entry whose note was lost kept its place in the list with a later deadline, and the expired
entries behind it waited for it before they left the cache.

`Deadlines` is a heap of the indexes of the table, each with a time that is never after the deadline
of the entry at that index. A write or a read that renews an entry only gives it its new time. The
heap reads that time when the old deadline comes, and moves the index down. This part and the next
one compare the same two engines: the one of the parts above, and the one that has the changes of
both. `write` on JMH, with 2 warm-up iterations and 3 measured iterations of 1 second, and 4
launches of each engine in turn. The mean, then the lowest and the highest launch when they differ
by more than 10%.

| | 1 thread | 2 threads | 4 threads | 8 threads |
|---|---:|---:|---:|---:|
| `ExpiringMemoryCache`, a list of expiries | 26.5 | 14.0 (12.8 to 15.1) | 21.8 | 21.7 |
| `ExpiringMemoryCache`, a heap of deadlines | 52.2 | 21.0 | 26.7 | 25.3 |

The same workload on Kotlin/Native, with the program of the benchmarks module. 2 launches of each
engine in turn, of which the mean.

| | 1 thread | 2 threads | 4 threads | 8 threads |
|---|---:|---:|---:|---:|
| `ExpiringMemoryCache`, a list of expiries | 10.1 | 9.8 | 16.2 | 16.1 |
| `ExpiringMemoryCache`, a heap of deadlines | 19.1 | 17.4 | 23.6 | 16.0 |

On the JVM, `ExpiringMemoryCache` writes 97% more on one thread and 16% more on 8 threads, where the
clock holds the threads back. Its reads and its reads through stay within 6% of what they were. On
Kotlin/Native it writes 90% more on one thread, 46% more on 4 threads, and as much on 8 threads.

The times of an entry went with the list. Every entry held the time of its last write and the time
of its last read, whatever its cache. An entry holds the times that its cache needs: none in
`PlainEntry`, one in `TimedEntry` and two in `TwiceTimedEntry`. As `jvmFootprint` measures them with
regions of 32 MB, an entry of a cache with a capacity takes 65 bytes instead of 81, and one of
`LfuMemoryCache` 69 instead of 85. An entry of `ExpiringMemoryCache` takes 77 bytes instead of 81:
it holds one time less, and the heap holds 12 bytes for an index of the table where the list held 8.
On the JVM, `FifoMemoryCache` writes 2 to 7% more, and the writes of `LruMemoryCache`,
`LfuMemoryCache` and `SieveMemoryCache` move by -3% to +5%.

### A read with fewer calls

Kotlin/Native compiles the code as it is written, where the JVM reshapes what runs often. A small
function stays a call there, an open function is looked up at each call, and a field is loaded again
at each use once an array was written. A read went through `read`, `use` and `onHit`, an open
function that SIEVE overrode to mark its entry. `read` and `use` are inline functions, and `onHit`
is gone: a flag of the engine tells `use` to mark the entry. A list of indexes loads its array once
to move an index, and `LfuEngine` keeps the links of its buckets in an array of its own. `read` on
Kotlin/Native, with the program of the benchmarks module. 2 launches of each engine in turn, of
which the mean.

| | 1 thread | 2 threads | 4 threads | 8 threads |
|---|---:|---:|---:|---:|
| `LruMemoryCache`, before | 30.5 | 93.8 | 201 | 363 |
| `LruMemoryCache`, after | 50.1 | 115 | 230 | 393 |
| `LfuMemoryCache`, before | 24.3 | 75.7 | 193 | 350 |
| `LfuMemoryCache`, after | 32.2 | 93.0 | 213 | 348 |
| `SieveMemoryCache`, before | 82.8 | 159 | 300 | 523 |
| `SieveMemoryCache`, after | 101 | 199 | 362 | 625 |
| `FifoMemoryCache`, before | 83.1 | 159 | 296 | 518 |
| `FifoMemoryCache`, after | 102 | 194 | 370 | 624 |
| `ExpiringMemoryCache`, before | 35.1 | 67.8 | 128 | 222 |
| `ExpiringMemoryCache`, after | 37.4 | 72.9 | 137 | 233 |

`read` on JMH, as in the part above. The mean of 4 launches, then the lowest and the highest launch
when they differ by more than 10%.

| | 1 thread | 2 threads | 4 threads | 8 threads |
|---|---:|---:|---:|---:|
| `LruMemoryCache`, before | 103 | 220 (203 to 228) | 483 | 759 |
| `LruMemoryCache`, after | 106 | 235 | 489 | 775 (720 to 814) |
| `LfuMemoryCache`, before | 63.9 | 167 | 406 | 730 (668 to 805) |
| `LfuMemoryCache`, after | 71.2 | 188 | 447 | 763 |
| `SieveMemoryCache`, before | 244 | 464 | 842 (781 to 913) | 1343 (1261 to 1464) |
| `SieveMemoryCache`, after | 243 | 462 (400 to 485) | 891 | 1350 |
| `FifoMemoryCache`, before | 249 | 445 (424 to 477) | 857 (808 to 914) | 1442 |
| `FifoMemoryCache`, after | 247 | 469 (414 to 488) | 871 | 1385 |
| `ExpiringMemoryCache`, before | 89.5 | 26.5 | 31.1 | 30.2 |
| `ExpiringMemoryCache`, after | 84.2 (66.3 to 90.3) | 26.3 | 31.1 | 30.0 |

On Kotlin/Native, `SieveMemoryCache`, `FifoMemoryCache` and `LifoMemoryCache` read 19 to 26% more.
`LruMemoryCache` and `MruMemoryCache` read 8 to 64% more, the most on one thread. `LfuMemoryCache`
reads 33% more on one thread and 10% more on 4 threads, and as much on 8 threads. The reads through
move by -2% to +16%, and the writes of the caches with a capacity by -3% to +12%. On the JVM,
`LfuMemoryCache` reads 5 to 12% more. The reads of the other caches stay within 7% of what they
were. The reads through move by -3% to +5%, and `LruMemoryCache` loses the most.

### Arrays short of a power of two

The arrays of the policy doubled when they were full, so each held a power of two of cells. With its
header, such an array is a few bytes more than a power of two. The G1 collector gives whole regions
of the heap to an array of more than half a region. So in a cache of a million entries, with regions
of 8 MB, an array of 4 MB and its header took a region, and one of 8 MB took two.

A table of the policy has 24 indexes less than a power of two, and keeps that distance when it
grows. Each of its arrays then fits in a power of two of bytes, header included, and the collector
wastes nothing. `jvmFootprint`, with regions of 32 MB, which no array of these caches fills by half,
then with regions of 8 MB. Bytes for an entry beyond its key and its value, in a cache of a million
entries. Lower is better.

| | Regions of 32 MB | Regions of 8 MB, powers of two | Regions of 8 MB, 24 indexes less |
|---|---:|---:|---:|
| A cache with a capacity | 65 | 90 | 73 |
| `LfuMemoryCache` | 69 | 98 | 77 |
| `ExpiringMemoryCache` | 77 | 107 | 86 |

The table of the map keeps a power of two of bins, which its hash needs. At a million entries it is
8 MB and its header, and takes two regions of 8 MB. These are the 8 bytes that an entry of a cache
with a capacity still takes there beyond its 65.

The speed of the two engines. `readThrough` and `write` on JMH, with 3 warm-up iterations and 5
measured iterations of 1 second. Each engine ran in 3 JVMs, 3 times in turn. The mean of the 9 JVMs.

| | FIFO `readThrough`, 1 thread | LRU `readThrough`, 1 thread | LFU `readThrough`, 1 thread | LRU `readThrough`, 4 threads | FIFO `write`, 1 thread | LRU `write`, 1 thread | SIEVE `write`, 1 thread | LRU `write`, 4 threads |
|---|---:|---:|---:|---:|---:|---:|---:|---:|
| Powers of two | 48.2 | 42.7 | 36.9 | 57.7 | 40.3 | 30.2 | 35.7 | 34.7 |
| 24 indexes less | 49.0 | 41.9 | 37.2 | 56.8 | 40.9 | 30.4 | 35.6 | 33.2 |

The engine stays within 2% of its speed, except for the writes of `LruMemoryCache` on 4 threads,
which lose 4%. Why they do was not found. [Entries with unused fields](#measured-and-dropped)
between them did not bring it back.

### A pass that the JVM merges

The JVM merges a function that runs often into its caller, unless its bytecode is longer than 325
bytes. `applyReads`, which applies the reads of the log, took 477 bytes, and `reconcile`, which
applies a write, 407. Each held a copy of the function that moves an entry to the end of its list,
which is inline for [Kotlin/Native](#a-read-with-fewer-calls). So the JVM compiled each of them
apart, and a pass called them.

`applyReads` only goes through the rings of the log, and `applyRing` applies the reads of one ring.
`reconcile` calls `moveToLast`, a function of the engine, instead of holding the copy. They take
282, 241 and 264 bytes. `read`, `readThrough` and `write` on JMH, with 3 warm-up iterations and 5
measured iterations of 1 second. Each engine ran in 3 JVMs, 3 times in turn. The mean of the 9 JVMs.

| | LRU `read`, 1 thread | LFU `read`, 1 thread | FIFO `readThrough`, 1 thread | LRU `readThrough`, 1 thread | LFU `readThrough`, 1 thread | FIFO `write`, 1 thread | LRU `write`, 1 thread | LFU `write`, 1 thread |
|---|---:|---:|---:|---:|---:|---:|---:|---:|
| A pass in two long functions | 107 | 70.5 | 48.7 | 42.4 | 36.8 | 38.7 | 29.6 | 28.9 |
| A pass in functions short enough to merge | 106 | 70.1 | 48.4 | 43.7 | 38.3 | 38.8 | 30.8 | 29.9 |

| | FIFO `readThrough`, 4 threads | LRU `readThrough`, 4 threads | LFU `readThrough`, 4 threads | FIFO `write`, 4 threads | LRU `write`, 4 threads | LFU `write`, 4 threads |
|---|---:|---:|---:|---:|---:|---:|
| A pass in two long functions | 80.0 | 56.7 | 59.5 | 46.2 | 33.7 | 38.6 |
| A pass in functions short enough to merge | 79.1 | 56.5 | 64.0 | 46.6 | 33.0 | 40.3 |

`LfuMemoryCache` reads through and writes 3 to 8% more. `LruMemoryCache` reads through and writes 3
to 4% more on one thread, and loses 1 to 2% on its reads on one thread and on its writes on 4
threads. The other figures stay within 1.1% of what they were. On Kotlin/Native, where nothing is
merged, the two engines run at the same speed: the reads, the reads through and the writes of LRU,
LFU, FIFO and `ExpiringMemoryCache` on 1 to 8 threads stay within 4% of each other, 2 or 3 launches
of each in turn. The reads of `LfuMemoryCache` on 2 threads are left out. They vary by more than
that from one launch to the next of one program.

### Monitors made of numbers

Kotlin/Native gives no monitor to an object. The entries of all the caches shared 64 `ReentrantLock`
of Koncurrent, by their identity hash code. What a thread does under the monitor of an entry is a
few instructions long. A lock does more than that needs: it knows its thread, counts how many times
it came in, and wakes the threads that wait. With 64 locks, the threads that write different entries
of a cache also met on one lock.

The monitors are 4 096 numbers in one array. A thread takes a free monitor with one comparison, and
frees it with one store. A thread that finds it taken tries 128 times, then sleeps for 50
microseconds between two tries. `write` on Kotlin/Native, with the program of the benchmarks module.
3 launches of each program in turn. The mean, then the lowest and the highest launch when they
differ by more than 10%.

| | 1 thread | 2 threads | 4 threads | 8 threads |
|---|---:|---:|---:|---:|
| `ExpiringMemoryCache`, 64 locks | 19.0 | 17.5 | 24.0 | 16.8 |
| `ExpiringMemoryCache`, 4 096 numbers | 22.6 | 25.4 | 41.3 | 49.9 |
| `FifoMemoryCache`, 64 locks | 13.5 | 11.4 | 17.9 | 17.5 |
| `FifoMemoryCache`, 4 096 numbers | 15.8 | 15.6 | 25.2 | 29.8 |
| `LruMemoryCache`, 64 locks | 11.7 | 10.5 | 16.1 | 13.6 (12.2 to 14.4) |
| `LruMemoryCache`, 4 096 numbers | 13.4 | 13.8 | 23.0 | 22.9 |

The writes gain 14 to 19% on one thread, 41 to 72% on 4 threads and 68 to 197% on 8 threads.
`ExpiringMemoryCache` wrote less on 8 threads than on 4, and writes more. A read through that misses
writes its value, so the reads through of `LruMemoryCache` and `LfuMemoryCache` gain 9% on one
thread and 39 to 47% on 8 threads, 2 launches of each program in turn. A read takes no monitor. The
reads of `LruMemoryCache` and `ExpiringMemoryCache`, and the reads through of `ExpiringMemoryCache`,
which keeps every key, stay within 3% of what they were.

Threads that all write one key ask for one monitor at each write, which is the worst case of a
monitor. `write` of one key on Kotlin/Native, in a copy of the program of the benchmarks module that
is not in the repository. The engine before this part, with its 64 locks, then the engine as it is
released, whose `ExpiringMemoryCache` also reads [the clock](#a-clock-without-marks) without a mark.
3 launches of each program in turn. The mean, then the lowest and the highest launch when they
differ by more than 10%.

| | 1 thread | 2 threads | 4 threads | 8 threads |
|---|---:|---:|---:|---:|
| `ExpiringMemoryCache`, 64 locks | 23.6 | 12.7 | 12.5 | 13.5 |
| `ExpiringMemoryCache`, 4 096 numbers | 36.1 (33.9 to 37.7) | 33.5 | 32.1 | 29.8 |
| `FifoMemoryCache`, 64 locks | 40.1 | 20.1 | 20.2 (18.3 to 21.2) | 23.5 |
| `FifoMemoryCache`, 4 096 numbers | 51.7 (45.6 to 55.3) | 47.5 (42.2 to 50.8) | 46.5 (42.1 to 49.7) | 43.1 (37.8 to 45.8) |
| `LruMemoryCache`, 64 locks | 22.9 | 16.5 | 15.2 (14.3 to 16.9) | 19.2 |
| `LruMemoryCache`, 4 096 numbers | 24.6 (21.5 to 26.3) | 34.8 (31.4 to 37.1) | 19.3 (14.8 to 21.8) | 31.2 (27.9 to 33.0) |

The fewest writes that one thread does in a round of one second, over the rounds of the 3
launches, warm-up included. Millions of writes.

| | 2 threads | 4 threads | 8 threads |
|---|---:|---:|---:|
| `ExpiringMemoryCache`, 64 locks | 6.3 | 3.0 | 1.6 |
| `ExpiringMemoryCache`, 4 096 numbers | 13.9 | 5.9 | 2.8 |
| `FifoMemoryCache`, 64 locks | 9.9 | 4.5 | 2.9 |
| `FifoMemoryCache`, 4 096 numbers | 17.9 | 9.7 | 4.3 |
| `LruMemoryCache`, 64 locks | 7.4 | 1.7 | 2.3 |
| `LruMemoryCache`, 4 096 numbers | 5.3 | 1.3 | 2.9 |

With the locks, 2 to 8 threads write 41 to 50% less in an `ExpiringMemoryCache` or a
`FifoMemoryCache` than one thread does. With the numbers they write 7 to 17% less. On 2 to 8
threads, the three caches write 1.3 to 2.6 times as much with the numbers as with the locks. No
thread is left out: the slowest thread of `ExpiringMemoryCache` and `FifoMemoryCache` writes 1.5 to
2.2 times as much as with the locks. The one of `LruMemoryCache` writes 20 to 29% less on 2 and 4
threads, where its 3 launches do not agree, and 29% more on 8 threads.

### A clock without marks

A cache with expiry read the time through a mark of `TimeSource.Monotonic`. The mark gives a
`Duration`, which the engine turned back into nanoseconds. On Kotlin/Native that arithmetic costs
more than the clock: in a loop on the machine of these tables, a time read through a mark takes 19
ns, and the clock of the system 8 ns.

`monotonicNanos` reads the clock of the platform without a mark: `System.nanoTime` on the JVM and
Android, and `clock_gettime_nsec_np` on the Apple platforms, which is the clock that Kotlin reads
there. The other platforms keep the mark, and so does a cache that is given another time source.
`ExpiringMemoryCache` on Kotlin/Native, with the program of the benchmarks module. 3 launches of
each program in turn. The mean, then the lowest and the highest launch when they differ by more than
10%.

| | 1 thread | 2 threads | 4 threads | 8 threads |
|---|---:|---:|---:|---:|
| `read`, a mark | 37.0 | 72.5 | 138 | 233 |
| `read`, the clock | 50.2 | 99.5 | 194 | 351 |
| `readThrough`, a mark | 28.1 | 50.4 | 77.9 | 95.3 |
| `readThrough`, the clock | 37.4 | 61.7 | 91.8 | 105 |
| `write`, a mark | 22.5 | 25.2 | 41.5 | 47.7 (44.1 to 49.6) |
| `write`, the clock | 31.1 | 31.3 | 48.4 | 57.9 |

On the JVM, on one thread. `read`, `readThrough` and `write` on JMH, with 3 warm-up iterations and 5
measured iterations of 1 second. Each engine ran in 3 JVMs, 3 times in turn. The mean of the 9 JVMs.

| | `read` | `readThrough` | `write` |
|---|---:|---:|---:|
| `ExpiringMemoryCache`, a mark | 89.2 | 65.4 | 54.2 |
| `ExpiringMemoryCache`, the clock | 89.7 | 70.6 | 63.5 |

On Kotlin/Native, `ExpiringMemoryCache` reads 35 to 51% more, reads through 10 to 33% more and
writes 17 to 38% more. On the JVM, one thread reads as much, reads through 8% more and writes 17%
more. Why its reads do not gain was not looked into. The JVM was not measured on more threads, where
its clock holds the threads back.

### No code of the caller under a monitor

Two places ran code of the caller under a monitor. `EntryMap.putIfAbsent` compared the keys of a bin
under the lock of the bin. A write of a key that the cache holds read the time under the monitor of
its entry, and the time source may be one of the caller. Such code may call a cache. A monitor of
the JVM lets its thread in again. A number does not, and the thread would wait for itself as soon as
the two entries share a monitor.

`putIfAbsent` compares the keys before it takes the lock. Under the lock, it checks that the bin
still ends with the last entry that it compared, and starts again otherwise. A write reads the time
first, before it looks for its entry. So a monitor does not have to know its thread. One that does
takes a third more time at each use, as [Measured and dropped](#measured-and-dropped) tells. `write`
on Kotlin/Native, with the program of the benchmarks module. 3 launches of each program in turn. The
mean, then the lowest and the highest launch when they differ by more than 10%.

| | 1 thread | 2 threads | 4 threads | 8 threads |
|---|---:|---:|---:|---:|
| `ExpiringMemoryCache`, the time read under the monitor | 31.3 | 31.5 | 48.9 | 58.3 |
| `ExpiringMemoryCache`, the time read before the monitor | 29.7 (24.1 to 32.7) | 32.6 | 49.6 | 58.5 |
| `ExpiringMemoryCache`, the time read first | 34.3 | 32.4 | 50.1 | 58.9 |
| `FifoMemoryCache`, the time read under the monitor | 16.5 | 15.7 | 25.3 | 29.6 |
| `FifoMemoryCache`, the time read before the monitor | 14.7 (11.2 to 16.4) | 15.5 (14.4 to 16.1) | 24.6 | 29.7 |
| `FifoMemoryCache`, the time read first | 16.3 | 15.8 | 25.4 | 29.8 |

On the JVM. `write` and `readThrough` on JMH, with 3 warm-up iterations and 5 measured iterations of
1 second. Each engine ran in 3 JVMs, 3 times in turn. The mean of the 9 JVMs.

| | Expiring `write`, 1 thread | Expiring `write`, 2 threads | Expiring `readThrough`, 1 thread | FIFO `write`, 1 thread |
|---|---:|---:|---:|---:|
| Keys compared and time read under the monitors | 62.5 | 21.7 | 72.6 | 40.2 |
| Keys compared before the lock | 64.0 | 21.8 | 72.6 | 39.8 |
| Time read before the monitor | 57.2 | 21.9 | 72.1 | 39.7 |
| Keys compared before the lock, time read before the monitor | 57.0 | 21.6 | 72.9 | 39.6 |
| Keys compared before the lock, time read first | 59.7 | 21.2 | 70.7 | 39.6 |

Comparing the keys before the lock changes no figure by more than 2%. In another session, with the
time read before the monitor, the reads through and the writes of `FifoMemoryCache` and
`LruMemoryCache` moved by -2% to +2% on Kotlin/Native, on 1 to 8 threads, and by -1% to +1% on the
JVM, on 1 and 4 threads.

Where a write reads the time matters to `ExpiringMemoryCache` on one thread, on both platforms, and
not the same way. With the time read first, it writes 10% more on Kotlin/Native. On the JVM it
writes 5% less than with the time read under the monitor, and 9% less with the time read right
before the monitor. The reason was not looked into. On 2 threads the JVM figures stay within 2%. The
reads through of `ExpiringMemoryCache` never write once the cache holds its keys, so their two last
rows run the same code: they differ by 3%, which tells what two builds of one code may differ by.

### Measured and dropped

**A pass that goes on for the writes of the others.** A thread that held the lock kept it for a
while, and applied the batches that the other threads noted meanwhile. One thread then did the
upkeep for all, as a thread of its own would. It gained on some workloads and lost on others.
Short runs, 3 JVMs for each figure, with room still made at the end of a pass.

| | `write`, 2 threads | `write`, 4 threads | `write`, 8 threads | `readThrough`, 2 threads | `readThrough`, 4 threads | `readThrough`, 8 threads |
|---|---:|---:|---:|---:|---:|---:|
| `LruMemoryCache`, a pass that releases the lock at once | 15.9 | 20.7 | 20.0 | 23.5 | 36.5 | 37.2 |
| `LruMemoryCache`, a pass that goes on | 16.4 | 16.9 | 17.7 | 27.0 | 44.0 | 42.0 |

**A thread that does nothing but the upkeep.** An added thread took the lock in a loop, and
applied the writes of all the others, to tell what a cache would gain from a thread of its own.
It only helped a FIFO cache on 2 threads. Short runs, 3 JVMs for each figure.

| | LRU `write`, 2 threads | LRU `write`, 4 threads | LRU `write`, 8 threads | FIFO `write`, 2 threads | FIFO `write`, 4 threads | FIFO `write`, 8 threads |
|---|---:|---:|---:|---:|---:|---:|
| The threads that write do the upkeep | 21.9 | 28.6 | 28.1 | 25.3 | 45.7 | 56.0 |
| One more thread does the upkeep | 21.7 | 26.7 | 22.7 | 28.1 | 38.3 | 48.9 |

**A lock whose state is between unused cells.** The state of the lock of the policy is a field
of an object of the JDK, which every thread reads at each write. A lock that keeps it in a cell
of an array, 32 unused cells away from each end, was no faster, and its runs slowed down as
often. `write` on JMH, with 3 warm-up iterations and 5 measured iterations of 2 seconds, and 4
runs of each lock in turn, of which the mean.

| | FIFO, 4 threads | FIFO, 8 threads | MRU, 4 threads | MRU, 8 threads | LIFO, 4 threads | LIFO, 8 threads | LFU, 4 threads | LFU, 8 threads |
|---|---:|---:|---:|---:|---:|---:|---:|---:|
| `ReentrantLock` | 44.6 | 50.8 | 48.0 | 52.7 | 52.6 | 60.0 | 35.4 | 34.9 |
| A lock with its state between unused cells | 39.5 | 46.7 | 50.1 | 48.2 | 52.1 | 58.2 | 35.5 | 32.2 |

**A log of the writes made of short-lived segments.** A thread stored its entries in a segment
that it created for each batch, so that the collector had no store to track: a segment is as
young as its entries. It was slower, most likely because each thread then stores its segment,
at each batch, in one array that all of them read at each write. That cause was not verified.
Steady runs as for the buckets of LFU, median of 5 launches.

| | FIFO `write`, 4 threads | FIFO `write`, 8 threads | LRU `write`, 4 threads | SIEVE `write`, 4 threads |
|---|---:|---:|---:|---:|
| Rings that last | 44.3 | 54.4 | 28.3 | 31.4 |
| A segment for each batch | 38.8 | 41.0 | 25.5 | 28.0 |

**Renewals that wait for a batch.** With the list of expiries, a write that gave a new value to a
key of `ExpiringMemoryCache` moved its entry in the list, at once when the lock was free. Such
writes were made to wait for a batch in a log of their own, even with the lock free, since nothing
but that order depended on them. It gained 37% on 2 threads and nothing elsewhere. The fourth row
leaves the policy out of such a write, which was wrong with a list. It told what the move cost, and
what an order that needs no move would give. [A heap of deadlines](#a-heap-of-deadlines) is such an
order. `write` on JMH, with 2 warm-up iterations and 3 measured iterations of 1 second, and 4
launches of each engine in turn. The mean, then the lowest and the highest launch when they differ
by more than 10%. Caffeine is the mean of the 16 launches.

| | 1 thread | 2 threads | 4 threads | 8 threads |
|---|---:|---:|---:|---:|
| `ExpiringMemoryCache`, a renewal applied at once | 26.2 (23.0 to 29.6) | 13.2 | 22.1 | 21.9 |
| `ExpiringMemoryCache`, renewals applied by batches of 16 | 25.9 | 18.1 | 22.5 | 22.5 |
| `ExpiringMemoryCache`, renewals applied by batches of 48 | 26.2 | 19.7 | 23.0 | 20.8 |
| `ExpiringMemoryCache`, a renewal that leaves the policy alone | 50.8 | 20.7 | 26.7 | 25.0 |
| Caffeine with expiry | 44.9 (33.2 to 46.1) | 22.0 | 28.3 | 25.2 |

**Other monitors for Kotlin/Native.** [Monitors made of numbers](#monitors-made-of-numbers) has the
monitors that the entries share. These were measured against them, in two sessions. `write` on
Kotlin/Native, with the program of the benchmarks module. 3 launches of each program in turn. The
mean, then the lowest and the highest launch when they differ by more than 10%.

| | 1 thread | 2 threads | 4 threads | 8 threads |
|---|---:|---:|---:|---:|
| `ExpiringMemoryCache`, 64 locks | 19.0 | 17.5 | 24.0 | 16.8 |
| `ExpiringMemoryCache`, 4 096 locks | 16.8 (15.6 to 17.4) | 21.9 | 35.9 | 41.2 |
| `ExpiringMemoryCache`, 4 096 numbers, 128 tries before a sleep | 22.6 | 25.4 | 41.3 | 49.9 |
| `ExpiringMemoryCache`, 4 096 numbers, no try | 22.6 | 23.8 | 32.2 | 45.2 |
| `ExpiringMemoryCache`, 1 024 numbers, 128 tries | 22.6 | 24.7 | 39.9 | 46.9 |
| `FifoMemoryCache`, 64 locks | 13.5 | 11.4 | 17.9 | 17.5 |
| `FifoMemoryCache`, 4 096 locks | 11.5 (9.9 to 12.5) | 13.0 | 20.7 | 23.3 |
| `FifoMemoryCache`, 4 096 numbers, 128 tries before a sleep | 15.8 | 15.6 | 25.2 | 29.8 |
| `FifoMemoryCache`, 4 096 numbers, no try | 15.9 | 15.5 | 22.7 | 30.0 |
| `FifoMemoryCache`, 1 024 numbers, 128 tries | 15.9 | 15.2 | 24.7 | 28.5 |
| `LruMemoryCache`, 64 locks | 11.7 | 10.5 | 16.1 | 13.6 (12.2 to 14.4) |
| `LruMemoryCache`, 4 096 locks | 9.9 (8.7 to 10.6) | 11.6 | 18.7 | 20.2 |
| `LruMemoryCache`, 4 096 numbers, 128 tries before a sleep | 13.4 | 13.8 | 23.0 | 22.9 |
| `LruMemoryCache`, 4 096 numbers, no try | 13.3 | 13.6 | 21.1 | 22.5 |
| `LruMemoryCache`, 1 024 numbers, 128 tries | 13.3 | 13.6 | 22.5 | 22.7 |

| | 1 thread | 2 threads | 4 threads | 8 threads |
|---|---:|---:|---:|---:|
| `ExpiringMemoryCache`, 4 096 numbers, 128 tries before a sleep | 22.8 | 25.5 | 42.0 | 50.8 |
| `ExpiringMemoryCache`, 4 096 numbers, 16 tries | 22.3 | 23.9 | 32.8 | 46.8 |
| `ExpiringMemoryCache`, 4 096 numbers, 1 024 tries | 22.5 | 25.3 | 41.6 | 51.0 |
| `ExpiringMemoryCache`, 16 384 numbers, 128 tries | 22.3 | 26.1 | 42.7 | 50.6 |
| `ExpiringMemoryCache`, a number picked by the hash of the key | 22.1 | 24.5 | 40.1 | 48.6 |
| `ExpiringMemoryCache`, a number that holds its thread, which comes in again | 20.7 (18.6 to 22.0) | 24.8 | 41.1 | 49.3 |
| `FifoMemoryCache`, 4 096 numbers, 128 tries before a sleep | 15.9 | 15.6 | 25.5 | 30.3 |
| `FifoMemoryCache`, 4 096 numbers, 16 tries | 15.5 (14.5 to 16.3) | 15.2 | 23.0 | 29.2 |
| `FifoMemoryCache`, 4 096 numbers, 1 024 tries | 16.1 | 15.6 | 25.4 | 28.8 |
| `FifoMemoryCache`, 16 384 numbers, 128 tries | 15.9 | 15.9 | 26.1 | 30.2 |
| `FifoMemoryCache`, a number picked by the hash of the key | 15.5 | 15.3 | 24.9 | 29.2 |
| `FifoMemoryCache`, a number that holds its thread, which comes in again | 14.8 (13.7 to 15.6) | 15.1 | 24.8 | 29.4 |
| `LruMemoryCache`, 4 096 numbers, 128 tries before a sleep | 13.4 | 13.9 | 23.1 | 23.0 |
| `LruMemoryCache`, 4 096 numbers, 16 tries | 12.6 (11.9 to 13.4) | 13.2 | 21.2 | 22.5 |
| `LruMemoryCache`, 4 096 numbers, 1 024 tries | 13.2 | 13.7 | 23.2 | 22.9 |
| `LruMemoryCache`, 16 384 numbers, 128 tries | 13.2 | 14.0 | 23.7 | 23.2 |
| `LruMemoryCache`, a number picked by the hash of the key | 12.8 | 13.6 | 22.6 | 22.9 |
| `LruMemoryCache`, a number that holds its thread, which comes in again | 12.2 (11.3 to 12.8) | 13.3 | 22.5 | 22.7 |

4 096 locks are 26 to 27% slower than 4 096 numbers on one thread, and 12 to 22% slower on more.
With no try before a sleep, or with 16, the three caches write 8 to 22% less on 4 threads. 1 024
tries change nothing. 1 024 numbers lose 1 to 6% on 2 to 8 threads, and 16 384 numbers give -2% to
+3%, for 64 KB instead of 16. A number picked by the hash of the key, which the entry holds, is 0 to
5% slower than one picked by the address of the entry. A number that holds its thread lets it in
again, as a lock does. One use of a free monitor then takes 4.4 ns instead of 3.4, in a loop that
takes 0.7 ns without a monitor. One thread writes 7 to 9% less in the mean of its three launches,
one of which was slow, and 3 to 5% less in the two others.
[No code of the caller](#no-code-of-the-caller-under-a-monitor) runs under a monitor instead.

**Entries with unused fields.** Two entries that follow each other in memory share a cache line, so
a thread that writes one slows the threads that read the other. Two unused fields of 8 bytes in each
entry keep more of them apart. It was measured for the
[writes of LRU on 4 threads](#arrays-short-of-a-power-of-two), and gave nothing that the 16 bytes
are worth. `write` and `readThrough` on JMH, with 3 warm-up iterations and 5 measured iterations of
1 second. Each engine ran in 3 JVMs, 3 times in turn. The mean of the 9 JVMs.

| | LRU `write`, 1 thread | LRU `write`, 2 threads | LRU `write`, 4 threads | LRU `write`, 8 threads | LRU `readThrough`, 4 threads |
|---|---:|---:|---:|---:|---:|
| `LruMemoryCache` | 30.6 | 23.8 | 32.9 | 31.8 | 55.0 |
| `LruMemoryCache`, entries with unused fields | 29.9 | 24.2 | 33.4 | 32.2 | 55.2 |

**A JVM that merges longer functions.** While `applyReads` was still
[too long to merge](#a-pass-that-the-jvm-merges), the JVM was told to merge functions of 480 bytes,
with `-XX:FreqInlineSize=480`. One thread gains 1 to 2%, and several threads lose 3 to 7%. A library
does not set the options of the JVM anyway. `read`, `readThrough` and `write` on JMH, with 3 warm-up
iterations and 5 measured iterations of 1 second. Each engine ran in 3 JVMs, 3 times in turn. The
mean of the 9 JVMs.

| | LRU `read`, 1 thread | LRU `readThrough`, 1 thread | LRU `write`, 1 thread | LRU `write`, 2 threads | LRU `readThrough`, 4 threads | LRU `write`, 4 threads | LFU `write`, 4 threads |
|---|---:|---:|---:|---:|---:|---:|---:|
| The limit of the JVM, 325 bytes | 105 | 42.8 | 30.3 | 24.0 | 56.9 | 34.0 | 38.8 |
| A limit of 480 bytes | 107 | 43.2 | 31.0 | 22.9 | 54.1 | 31.7 | 37.7 |
