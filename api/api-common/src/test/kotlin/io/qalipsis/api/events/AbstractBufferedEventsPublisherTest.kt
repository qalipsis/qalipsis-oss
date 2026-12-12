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

import kotlinx.coroutines.withTimeout
import kotlinx.coroutines.CompletableDeferred
import assertk.assertions.isTrue
import assertk.assertions.isLessThanOrEqualTo
import assertk.assertions.isFalse
import assertk.all
import assertk.assertThat
import assertk.assertions.hasSize
import assertk.assertions.index
import assertk.assertions.isEqualTo
import assertk.assertions.prop
import io.qalipsis.test.coroutines.TestDispatcherProvider
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.joinAll
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import org.junit.jupiter.api.Assertions
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.Timeout
import org.junit.jupiter.api.extension.RegisterExtension
import java.time.Duration
import java.time.Instant
import java.util.LinkedList
import java.util.concurrent.CountDownLatch
import java.util.concurrent.atomic.AtomicInteger


@Timeout(30)
internal class AbstractBufferedEventsPublisherTest {

    @field:RegisterExtension
    val testCoroutineDispatcher = TestDispatcherProvider()

    @Test
    fun `should not log when logger level is OFF`() = testCoroutineDispatcher.runTest {
        val publisher =
            TestAbstractBufferedEventsPublisher(this, EventLevel.OFF, Duration.ofMillis(500), batchSize = 1000)
        publisher.publish(Event(EVENT_NAME, EventLevel.TRACE))
        publisher.publish(Event(EVENT_NAME, EventLevel.DEBUG))
        publisher.publish(Event(EVENT_NAME, EventLevel.INFO))
        publisher.publish(Event(EVENT_NAME, EventLevel.WARN))
        publisher.publish(Event(EVENT_NAME, EventLevel.ERROR))

        Assertions.assertTrue(publisher.bufferedData.isEmpty())
    }

    @Test
    fun `should log all when logger level is TRACE`() = testCoroutineDispatcher.runTest {
        val publisher =
            TestAbstractBufferedEventsPublisher(this, EventLevel.TRACE, Duration.ofMillis(500), batchSize = 1000)

        publisher.publish(Event(EVENT_NAME, EventLevel.TRACE))
        publisher.publish(Event(EVENT_NAME, EventLevel.DEBUG))
        publisher.publish(Event(EVENT_NAME, EventLevel.INFO))
        publisher.publish(Event(EVENT_NAME, EventLevel.WARN))
        publisher.publish(Event(EVENT_NAME, EventLevel.ERROR))

        assertThat(publisher.bufferedData).all {
            hasSize(5)
            index(0).prop(Event::level).isEqualTo(EventLevel.TRACE)
            index(1).prop(Event::level).isEqualTo(EventLevel.DEBUG)
            index(2).prop(Event::level).isEqualTo(EventLevel.INFO)
            index(3).prop(Event::level).isEqualTo(EventLevel.WARN)
            index(4).prop(Event::level).isEqualTo(EventLevel.ERROR)
        }
    }

    @Test
    fun `should log from DEBUG when logger level is DEBUG`() = testCoroutineDispatcher.runTest {
        val publisher =
            TestAbstractBufferedEventsPublisher(this, EventLevel.DEBUG, Duration.ofMillis(500), batchSize = 1000)

        publisher.publish(Event(EVENT_NAME, EventLevel.TRACE))
        publisher.publish(Event(EVENT_NAME, EventLevel.DEBUG))
        publisher.publish(Event(EVENT_NAME, EventLevel.INFO))
        publisher.publish(Event(EVENT_NAME, EventLevel.WARN))
        publisher.publish(Event(EVENT_NAME, EventLevel.ERROR))

        assertThat(publisher.bufferedData).all {
            hasSize(4)
            index(0).prop(Event::level).isEqualTo(EventLevel.DEBUG)
            index(1).prop(Event::level).isEqualTo(EventLevel.INFO)
            index(2).prop(Event::level).isEqualTo(EventLevel.WARN)
            index(3).prop(Event::level).isEqualTo(EventLevel.ERROR)
        }
    }

