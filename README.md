[kachette_docs]: https://manriif.github.io/kachette/docs/

# Kachette

![Stability](https://img.shields.io/badge/stability-experimental-orange.svg)
[![License](https://img.shields.io/badge/license-MIT-blue.svg)](LICENSE)
[![API](https://img.shields.io/badge/API-dokka-green)][kachette_docs]
[![Maven Central](https://img.shields.io/maven-central/v/io.github.manriif.kachette/kachette?label=Maven%20Central&logo=apache-maven&color=teal)](https://central.sonatype.com/artifact/io.github.manriif.kachette/kachette)

[![Kotlin](https://img.shields.io/badge/Kotlin-2.5.0-purple.svg?logo=kotlin&logoColor=white)](https://kotlinlang.org)

![platform-jvm](https://img.shields.io/badge/platform-jvm-DB413D.svg?style=flat)
![platform-android](https://img.shields.io/badge/platform-android-6EDB8D.svg?style=flat)
![platform-android--native](https://img.shields.io/badge/platform-android%20native-6EDB8D.svg?style=flat)
![platform-js](https://img.shields.io/badge/platform-js-F8DB5D.svg?style=flat)
![platform-wasmjs](https://img.shields.io/badge/platform-wasm--js-624FE8.svg?style=flat)
![platform-wasmwasi](https://img.shields.io/badge/platform-wasm--wasi-624FE8.svg?style=flat)
![platform-linux](https://img.shields.io/badge/platform-linux-2D3F6C.svg?style=flat)
![platform-windows](https://img.shields.io/badge/platform-windows-4D76CD.svg?style=flat)
![platform-macos](https://img.shields.io/badge/platform-macos-111111.svg?style=flat)
![platform-ios](https://img.shields.io/badge/platform-ios-CDCDCD.svg?style=flat)
![platform-watchos](https://img.shields.io/badge/platform-watchos-C0C0C0.svg?style=flat)
![platform-tvos](https://img.shields.io/badge/platform-tvos-808080.svg?style=flat)

In-memory caches for Kotlin Multiplatform, one for each eviction strategy, that any number of
threads can share.

```kotlin
val users = LruMemoryCache<Long, User>(capacity = 1_000, timeToLive = 10.minutes)

// Loads the user once, then serves it from memory until it leaves the cache
val user = users.getOrPut(id) { database.loadUser(id) }
```

## Table of contents

- [Why Kachette](#why-kachette)
- [What it offers](#what-it-offers)
- [Requirements](#requirements)
- [Getting started](#getting-started)
- [Usage](#usage)
- [Project state](#project-state)
- [Modules](#modules)
- [Documentation](#documentation)
- [Contributing](#contributing)
- [License](#license)

## Why Kachette

Kotlin has no cache of its own. Common code that needs one writes it again around a map and a
lock, or depends on a library that is built on coroutines.

Kachette tries to provide the missing primitives: caches for Kotlin Multiplatform, made of plain
functions that any code can call from any thread, suspending or not. It builds on
[Koncurrent](https://github.com/manriif/koncurrent).

## What it offers

| Class | Evicts first |
|---|---|
| `LruMemoryCache` | The entry used the longest ago |
| `SieveMemoryCache` | An entry not read since the hand of SIEVE last passed it |
| `LfuMemoryCache` | The entry used the fewest times, then the one used the longest ago |
| `FifoMemoryCache` | The entry written the longest ago |
| `LifoMemoryCache` | The entry written last |
| `MruMemoryCache` | The entry used last |
| `ExpiringMemoryCache` | None, its entries leave when they expire |

- **One interface, `MemoryCache`,** which these classes implement and any other cache can. It
  has the functions of a map: `get`, `put`, `getOrPut`, `remove`, `clear` and `toMap`.
- **Reads that take no lock, in every cache.** A read finds its value in a concurrent map. A
  strategy that follows the reads hears of them afterwards, in batches.
- **Writes that do not wait for each other.** A write changes its key, then updates the
  strategy if no other thread is at it, and leaves it a note otherwise.
- **A capacity in entries, or in any weight,** like the bytes of an image.
- **A time to live and a time to idle.** `removeExpired()` removes the expired entries and tells
  when the next one expires, for a cleanup that is always on time.
- **`getOrPut` computes a value once.** The threads that miss the same key wait for one
  computation, which runs outside the locks of the cache.
- **A listener that gets every value back once,** with the cause: replaced, removed, expired or
  evicted.
- **Atomic calls on a key.** A read, a write and a computation of a key each take effect at one
  moment. [Lincheck](https://github.com/JetBrains/lincheck) checks it on the JVM.
- **No coroutine and no thread.** Kachette only depends on Koncurrent and on the Kotlin standard
  library.
- **Caches that back off when the system runs short of memory,** with `kachette-pressure`. A
  cache gives back a share of what it holds at each signal of the system, then takes its room
  back with time. It needs nothing from the application.

### Supported platforms

| Platform | Targets |
|---|---|
| JVM | `jvm` |
| Android | `android` |
| Apple | `macos`, `ios`, `tvos`, `watchos`, device and simulator |
| Linux | `linuxX64`, `linuxArm64` |
| Windows | `mingwX64` |
| Android native | `androidNativeArm32`, `androidNativeArm64`, `androidNativeX86`, `androidNativeX64` |
| JS and Wasm | `js`, `wasmJs`, `wasmWasi` |

## Requirements

- Kotlin 2.5.0 or later.
- Java 17 or later, on the JVM.
- API 21 or later, on Android.

## Getting started

Both modules are published to Maven Central.

```kotlin
// build.gradle.kts
kotlin {
    sourceSets {
        commonMain.dependencies {
            implementation("io.github.manriif.kachette:kachette:<version>")

            // Optional, for the caches that respond to the memory pressure
            implementation("io.github.manriif.kachette:kachette-pressure:<version>")
        }
    }
}
```

## Usage

**Start with [Things to know](docs/things-to-know.md).** It tells what can surprise in a cache
that several threads share, topic by topic.

### `MemoryCache`

```kotlin
val pages: MemoryCache<String, Page> = LruMemoryCache(capacity = 100)

pages["home"] = homePage

// null when the cache holds no value for the key
val page = pages["about"]

// Computes the value of a missing key once, even when several threads ask for it together
val about = pages.getOrPut("about") { loadPage("about") }

val removed = pages.remove("home")
val copy = pages.toMap()

pages.clear()
```

`put` returns the value it replaced. `containsKey`, or `key in pages`, tells whether the cache
holds a value without counting as a use of the entry.

### Strategies

```kotlin
// Keeps the 1 000 users used last
val users = LruMemoryCache<Long, User>(capacity = 1_000)
```

`SieveMemoryCache`, `LfuMemoryCache`, `FifoMemoryCache`, `LifoMemoryCache` and
`MruMemoryCache` take the same arguments. [What it offers](#what-it-offers) tells what each one
evicts.

### Capacity by weight

```kotlin
// Holds 64 MB of images at most
val images = LruMemoryCache<String, Image>(
    capacity = 64 * 1024 * 1024,
    weightOf = { _, image -> image.byteCount },
)
```

The `weight` of the cache tells what its entries weigh together.

### Expiry

```kotlin
// An entry leaves 10 minutes after its write, or 2 minutes after its last read
val sessions = LruMemoryCache<String, Session>(
    capacity = 10_000,
    timeToLive = 10.minutes,
    timeToIdle = 2.minutes,
)
```

`ExpiringMemoryCache` takes the same times, without a capacity. A test passes a
`TestTimeSource` as `timeSource`, and moves the time forward itself.

### Removing the expired entries on time

`removeExpired()` removes the expired entries at once, and returns how long until the next entry
expires. [Things to know](docs/things-to-know.md#expiry) tells why an idle cache needs it.

```kotlin
// With coroutines, on any platform
val cleaner = scope.launch {
    while (true) {
        delay(cache.removeExpired())
    }
}

// With a thread of Koncurrent, on the JVM, Android and native
val cleaner = thread(isDaemon = true) {
    while (true) {
        sleep(cache.removeExpired())
    }
}
```

Each loop removes every entry as it expires, and sleeps the rest of the time. Stop it when the
cache is closed.

### Listener

```kotlin
// Closes each connection that leaves the cache, whatever the reason
val connections = LruMemoryCache<String, Connection>(capacity = 10) { _, connection, _ ->
    connection.close()
}
```

The listener, `onRelease`, also gets the cause: `Replaced`, `Removed`, `Expired` or `Evicted`.
[Design](docs/design.md#listener) tells when it runs.

### Backing off

```kotlin
// Evicts half of the entries, then lets the cache fill up again over a minute
cache.backOff(share = 0.5, recovery = 1.minutes)
```

`limit` tells what the entries may weigh meanwhile. [Design](docs/design.md#back-off) tells how
it grows back.

### Memory pressure

```kotlin
// Backs off at each signal of the system, and lets everything go in the background
val images = LruMemoryCache<String, Image>(capacity = 64 * 1024 * 1024)
    .backOffOnMemoryPressure()

// Empties itself when memory runs out, and once the process is in the background
val tokens = ExpiringMemoryCache<String, Token>(timeToLive = 5.minutes)
    .clearOnMemoryPressure()
```

Both functions return the cache with its own type, and come from `kachette-pressure`.
`backOffOnMemoryPressure` takes the share to keep at each level and the time of the recovery,
and `clearOnMemoryPressure` the level from which to clear.
[Design](docs/design.md#memory-pressure) tells which signal each platform gives.

### Closing

```kotlin
cache.close()

// Throws IllegalStateException, since a closed cache keeps nothing
cache["home"] = homePage
```

Closing removes every entry, so the listener gets every value back. Reads of a closed cache find
nothing.

### Another cache

`MemoryCache` is an interface that any cache can implement. Its KDoc lists the guarantees that
callers rely on: calls that any thread can make, atomic for their key, and `getOrPut` that
computes a value once.

## Project state

Kachette is experimental. Its API may change from one version to the next until version 1.0.

Each pull request goes through the tests on Linux, Windows and macOS, with
[GitHub Actions](https://github.com/manriif/kachette/actions/workflows/test.yml).
[Testing](docs/testing.md) lists the suites, and the targets that run them.

## Modules

| Module | Description |
|---|---|
| [`kachette`](kachette/README.md) | The caches |
| [`kachette-pressure`](kachette-pressure/README.md) | The responses of the caches to the memory pressure of the system |

## Documentation

- [API reference][kachette_docs]: every public class and function, with its KDoc
- [Things to know](docs/things-to-know.md): what can surprise a user of the caches
- [Design](docs/design.md): how the caches are built, and why
- [Testing](docs/testing.md): how the caches are verified, and on which targets
- [Benchmarks](docs/benchmarks.md): what the caches cost, next to Caffeine and cache4k

## Contributing

Report a problem rather than fix it yourself. An issue that tells what a cache did, and what it
should have done, is the contribution that helps the most.

The reason is in the benchmarks. The speed of the caches depends on details that their code does
not show, like the size that a function must not exceed for the JVM to merge it into its caller.
A change that passes every test can undo one of them, and only a measurement tells.

[CONTRIBUTING.md](CONTRIBUTING.md) tells how to build the project, test it and measure it.

## License

Kachette is released under the [MIT License](LICENSE).

Two of its strategies follow published algorithms:

- **SIEVE,** from "SIEVE is Simpler than LRU", by Zhang, Yang, Yue, Vigfusson and Rashmi (NSDI
  2024).
- **The LFU of constant time,** from "An O(1) algorithm for implementing the LFU cache eviction
  scheme", by Shah, Mitra and Matani (2010).

[Design](docs/design.md#strategies) tells how each one is built on its paper.
