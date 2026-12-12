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
package kachette.internal

/**
 * Evicts from a queue of the entries, in the order of their arrival.
 */
internal abstract class QueueEngine<K : Any, V : Any>(
    settings: Settings<K, V>,
    marksUses: Boolean = false,
) : CacheEngine<K, V>(settings, marksUses = marksUses) {

    protected val queue = IndexList()

    override fun onInsert(index: Int) {
        queue.addLast(index)
    }

    override fun onRemove(index: Int) {
        queue.remove(index)
    }

    override fun onResize(size: Int) {
        queue.links.resize(size)
    }
}

/**
 * Evicts the entry that arrived the longest ago.
 */
internal class FifoEngine<K : Any, V : Any>(
    settings: Settings<K, V>,
) : QueueEngine<K, V>(settings) {

    override fun victim(excluded: Int): Int = queue.firstExcept(excluded)
}

/**
 * Evicts the entry that arrived last, before the one being written.
 */
internal class LifoEngine<K : Any, V : Any>(
    settings: Settings<K, V>,
) : QueueEngine<K, V>(settings) {

    override fun victim(excluded: Int): Int = queue.lastExcept(excluded)
}

/**
 * Evicts the entry read or written the longest ago.
 */
internal class LruEngine<K : Any, V : Any>(
    settings: Settings<K, V>,
    private val order: IndexList = IndexList(),
) : CacheEngine<K, V>(settings, accessOrder = order) {

    override fun victim(excluded: Int): Int = order.firstExcept(excluded)
}

/**
 * Evicts the entry read or written last, before the one being written.
 */
internal class MruEngine<K : Any, V : Any>(
    settings: Settings<K, V>,
    private val order: IndexList = IndexList(),
) : CacheEngine<K, V>(settings, accessOrder = order) {

    override fun victim(excluded: Int): Int = order.lastExcept(excluded)
}

/**
 * Never evicts. Its entries leave when they expire, or when they are removed.
 */
internal class ExpiringEngine<K : Any, V : Any>(
    settings: Settings<K, V>,
) : CacheEngine<K, V>(settings)
