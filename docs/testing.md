# Testing

How Kachette is verified. [CONTRIBUTING.md](../CONTRIBUTING.md#building) tells how to run the
tests.

## Where the tests run

A complete `./gradlew build` compiles every target, checks the public API against its record,
and runs the tests of the targets that the machine can run.

| Targets | Suites |
|---|---|
| `jvm` | Contract, strategies, stress and linearizability |
| `android`, on the host | Contract, strategies and stress |
| Native: Apple, Linux, Windows | Contract, strategies and stress |
| `js`, `wasmJs`, `wasmWasi` | Contract and strategies |

The JS and Wasm targets have one thread, so the stress suites do not run there.

The [`Run tests`](https://github.com/manriif/kachette/actions/workflows/test.yml) workflow of
GitHub Actions runs the tests for every pull request, on three systems.

| Job | Machine | What it runs |
|---|---|---|
| `test-linux` | Linux | The JVM, Android host, JS, Wasm and `linuxX64` tests |
| `test-windows` | Windows | The `mingwX64` tests |
| `test-macos` | macOS | The check of the public API of every target, and the `macosArm64` and Apple simulator tests |

## Suites

The suites of `commonTest` and `concurrentTest` are abstract classes, which a subclass runs on
each cache. So every cache meets the same contract.

| Suites | Targets | What they check |
|---|---|---|
| `MemoryCacheContractTest`, run by each `*MemoryCacheTest` | All | Reads and writes, `toMap` as a copy, `getOrPut` and its failures, a computation that updates its own key, a value computed during a `clear` or a `close`, the listener with each cause, its timing, its calls to the cache and its failures, closing, the time to live and the time to idle, `removeExpired` and the delay it returns |
| `BoundedMemoryCacheContractTest`, run by each bounded cache | All | The capacity in entries and in weight, a weight that stays within the capacity over 10 000 random writes and removals, a written entry that is never its own victim, values heavier than the capacity, a capacity of zero, negative weights, the expired entries that leave before any eviction, `backOff`: the share that it keeps, its limit, how the limit grows back, and a value heavier than the limit |
| `FifoMemoryCacheTest`, `LifoMemoryCacheTest`, `LruMemoryCacheTest`, `MruMemoryCacheTest`, `LfuMemoryCacheTest`, `SieveMemoryCacheTest` | All | The order of eviction of each strategy, and which calls count as a use |
| `ExpiringMemoryCacheTest` | All | A cache without capacity, which never evicts |
| `EntryMapTest` | All | The table of the entries on one thread: an entry found once added, a second entry of a key refused, removals at any place of a bin, entries that stay found while the table grows, and a bin that splits in two |
| `DeadlinesTest` | All | The heap of the expiries: the nearest time first, whatever the additions and the postponements |
| `ClockTest` | All | The clock that the engine reads: the time between two of its reads is the one that `TimeSource.Monotonic` gives |
| `MemoryCacheStressTest`, run by each `*MemoryCacheStressTest` | With threads | 8 threads: one computation per key, every value handed to the listener once with and without expiry, reads that only see the values of their key, updates that wait for a computation, threads that wait for a computation and get its value, a close during a computation, an interrupt during a wait, entries that leave on time once the threads renewed the others by reads or by writes |
| `BoundedMemoryCacheStressTest` | With threads | A weight within the capacity, read by one thread while 8 others write. Once 8 threads are done, a policy that counts exactly the entries of the map, within the capacity. Each one on a small cache, whose writes all reach the policy at once, and on a cache large enough for its writes to wait in the log |
| `EntryMapStressTest` | With threads | Entries that are never hidden nor lost while 4 threads add and remove theirs, 2 threads read the ones that stay, and the table grows 12 times |
| `ThreadsTest` | With threads | The monitor of an entry: 8 threads that count under it lose no count, and a monitor is free again once its action failed |
| `MonitorsTest` | Native | The monitors that the entries share on Kotlin/Native: the entries of each kind use more than half of them, and none is taken while the keys are compared or while a time source is read |
| `*LinearizabilityTest` | JVM | Linearizability, below |
| `MemoryPressureTest` | All | The responses to the memory pressure return the cache with its type, and check their arguments |
| `WatchesTest` | With threads | The responses to signals that the tests send: the share kept at each level, the limit and its recovery, the background that leaves the limit, the order of the evictions, a clear from `Critical` by default and from a given level, a failing listener among other caches |
| `HeapSignalsTest` | JVM | The levels that a heap tells: none under 80% of its maximum, a level that lasts passes again after 10 s, and a more severe one at once |
| `JvmMemoryPressureTest` | JVM | A watched cache can be garbage collected, and watching sets a threshold on the old generation only. In a JVM of its own, a survivor space that stays full cuts no cache, and a runtime without the module `java.management` does not fail |
| `AndroidMemoryPressureTest` | Android, on the host | The thread that watches the heap hears of each collection |
| `AppleMemoryPressureTest` | Apple | A cache responds to `Background` when the notification of the background is posted |
| `IosMemoryPressureTest` | iOS | The name of that notification is the one that UIKit gives it |
| `LinuxMemoryPressureTest` | Linux | A file that is no pressure file, like `/dev/null`, is not watched |

The single thread suites check that a cache follows its strategy exactly. The stress suites
check what holds with several threads: no value is lost or handed back twice, the policy catches
up with the map, and the weight that the policy counts stays within the capacity. They do not
check which entry leaves while threads write at once, which
[depends on the order in which the cache applies the writes](design.md#what-several-threads-change).

The stress suite of every cache also hands each value to the listener once on a cache of 4 096
entries, where the writes that meet a busy policy [wait in the log](design.md#writes). No test
can make one write wait on purpose: nothing of the application runs under the lock of the
policy, so only threads that compete reach that path.

The real memory signals of the platforms cannot be raised by a test. The suites of
`kachette-pressure` send the signals themselves, and the first registration of each run starts
the source of the platform, which shows that it starts without failing. Three tests come closer
to a real signal:

- **A JVM of its own.** A JVM takes its collector and its modules when it starts. So
  `JvmMemoryPressureTest` starts one with the Serial collector, where short-lived data keeps the
  survivor space full, and one without the module `java.management`.
- **The notification of UIKit.** `AppleMemoryPressureTest` posts the notification that UIKit
  posts when an app enters the background.
- **A real collection.** `AndroidMemoryPressureTest` runs the thread that watches the heap on
  the JVM of the host, which is not the runtime of a device.

No test covers the Windows source beyond its start, nor the triggers of Linux.

## Linearizability

The `*LinearizabilityTest` classes of `jvmTest` check with
[Lincheck](https://github.com/JetBrains/lincheck) that the calls on a key are linearizable in
each cache. Lincheck runs random scenarios of operations from two threads. Then it looks for an
order in which the same operations, run one after the other, give the same results. It explores
the interleavings with its model checker, and runs them on real threads with its stress mode.

The operations are `get`, `containsKey`, `put`, `remove` and `getOrPut`, on four keys. This
covers the reads without a lock, the writes in place under the monitor of an entry, the
retirement of an entry, the waits for a computation, and the logs of the policy.

What it does not cover:

- **Evictions.** The caches of the test hold every key. Which entry leaves while threads write
  at once depends on the order in which the cache applies their writes, which a run on one
  thread cannot tell. The stress suites check what must hold whatever that order.
- **`size`, `toMap` and `clear`.** `size` tells what the policy holds, which follows the map
  from a few writes behind. The others go through the keys one after the other, by design.
- **The listener.** It runs outside the locks, so the order in which it gets the values is not
  the order of the calls.
- **The expiry.** Lincheck has no control over the time. A read checks the times without a
  lock, so two calls may disagree at the instant an entry expires, as
  [Things to know](things-to-know.md#several-threads) tells.
- **The native ports of Koncurrent.** The tests run on the JVM, where Koncurrent is
  `java.util.concurrent`. The stress suites cover the native targets.
- **More threads.** The scenarios stay small so that the model checker can explore them.

The model checker also goes through the table of the entries, `EntryMap`, which each call of a
cache uses. `EntryMapLinearizabilityTest` checks the table alone while it grows, with keys that
share one bin. Its table grows once, from 16 bins to 32: the model checker takes a longer loop
over the bins of a table for a thread that spins forever.