    @Test
    fun `should log from INFO when logger level is INFO`() = testCoroutineDispatcher.runTest {
        val publisher =
            TestAbstractBufferedEventsPublisher(this, EventLevel.INFO, Duration.ofMillis(500), batchSize = 1000)

        publisher.publish(Event(EVENT_NAME, EventLevel.TRACE))
        publisher.publish(Event(EVENT_NAME, EventLevel.DEBUG))
        publisher.publish(Event(EVENT_NAME, EventLevel.INFO))
        publisher.publish(Event(EVENT_NAME, EventLevel.WARN))
        publisher.publish(Event(EVENT_NAME, EventLevel.ERROR))

        assertThat(publisher.bufferedData).all {
            hasSize(3)
            index(0).prop(Event::level).isEqualTo(EventLevel.INFO)
            index(1).prop(Event::level).isEqualTo(EventLevel.WARN)
            index(2).prop(Event::level).isEqualTo(EventLevel.ERROR)
        }
    }

    @Test
    fun `should log from WARN when logger level is WARN`() = testCoroutineDispatcher.runTest {
        val publisher =
            TestAbstractBufferedEventsPublisher(this, EventLevel.WARN, Duration.ofMillis(500), batchSize = 1000)

        publisher.publish(Event(EVENT_NAME, EventLevel.TRACE))
        publisher.publish(Event(EVENT_NAME, EventLevel.DEBUG))
        publisher.publish(Event(EVENT_NAME, EventLevel.INFO))
        publisher.publish(Event(EVENT_NAME, EventLevel.WARN))
        publisher.publish(Event(EVENT_NAME, EventLevel.ERROR))

        assertThat(publisher.bufferedData).all {
            hasSize(2)
            index(0).prop(Event::level).isEqualTo(EventLevel.WARN)
            index(1).prop(Event::level).isEqualTo(EventLevel.ERROR)
        }
    }

    @Test
    fun `should log only ERROR when logger level is ERROR`() = testCoroutineDispatcher.runTest {
        val publisher =
            TestAbstractBufferedEventsPublisher(this, EventLevel.ERROR, Duration.ofMillis(500), batchSize = 1000)

        publisher.publish(Event(EVENT_NAME, EventLevel.TRACE))
        publisher.publish(Event(EVENT_NAME, EventLevel.DEBUG))
        publisher.publish(Event(EVENT_NAME, EventLevel.INFO))
        publisher.publish(Event(EVENT_NAME, EventLevel.WARN))
        publisher.publish(Event(EVENT_NAME, EventLevel.ERROR))

        assertThat(publisher.bufferedData).all {
            hasSize(1)
            index(0).prop(Event::level).isEqualTo(EventLevel.ERROR)
        }
    }

    @Test
    @Timeout(5)
    fun `should publish when buffer is full`() = testCoroutineDispatcher.run {
        val publisher = TestAbstractBufferedEventsPublisher(this, EventLevel.INFO, Duration.ofMinutes(10), 10, 2)
        publisher.start()

        repeat(25) {
            publisher.publish(Event(EVENT_NAME, EventLevel.WARN))
        }

        publisher.publicationCountDownLatch.await()
        assertEquals(2, publisher.executionTimes.size)
        assertEquals(20, publisher.publishedCount.get())
    }

    @Test
    @Timeout(5)
    fun `should publish when linger time is over`() = testCoroutineDispatcher.run {
        val publisher = TestAbstractBufferedEventsPublisher(this, EventLevel.INFO, Duration.ofMillis(400), 100, 2)
        publisher.start()

        repeat(2) {
            delay(300)
            publisher.publish(Event(EVENT_NAME, EventLevel.WARN))
        }

        publisher.publicationCountDownLatch.await()
        assertEquals(2, publisher.executionTimes.size)
        assertEquals(2, publisher.publishedCount.get())
    }

