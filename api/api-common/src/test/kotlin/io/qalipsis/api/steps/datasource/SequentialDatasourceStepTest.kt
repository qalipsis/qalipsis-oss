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

package io.qalipsis.api.steps.datasource

import assertk.assertThat
import assertk.assertions.containsExactlyInAnyOrder
import assertk.assertions.isEqualTo
import io.mockk.coEvery
import io.qalipsis.api.context.StepContext
import io.qalipsis.api.steps.datasource.processors.NoopDatasourceObjectProcessor
import io.qalipsis.test.mockk.relaxedMockk
import java.util.concurrent.ConcurrentLinkedQueue
import java.util.concurrent.atomic.AtomicInteger
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.joinAll
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.yield
import org.junit.jupiter.api.Test

internal class SequentialDatasourceStepTest {

    @Test
    fun `given concurrent minions when executing then each record is read exactly once`() = runBlocking {
        // given
        val step = SequentialDatasourceStep(
            "the-step", NotThreadSafeReader(RECORDS_COUNT), NoopDatasourceObjectProcessor(),
            DatasourceRecordObjectConverter()
        )
        step.start(relaxedMockk())
        val received = ConcurrentLinkedQueue<DatasourceRecord<Int>>()
        val tails = AtomicInteger()
        val context = relaxedMockk<StepContext<Unit, DatasourceRecord<Int>>> {
            coEvery { send(any()) } answers { received += firstArg<DatasourceRecord<Int>>() }
            coEvery { isTail = true } answers { tails.incrementAndGet() }
        }

        // when
        (1..MINIONS_COUNT).map {
            launch(Dispatchers.Default) {
                repeat(EXECUTIONS_PER_MINION) { step.execute(context) }
            }
        }.joinAll()

        // then
        assertThat(received.map { it.value }).containsExactlyInAnyOrder(*(0 until RECORDS_COUNT).toList().toTypedArray())
        assertThat(received.map { it.ordinal }).containsExactlyInAnyOrder(*(0L until RECORDS_COUNT).toList().toTypedArray())
        assertThat(tails.get()).isEqualTo(MINIONS_COUNT * EXECUTIONS_PER_MINION - RECORDS_COUNT)
    }

    /**
     * Reader returning the integers from 0, which yields while reading to expose concurrent reads.
     */
    private class NotThreadSafeReader(private val size: Int) : DatasourceIterativeReader<Int> {

        private var index = 0

        override suspend fun hasNext() = index < size

        override suspend fun next(): Int {
            val value = index
            yield()
            index = value + 1
            return value
        }
    }

    private companion object {

        const val RECORDS_COUNT = 500

        const val MINIONS_COUNT = 20

        const val EXECUTIONS_PER_MINION = 30
    }
}
