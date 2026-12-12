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
package kachette.pressure.internal

import kachette.pressure.MemoryPressure
import java.lang.management.ManagementFactory
import java.lang.management.MemoryNotificationInfo
import java.lang.management.MemoryType
import javax.management.NotificationEmitter
import javax.management.openmbean.CompositeData

// The JVM gives no signal of the machine. It tells when its heap stays full after a collection,
// which is what the caches fill.
internal actual fun watchMemoryPressure(report: (MemoryPressure) -> Unit) {
    try {
        watchOldGeneration(HeapSignals(report))
    } catch (_: LinkageError) {
        // A runtime image that jlink built without the module java.management has nothing to
        // watch the heap with
    }
}

private fun watchOldGeneration(signals: HeapSignals) {
    // A pool of the young generation is made to fill up, so it stays full after a collection
    // with most of the heap free. The JVM gives a usage threshold to the other pools only.
    val pools = ManagementFactory.getMemoryPoolMXBeans().filter { pool ->
        pool.type == MemoryType.HEAP &&
            pool.isUsageThresholdSupported &&
            pool.isCollectionUsageThresholdSupported &&
            pool.usage.max > 0
    }

    // A threshold that other code set stays. A higher one makes the notifications come later.
    for (pool in pools) {
        if (pool.collectionUsageThreshold == 0L) {
            pool.collectionUsageThreshold = (pool.usage.max * MODERATE_SHARE).toLong()
        }
    }

    val names = pools.map { it.name }
    val emitter = ManagementFactory.getMemoryMXBean() as NotificationEmitter

    emitter.addNotificationListener(
        { notification, _ ->
            if (notification.type == MemoryNotificationInfo.MEMORY_COLLECTION_THRESHOLD_EXCEEDED) {
                val info = MemoryNotificationInfo.from(notification.userData as CompositeData)

                // Other code may have set a threshold on a pool of the young generation
                if (info.poolName in names) {
                    signals.collected(info.usage.used, info.usage.max)
                }
            }
        },
        null,
        null,
    )
}
