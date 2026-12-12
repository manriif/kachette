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
package kachette

import koncurrent.thread
import kotlin.concurrent.atomics.AtomicBoolean
import kotlin.concurrent.atomics.AtomicInt
import kotlin.concurrent.atomics.AtomicReference
import kotlin.concurrent.atomics.incrementAndFetch

/**
 * Runs [action] on [threadCount] threads and waits for them. The threads start their actions
 * together, so that they compete from the first operation. Throws the first failure of an
 * action.
 */
internal fun runConcurrently(threadCount: Int, action: (index: Int) -> Unit) {
    val ready = AtomicInt(0)
    val released = AtomicBoolean(false)
    val failure = AtomicReference<Throwable?>(null)

    val threads = List(threadCount) { index ->
        thread {
            val _ = ready.incrementAndFetch()

            while (!released.load()) {
                // Spins until every thread has started
            }

            try {
                action(index)
            } catch (throwable: Throwable) {
                val _ = failure.compareAndSet(null, throwable)
            }
        }
    }

    while (ready.load() < threadCount) {
        // Spins until every thread has started
    }

    released.store(true)
    threads.forEach { it.join() }
    failure.load()?.let { throw it }
}

/**
 * Starts [block] on a new thread. Returns a function that waits for the end of the thread and
 * returns its failure, if any.
 */
internal fun startThread(block: () -> Unit): () -> Throwable? {
    val failure = AtomicReference<Throwable?>(null)

    val thread = thread {
        try {
            block()
        } catch (throwable: Throwable) {
            failure.store(throwable)
        }
    }

    return {
        thread.join()
        failure.load()
    }
}
