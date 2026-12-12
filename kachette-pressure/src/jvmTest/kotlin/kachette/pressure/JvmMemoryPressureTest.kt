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
package kachette.pressure

import kachette.LruMemoryCache
import kachette.set
import java.lang.management.ManagementFactory
import java.lang.management.MemoryType
import java.lang.ref.WeakReference
import kotlin.io.path.Path
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlin.time.Duration.Companion.seconds
import kotlin.time.TimeSource

class JvmMemoryPressureTest {

    @Test
    fun watchedCacheCanBeGarbageCollected() {
        val reference = watchedCache()
        val deadline = TimeSource.Monotonic.markNow() + 10.seconds

        while (reference.get() != null && deadline.hasNotPassedNow()) {
            System.gc()
            Thread.sleep(10)
        }

        assertNull(reference.get())
    }

    @Test
    fun watchingSetsAThresholdOnTheOldGenerationOnly() {
        val _ = LruMemoryCache<Int, Int>(capacity = 1).backOffOnMemoryPressure()

        val (old, young) = ManagementFactory.getMemoryPoolMXBeans()
            .filter { it.type == MemoryType.HEAP && it.isCollectionUsageThresholdSupported }
            .partition { it.isUsageThresholdSupported }

        assertTrue(old.any { it.collectionUsageThreshold > 0 }, "No threshold on $old")
        assertTrue(young.all { it.collectionUsageThreshold == 0L }, "A threshold on $young")
    }

    @Test
    fun youngGenerationThatStaysFullIsNoPressure() {
        assertEquals(0, runInItsOwnJvm("ChurnScenarioKt", "-XX:+UseSerialGC", "-Xmx64m"))
    }

    @Test
    fun runtimeWithoutTheManagementModuleDoesNotFail() {
        assertEquals(0, runInItsOwnJvm("WatchScenarioKt", "--limit-modules", "java.base"))
    }

    // Runs a main function of the tests in a JVM that starts with the options, and returns the
    // exit code of the process
    private fun runInItsOwnJvm(main: String, vararg options: String): Int {
        val java = Path(System.getProperty("java.home"), "bin", "java").toString()
        val classpath = System.getProperty("java.class.path")
        val command = listOf(java, *options, "-cp", classpath, "kachette.pressure.$main")

        return ProcessBuilder(command).inheritIO().start().waitFor()
    }

    // Leaves no reference to the cache on the stack of the test
    private fun watchedCache(): WeakReference<LruMemoryCache<Int, Int>> {
        val cache = LruMemoryCache<Int, Int>(capacity = 10).backOffOnMemoryPressure()
        cache[1] = 1
        return WeakReference(cache)
    }
}
