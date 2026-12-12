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
package kachette.benchmarks

import org.openjdk.jmh.annotations.AuxCounters
import org.openjdk.jmh.annotations.Benchmark
import org.openjdk.jmh.annotations.Fork
import org.openjdk.jmh.annotations.Level
import org.openjdk.jmh.annotations.Param
import org.openjdk.jmh.annotations.Scope
import org.openjdk.jmh.annotations.Setup
import org.openjdk.jmh.annotations.State
import org.openjdk.jmh.annotations.TearDown
import org.openjdk.jmh.annotations.Threads
import org.openjdk.jmh.infra.Blackhole
import java.util.concurrent.atomic.AtomicInteger

/**
 * The operations of one cache that the threads share. An invocation does one operation. Each
 * subclass runs them on a number of threads.
 *
 * Each benchmark takes the [Misses] or the [Processors] of its thread, so that JMH reports them
 * with its figure.
 *
 * The heap has a fixed size, as in a service. The default one is a share of the memory of the
 * machine, where what a store of a reference costs depends on the machine.
 */
@Fork(jvmArgsAppend = ["-Xms2g", "-Xmx2g"])
public abstract class CacheBenchmark {

    /**
     * Reads keys that the cache holds, drawn uniformly.
     */
    @Benchmark
    public fun read(
        state: ReadState,
        cursor: Cursor,
        misses: Misses,
        processors: Processors,
        blackhole: Blackhole,
    ) {
        blackhole.consume(state.read(cursor.next(), misses))
    }

    /**
     * Reads keys through the cache, which computes and stores the missing values. The keys
     * follow a Zipf distribution over ten times the capacity, so the misses evict.
     */
    @Benchmark
    public fun readThrough(
        state: ReadThroughState,
        cursor: Cursor,
        misses: Misses,
        processors: Processors,
        blackhole: Blackhole,
    ) {
        blackhole.consume(state.readThrough(cursor.next(), misses))
    }

    /**
     * Writes keys drawn uniformly among twice the capacity into a full cache. Half of the writes
     * replace a value, and the others evict an entry.
     */
    @Benchmark
    public fun write(state: WriteState, cursor: Cursor, processors: Processors) {
        state.write(cursor.next())
    }
}

@Threads(1)
public open class Cache1ThreadBenchmark : CacheBenchmark()

@Threads(2)
public open class Cache2ThreadsBenchmark : CacheBenchmark()

@Threads(4)
public open class Cache4ThreadsBenchmark : CacheBenchmark()

@Threads(8)
public open class Cache8ThreadsBenchmark : CacheBenchmark()

///////////////////////////////////////////////////////////////////////////
// States
///////////////////////////////////////////////////////////////////////////

/**
 * A full cache, where the reads find every key.
 */
@State(Scope.Benchmark)
public open class ReadState {

    @Param
    public lateinit var implementation: Implementation

    private lateinit var cache: BenchmarkCache
    private val samples = uniformSamples(CAPACITY)

    @Setup
    public fun setUp() {
        cache = implementation.newCache(CAPACITY.toLong())
        fill(cache)
    }

    @TearDown
    public fun tearDown() {
        implementation.verify(cache)
    }

    public fun read(position: Int, misses: Misses): Any? {
        val value = cache.get(Keys[samples[position]])

        if (value == null) {
            misses.count++
        }

        return value
    }
}

/**
 * A cache that starts empty, and fills up with the reads.
 */
@State(Scope.Benchmark)
public open class ReadThroughState {

    @Param
    public lateinit var implementation: Implementation

    private lateinit var cache: BenchmarkCache
    private val samples = zipfSamples()

    @Setup
    public fun setUp() {
        cache = implementation.newCache(CAPACITY.toLong())
    }

    @TearDown
    public fun tearDown() {
        implementation.verify(cache)
    }

    public fun readThrough(position: Int, misses: Misses): Any {
        val key = Keys[samples[position]]
        return cache.getOrPut(key, key, misses)
    }
}

/**
 * A full cache, which the writes keep full.
 */
@State(Scope.Benchmark)
public open class WriteState {

    @Param
    public lateinit var implementation: Implementation

    private lateinit var cache: BenchmarkCache
    private val samples = uniformSamples(2 * CAPACITY)

    @Setup
    public fun setUp() {
        cache = implementation.newCache(CAPACITY.toLong())
        fill(cache)
    }

    @TearDown
    public fun tearDown() {
        implementation.verify(cache)
    }

    public fun write(position: Int) {
        val key = Keys[samples[position]]
        cache.put(key, key)
    }
}

/**
 * How many processors the whole JVM keeps busy during an iteration, in thousandths. One thread
 * holds the figure for all, and JMH reports it as it is.
 *
 * It holds what the other threads of the JVM do, like the upkeep that a cache leaves to a pool,
 * or the garbage collection. A figure in operations per second only tells what the measured
 * threads do.
 */
@AuxCounters(AuxCounters.Type.EVENTS)
@State(Scope.Thread)
public open class Processors {

    @JvmField
    public var milliProcessors: Long = 0

    @Setup(Level.Iteration)
    public fun start() {
        ProcessorTime.start(this)
    }

    @TearDown(Level.Iteration)
    public fun stop() {
        milliProcessors = ProcessorTime.stop(this)
    }
}

/**
 * The place of a thread in the samples of a workload.
 */
@State(Scope.Thread)
public open class Cursor {

    private val thread = Started.getAndIncrement()
    private var position = firstPlace(thread)
    private val step = stepOf(thread)

    /**
     * Returns the next place in the samples.
     */
    public fun next(): Int {
        val current = position and SAMPLE_MASK
        position = current + step
        return current
    }

    private companion object {

        // How many threads of the benchmark got their cursor
        val Started = AtomicInteger()
    }
}
