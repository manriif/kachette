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

import com.sun.management.OperatingSystemMXBean
import java.lang.management.ManagementFactory
import java.util.concurrent.atomic.AtomicReference

/**
 * The processor time that the whole JVM uses during an iteration. The first thread that starts
 * an iteration measures it for all.
 *
 * It is apart from [Processors], where JMH takes every public method for a counter, the ones
 * that a companion object adds included.
 */
internal object ProcessorTime {

    private val process = ManagementFactory.getPlatformMXBean(OperatingSystemMXBean::class.java)

    // The thread that measures the iteration, which alone reads and writes the two times
    private val measurer = AtomicReference<Any?>(null)
    private var processorStart = 0L
    private var clockStart = 0L

    /**
     * Starts the measure for [thread], unless another thread measures the iteration already.
     */
    fun start(thread: Any) {
        if (measurer.compareAndSet(null, thread)) {
            processorStart = process.processCpuTime
            clockStart = System.nanoTime()
        }
    }

    /**
     * Returns how many processors the JVM kept busy since [start], in thousandths, or 0 for a
     * thread that does not measure the iteration.
     */
    fun stop(thread: Any): Long {
        if (measurer.get() !== thread) {
            return 0
        }

        val processor = process.processCpuTime - processorStart
        val clock = System.nanoTime() - clockStart
        measurer.set(null)
        return processor * 1000 / clock
    }
}
