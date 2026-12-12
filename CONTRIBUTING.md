# Contributing

How to build, test, measure and release Kachette, and what a change must come with. The
[README](README.md) tells what the library is for.

Open an issue before a pull request, for a bug as for an idea. The approach is settled there,
before any code is written.

A change of the engine comes with two things that a passing build does not give.

- **Its reasoning.** The threads of a cache meet in ways that a test cannot bring about on
  demand. The change tells why it stays correct when they do, and adds a test that fails without
  it when one can be written. [docs/design.md](docs/design.md) holds the reasoning of the code as
  it is.
- **Its figures.** The engine owes its speed to details like the 325 bytes of bytecode that a
  function must not exceed for the JVM to merge it into its caller. A single call that the JVM
  did not merge cost `LruMemoryCache` about 30% of its reads in more than half of the launches,
  as [docs/benchmarks.md](docs/benchmarks.md#a-read-log-that-the-jvm-always-inlines) tells. A
  change of a path that every call takes comes with its figures before and after, taken as
  [Benchmarks](#benchmarks) tells.

New code reads like the code around it, in its naming, its comment density and its layout.

## Building

The build needs:

- **A JDK**, 17 or later, to run Gradle. Gradle downloads the JDK of the toolchain when the
  machine lacks it.
- **The Android SDK.** Set `sdk.dir` in `local.properties`, or `ANDROID_HOME`.
- **macOS**, for the Apple targets. On Linux and Windows the build skips them.
- **Chrome**, for the JS and Wasm tests in a browser.

Node.js, Yarn, wasmtime and the Kotlin/Native compiler are downloaded by the build.

| Goal | Command |
|---|---|
| Build every target and run all the tests | `./gradlew build` |
| JVM tests, linearizability included | `./gradlew jvmTest` |
| Linearizability tests only | `./gradlew jvmTest --tests '*LinearizabilityTest'` |
| Android tests on the host | `./gradlew testAndroidHostTest` |
| Native tests on macOS | `./gradlew macosArm64Test` |
| Native tests on Linux | `./gradlew linuxX64Test` |
| Native tests on Windows | `./gradlew mingwX64Test` |
| JS and Wasm tests | `./gradlew jsTest wasmJsTest wasmWasiTest` |
| API reference, in `docs/api/<version>` | `./gradlew :dokkaGenerate` |
| Publish to the local Maven repository | `./gradlew publishToMavenLocal` |

The linearizability tests take most of the time of the JVM tests, since the model checker
explores many interleavings for each cache.

The targets, the compiler options, the publication and Dokka are set up by
[Konventions](https://github.com/manriif/konventions). `settings.gradle.kts` names its version.

## Layout

| Module | Content |
|---|---|
| `kachette` | The caches |
| `kachette-pressure` | The responses of the caches to the memory pressure |
| `kachette-benchmarks` | The benchmarks of the caches, against Caffeine and cache4k. Not published. |
| `docs` | The documents that the README lists. Dokka writes the API reference to `docs/api`. |

The source sets of `kachette`:

| Source set | Targets | Content |
|---|---|---|
| `commonMain` | All | The public API in `kachette`, and the engine, its tables, the logs and the policies in `kachette.internal` |
| `javaMain`, `nativeMain`, `nonConcurrentMain` | One family each | The identifier of the calling thread, the monitor of an entry and the cells of a ring of reads, which each platform gives its own way |
| `commonTest` | All | The contract suites and the order of eviction of each strategy |
| `concurrentTest` | JVM, Android, native | The stress suites, on real threads of Koncurrent |
| `jvmTest` | JVM | The linearizability tests, with Lincheck |

The source sets of `kachette-pressure`:

| Source set | Targets | Content |
|---|---|---|
| `commonMain` | All | The public API in `kachette.pressure` |
| `concurrentMain` | JVM, Android, native | The registry of the watched caches, and the weak references |
| `nonConcurrentMain` | JS, Wasm | The responses that do nothing, without a signal |
| `javaMain` | JVM, Android | The levels that a heap tells, and their pace |
| `jvmMain`, `androidMain`, `appleMain`, `mingwMain`, `linuxMain`, `androidNativeMain` | One family each | The source of the signals of the platform |

## Tests

[docs/testing.md](docs/testing.md) lists the suites.

- A behavior that every cache shares goes to `MemoryCacheContractTest`, or to
  `BoundedMemoryCacheContractTest` for the caches with a capacity. Each cache runs them through a
  subclass.
- A behavior of one strategy goes to the test class of its cache.
- A test with several threads goes to `concurrentTest`.
- A new cache gets a subclass of each contract suite, of each stress suite, and of
  `LinearizabilityTest`.

Kotlin/JS compiles the tests incrementally, and a test added to an abstract suite does not reach
the subclasses whose file did not change. The JS tests then run without it, and pass. After such
a change, run them with `-Pkotlin.incremental.js.ir=false`, or from a clean build.

## Public API

The library uses the explicit API mode, and warnings are errors.

The public API of each module is recorded in its `api` folder. The build fails when the API no
longer matches the record. After an intended change, update the record with
`./gradlew updateKotlinAbi` and commit it.

## Lock file of the JS tests

`kotlin-js-store/yarn.lock` pins the npm packages that the JS tests run with. It is committed,
and the build fails when it no longer matches. After an upgrade of Kotlin, update it with
`./gradlew kotlinUpgradeYarnLock` and commit it.

## Releasing

The version is `kachette` in `gradle/libs.versions.toml`.

A release is a tag made of that version, like `0.1.0`. A candidate adds a suffix, like
`0.1.0-rc1`. Pushing the tag runs two workflows:

- `Publish to Maven Central` builds every target on macOS, signs the artifacts and releases
  them.
- `Deploy Dokka to GitHub Pages` adds the API reference of that version to the `gh-pages`
  branch. The documentation link opens the last release, or the last candidate before the
  first release.

Both stop at once when the tag is not the version of the catalog.

The workflows read these secrets, the first four from an environment named `publishing`:
`MAVEN_CENTRAL_USERNAME`, `MAVEN_CENTRAL_PASSWORD`, `SIGNING_KEY`, `SIGNING_KEY_PASSWORD` and
`GRADLE_ENCRYPTION_KEY`. GitHub Pages deploys from the `gh-pages` branch, folder `/`.

Before a release, run `./gradlew build` and `./gradlew publishToMavenLocal`, and check that a
project resolves the library from the local repository.

## Benchmarks

| Goal | Command |
|---|---|
| JVM benchmarks | `./gradlew :kachette-benchmarks:jvmBenchmark` |
| Caffeine with its upkeep on the calling thread, on one thread | `./gradlew :kachette-benchmarks:jvmSameThreadBenchmark` |
| A quick look at 1 and 8 threads on the JVM, too short to publish | `./gradlew :kachette-benchmarks:jvmSmokeBenchmark` |
| The memory that each cache holds for an entry | `./gradlew :kachette-benchmarks:jvmFootprint` |
| The same, with regions of 32 MB for the G1 collector | `JAVA_TOOL_OPTIONS=-XX:G1HeapRegionSize=32m ./gradlew :kachette-benchmarks:jvmFootprint` |
| Native benchmarks, on the target of the machine | `./gradlew :kachette-benchmarks:nativeBenchmark` |

The JVM benchmarks run with JMH, through kotlinx-benchmark. They measure the caches of Kachette,
Caffeine and cache4k on 1, 2, 4 and 8 threads.
[docs/benchmarks.md](docs/benchmarks.md#setup) describes the workloads, and has the last results.

The memory is measured with both sizes of regions, since G1 gives whole regions to a big array.
[docs/benchmarks.md](docs/benchmarks.md#memory) has both figures.

Each run of cache4k ends 30 s late, since its threads keep the JVM of the run alive until JMH
gives up on them. The quick look leaves it out.

Each figure comes from 5 JVMs, since each JVM draws the speed of its writes.
[docs/benchmarks.md](docs/benchmarks.md#the-launches-that-write-slower) tells what was measured
about it. So the JVM benchmarks take a few hours. To tell what a change costs, run its cells
before and after, in turn.

Next to the operations per second, a report holds two more figures for each cell. `count` is
the reads that found no value, per second. `milliProcessors` is how many processors the whole
JVM kept busy, in thousandths, which JMH adds up over the iterations of a JVM. A run fails when
a cache ends with more entries than its capacity.

JMH writes its report to `kachette-benchmarks/build/reports/benchmarks/main`, as JSON. It runs
one instance at a time on a machine, and refuses to start while another project measures. Run
the benchmarks on an idle machine. Figures taken in two sessions do not compare.

The native benchmarks are a program of the module, since kotlinx-benchmark only runs one thread
on Kotlin/Native. The program runs the workloads of the JVM benchmarks on real threads, on the
caches of Kachette. For each line it does 2 warm-up rounds and 5 measured rounds of 1 second, and
prints the median, the lowest and the highest operations per second, as CSV. A published figure
is the mean of the medians of several runs of the program.

The program is built in `kachette-benchmarks/build/bin/<target>/releaseExecutable`, as
`kachette-benchmarks.kexe`, or `kachette-benchmarks.exe` on Windows. Run it with names of
benchmarks and of caches, like `write Lru Sieve`, to measure only those.