    @Test
    @Timeout(5)
    fun `should log even when logs are faster than publish`() = testCoroutineDispatcher.run {
        val publisher = TestAbstractBufferedEventsPublisher(this, EventLevel.INFO, Duration.ofMinutes(1), 1, 30) {
            Thread.sleep(30)
        }
        publisher.start()

        repeat(30) {
            publisher.publish(Event(EVENT_NAME, EventLevel.ERROR))
        }

        publisher.publicationCountDownLatch.await()
        assertEquals(30, publisher.executionTimes.size)
        assertEquals(30, publisher.publishedCount.get())
    }


    @Test
    @Timeout(1)
    fun `should support concurrent logs`() = testCoroutineDispatcher.run {
        val publisher = TestAbstractBufferedEventsPublisher(this, EventLevel.INFO, Duration.ofMinutes(1), 1000)
        publisher.start()
        val job1 = launch {
            repeat(300) {
                publisher.publish(Event(EVENT_NAME, EventLevel.WARN))
            }
        }
        val job2 = launch {
            repeat(300) {
                publisher.publish(Event(EVENT_NAME, EventLevel.WARN))
            }
        }

        repeat(300) {
            publisher.publish(Event(EVENT_NAME, EventLevel.WARN))
        }
        job1.join()
        job2.join()

        assertEquals(900, publisher.bufferedData.size)
    }

    @Test
    @Timeout(10)
    fun `given concurrent logs filling many batches when stopping then each event is published exactly once`() =
        runBlocking {
            val scope = CoroutineScope(Dispatchers.Default + SupervisorJob())
            val publisher = TestAbstractBufferedEventsPublisher(scope, EventLevel.INFO, Duration.ofMinutes(1), 7)
            publisher.start()

            (1..4).map {
                scope.launch {
                    repeat(2_500) { publisher.publish(Event(EVENT_NAME, EventLevel.WARN)) }
                }
            }.joinAll()
            publisher.stop()
            scope.cancel()

            assertEquals(10_000, publisher.publishedCount.get())
            Assertions.assertTrue(publisher.bufferedData.isEmpty())
        }

    @Test
    @Timeout(5)
    fun `stopping the logger should force publish`() = testCoroutineDispatcher.runTest {
        val publisher = TestAbstractBufferedEventsPublisher(this, EventLevel.INFO, Duration.ofMinutes(1), 100, 1)

        publisher.start()
        publisher.publish(Event(EVENT_NAME, EventLevel.WARN))
        publisher.stop()

        publisher.publicationCountDownLatch.await()
        assertEquals(1, publisher.executionTimes.size)
        assertEquals(1, publisher.publishedCount.get())
    }

    companion object {

        const val EVENT_NAME = "event-name"

    }

    @Test
    fun `given events being exported when the limit is reached then the callers wait until enough of them are exported`() =
        testCoroutineDispatcher.run {
            // given
            val publisher = AsynchronousEventsPublisher(this)
            publisher.start()

            // when
            repeat(19) { publisher.publish(Event(EVENT_NAME, EventLevel.INFO)) }

            // then
            assertThat(publisher.hasCapacity).isTrue()
            withTimeout(1000) { publisher.awaitCapacity() }

            // when
            publisher.publish(Event(EVENT_NAME, EventLevel.INFO))

            // then
            assertThat(publisher.hasCapacity).isFalse()
            val waiter = launch { publisher.awaitCapacity() }
            publisher.succeed(3)
            delay(100)
            assertThat(waiter.isCompleted).isFalse()

            // when
            publisher.succeed(1)

            // then
            withTimeout(1000) { waiter.join() }
            assertThat(publisher.hasCapacity).isTrue()
            publisher.stop()
        }

    @Test
    fun `given callers waiting when the events are lost then the callers resume and the losses are notified`() =
        testCoroutineDispatcher.run {
            // given
            val publisher = AsynchronousEventsPublisher(this)
            val lostCount = AtomicInteger()
            publisher.onEventsLost(lostCount::addAndGet)
            publisher.start()
            repeat(20) { publisher.publish(Event(EVENT_NAME, EventLevel.INFO)) }
            val waiter = launch { publisher.awaitCapacity() }

            // when
            publisher.fail(20)

            // then
            withTimeout(1000) { waiter.join() }
            assertThat(lostCount.get()).isEqualTo(20)
            publisher.stop()
        }

