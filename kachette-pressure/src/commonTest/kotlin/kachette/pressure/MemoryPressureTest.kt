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

import kachette.ExpiringMemoryCache
import kachette.LruMemoryCache
import kotlin.test.Test
import kotlin.test.assertFailsWith
import kotlin.test.assertSame
import kotlin.time.Duration.Companion.seconds

class MemoryPressureTest {

    @Test
    fun responsesReturnTheCacheWithItsType() {
        val cache = LruMemoryCache<String, Int>(capacity = 10)
        val trimmed: LruMemoryCache<String, Int> = cache.backOffOnMemoryPressure()

        assertSame(cache, trimmed)

        val expiring = ExpiringMemoryCache<String, Int>()
        val cleared: ExpiringMemoryCache<String, Int> = expiring.clearOnMemoryPressure()

        assertSame(expiring, cleared)
    }

    @Test
    fun sharesOutsideZeroAndOneAreRejected() {
        val cache = LruMemoryCache<String, Int>(capacity = 10)

        assertFailsWith<IllegalArgumentException> { cache.backOffOnMemoryPressure(moderate = 1.5) }
        assertFailsWith<IllegalArgumentException> { cache.backOffOnMemoryPressure(critical = -0.1) }

        assertFailsWith<IllegalArgumentException> {
            cache.backOffOnMemoryPressure(background = 2.0)
        }
    }

    @Test
    fun negativeRecoveryIsRejected() {
        val cache = LruMemoryCache<String, Int>(capacity = 10)

        assertFailsWith<IllegalArgumentException> {
            cache.backOffOnMemoryPressure(recovery = (-1).seconds)
        }
    }
}
