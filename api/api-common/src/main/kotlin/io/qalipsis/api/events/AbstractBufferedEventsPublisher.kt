/*
 * QALIPSIS
 * Copyright (C) 2025 AERIS IT Solutions GmbH
 *
 * Licensed under the Apache License, Version 2.0 (the "License");
 * you may not use this file except in compliance with the License.
 * You may obtain a copy of the License at
 *
 *     http://www.apache.org/licenses/LICENSE-2.0
 *
 * Unless required by applicable law or agreed to in writing, software
 * distributed under the License is distributed on an "AS IS" BASIS,
 * WITHOUT WARRANTIES OR CONDITIONS OF ANY KIND, either express or implied.
 * See the License for the specific language governing permissions and
 * limitations under the License.
 *
 */

package io.qalipsis.api.events

import io.qalipsis.api.lang.tryAndLogOrNull
import io.qalipsis.api.logging.LoggerHelper.logger
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.channels.ReceiveChannel
import kotlinx.coroutines.channels.TickerMode
import kotlinx.coroutines.channels.ticker
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import java.time.Duration
import java.util.concurrent.ConcurrentLinkedQueue
import java.util.concurrent.CountDownLatch
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger

/**
 * Aid abstract implementation of [EventsPublisher] that keeps the events in a buffer and publish them periodically
 * based upon the first condition met: the buffer is full or the timeout expired.
 *
 * All the implementations "pushing" events as batches should use this class as parent.
 *
 * @property minLevel minimum level of the events to publish, defaults to TRACE
 * @property lingerPeriod the period of publication, when the buffer was not emptied in the meantime, defaults to 10 seconds
 * @property batchSize the maximal size of the buffer before a publication, defaults to 2000 events
 * @property coroutineScope [CoroutineScope] to start the coroutines
 *
 * @author Eric Jessé
 */
abstract class AbstractBufferedEventsPublisher(
    private val minLevel: EventLevel = EventLevel.TRACE,
    private val lingerPeriod: Duration = Duration.ofSeconds(10),
    private val batchSize: Int = 2000,
    private val coroutineScope: CoroutineScope
) : EventsPublisher {

    /**
     * Events waiting for their publication, added and drained without copying (QALI-927).
     */
    private val pendingEvents = ConcurrentLinkedQueue<Event>()

    /**
     * Count of [pendingEvents], kept apart because [ConcurrentLinkedQueue.size] traverses the whole queue.
     */
    private val pendingCount = AtomicInteger()

    /**
     * Ensures that at most one publication of full batches runs at a time.
     */
    private val fullBatchesPublicationScheduled = AtomicBoolean(false)

    /**
     * Read-only view of the events waiting for their publication.
     */
    protected val buffer: List<Event> = object : AbstractList<Event>() {

        override val size: Int
            get() = pendingCount.get()

        override fun get(index: Int): Event = pendingEvents.elementAt(index)

        override fun iterator(): Iterator<Event> = pendingEvents.iterator()
    }

    private var ticker: ReceiveChannel<Unit>? = null

    private val mutex = Mutex(false)

    private lateinit var publicationJob: Job

    protected var running = false

    override fun start() {
        running = true
        val latch = CountDownLatch(1)
        publicationJob = coroutineScope.launch {
            latch.countDown()
            while (running) {
                awaitTimeoutAndForward()
            }
        }
        latch.await()
    }

    /**
     * Waits until the timeout is reached and forwards the events from the buffer, in the limit of [batchSize].
     *
     * If the timeout is reached, but the ticker was cancelled once the mutex was acquired, it means that the buffer
     * was just emptied and no more action has to be performed.
     */
    private suspend fun awaitTimeoutAndForward() {
        resetTicker()
        try {
            ticker!!.receiveCatching()
            log.trace { "Timeout is reached" }
            if (pendingCount.get() > 0) {
                mutex.withLock {
                    if (!ticker!!.isClosedForReceive) {
                        // Only forward the values if the ticker was not yet cancelled.
                        publishSafely(pollPendingEvents())
                    }
                }
            }
        } catch (e: CancellationException) {
            // Called when the ticker is cancelled.
        } catch (e: Exception) {
            log.error(e) { e.message }
        }
    }

    private suspend fun publishSafely(values: List<Event>) {
        log.trace { "Publishing ${values.size} events." }
        tryAndLogOrNull(log) {
            publish(values)
        }
    }

    /**
     * This method can only be called in a context when [timeout] is not null.
     */
    private fun resetTicker() {
        ticker?.cancel()
        ticker =
            ticker(lingerPeriod.toMillis(), context = coroutineScope.coroutineContext, mode = TickerMode.FIXED_DELAY)
    }

    override fun publish(event: Event) {
        if (minLevel != EventLevel.OFF && event.level >= minLevel) {
            pendingEvents.add(event)
            if (pendingCount.incrementAndGet() >= batchSize && running
                && fullBatchesPublicationScheduled.compareAndSet(false, true)
            ) {
                log.trace { "The buffer is full, starting a coroutine to publish the events" }
                coroutineScope.launch { publishFullBatches() }
            }
        }
    }

    /**
     * Publishes the full batches of pending events, until less than a batch remains.
     */
    private suspend fun publishFullBatches() {
        try {
            mutex.withLock {
                while (pendingCount.get() >= batchSize) {
                    publishSafely(pollPendingEvents())
                    // Cancels the ticker in order to prevent it from forwarding the data if it reaches
                    // its timeout concurrently.
                    ticker?.cancel()
                }
            }
        } finally {
            fullBatchesPublicationScheduled.set(false)
        }
        // Events added while the flag was still set would otherwise wait for the linger period.
        if (pendingCount.get() >= batchSize && running && fullBatchesPublicationScheduled.compareAndSet(false, true)) {
            publishFullBatches()
        }
    }

    /**
     * Removes and returns the oldest pending events, in the limit of [batchSize].
     */
    private fun pollPendingEvents(): List<Event> {
        val events = ArrayList<Event>(pendingCount.get().coerceAtMost(batchSize))
        while (events.size < batchSize) {
            val event = pendingEvents.poll() ?: break
            pendingCount.decrementAndGet()
            events += event
        }
        return events
    }

    override fun stop() {
        running = false
        ticker?.cancel()
        runBlocking(coroutineScope.coroutineContext) {
            mutex.withLock {
                while (pendingCount.get() > 0) {
                    publishSafely(pollPendingEvents())
                }
            }
        }
    }

    abstract suspend fun publish(values: List<Event>)

    companion object {

        @JvmStatic
        val log = logger()
    }
}