    @Test
    fun `given callers waiting when stopping then the callers resume`() = testCoroutineDispatcher.run {
        // given
        val publisher = AsynchronousEventsPublisher(this)
        publisher.start()
        repeat(20) { publisher.publish(Event(EVENT_NAME, EventLevel.INFO)) }
        val waiter = launch { publisher.awaitCapacity() }
        delay(50)

        // when
        publisher.stop()

        // then
        withTimeout(1000) { waiter.join() }
    }

    @Test
    fun `given a synchronous export when it fails then the events are lost and the capacity is released`() =
        testCoroutineDispatcher.run {
            // given
            val publisher = TestAbstractBufferedEventsPublisher(
                this, EventLevel.TRACE, Duration.ofMinutes(1), batchSize = 10, maxPendingEvents = 10
            ) { throw IllegalStateException("The export failed") }
            val lost = CompletableDeferred<Int>()
            publisher.onEventsLost(lost::complete)
            publisher.start()

            // when
            repeat(10) { publisher.publish(Event(EVENT_NAME, EventLevel.INFO)) }

            // then
            withTimeout(1000) {
                assertThat(lost.await()).isEqualTo(10)
                publisher.awaitCapacity()
            }
            publisher.stop()
        }

    @Test
    fun `given concurrent producers waiting for the capacity when exporting then all the events are exported within the limit`() =
        testCoroutineDispatcher.run {
            // given
            val producers = 50
            val maxBacklog = AtomicInteger()
            val backlog = AtomicInteger()
            val publisher = AsynchronousEventsPublisher(this, maxEvents = 200) { count ->
                launch(Dispatchers.Default) {
                    delay(1)
                    backlog.addAndGet(-count)
                    succeed(count)
                }
            }
            publisher.start()

            // when
            (1..producers).map {
                launch(Dispatchers.Default) {
                    repeat(500) {
                        publisher.awaitCapacity()
                        maxBacklog.accumulateAndGet(backlog.incrementAndGet(), Math::max)
                        publisher.publish(Event(EVENT_NAME, EventLevel.INFO))
                    }
                }
            }.joinAll()
            publisher.stop()

            // then
            withTimeout(5000) {
                while (backlog.get() > 0) delay(10)
            }
            // Each producer might have been about to publish when the limit was reached.
            assertThat(maxBacklog.get()).isLessThanOrEqualTo(200 + producers)
        }

    /**
     * Publisher with batches of 10 events, the export of which is completed by the test.
     */
    private class AsynchronousEventsPublisher(
        coroutineScope: CoroutineScope,
        private val maxEvents: Int = 20,
        private val onPublish: AsynchronousEventsPublisher.(Int) -> Unit = {}
    ) : AbstractBufferedEventsPublisher(EventLevel.TRACE, Duration.ofMillis(50), 10, coroutineScope) {

        override val maxPendingEvents: Int
            get() = maxEvents

        override val asynchronousExport = true

        override suspend fun publish(values: List<Event>) = onPublish(values.size)

        fun succeed(count: Int) = exportSucceeded(count)

        fun fail(count: Int) = exportFailed(count, RuntimeException("The broker is not reachable"))
    }

    class TestAbstractBufferedEventsPublisher(
        coroutineScope: CoroutineScope,
        loggableLevel: EventLevel,
        lingerDuration: Duration,
        batchSize: Int,
        expectedPublications: Int = Int.MAX_VALUE,
        override val maxPendingEvents: Int = DEFAULT_MAX_PENDING_EVENTS,
        private val doOnPublish: (() -> Unit) = {}
    ) :
        AbstractBufferedEventsPublisher(loggableLevel, lingerDuration, batchSize, coroutineScope) {

        val executionTimes = mutableListOf<Instant>()

        val publicationCountDownLatch = CountDownLatch(expectedPublications)

        val bufferedData: LinkedList<Event>
            get() = LinkedList(buffer)

        val publishedCount = AtomicInteger()

        override suspend fun publish(values: List<Event>) {
            doOnPublish()
            publishedCount.addAndGet(values.size)
            executionTimes.add(Instant.now())
            publicationCountDownLatch.countDown()
        }

    }
}
