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

import io.qalipsis.api.context.StepContext
import io.qalipsis.api.context.StepName
import io.qalipsis.api.context.StepStartStopContext
import io.qalipsis.api.logging.LoggerHelper.logger
import io.qalipsis.api.steps.AbstractStep
import java.util.concurrent.atomic.AtomicLong
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

/**
 * General purpose step to read data from a source sequentially, transform and forward.
 *
 * @property reader the reader providing the raw values in an iterative way
 * @property processor validates and transforms the raw values individually
 * @property converter converts the raw values to forward them individually to next steps
 *
 * @param R raw type returned by [reader]
 * @param T intermediate type from [processor] to [converter]
 * @param O output type returned by the step
 *
 * @author Eric Jessé
 */
class SequentialDatasourceStep<R, T, O>(
    name: StepName,
    private val reader: DatasourceIterativeReader<R>,
    private val processor: DatasourceObjectProcessor<R, T>,
    private val converter: DatasourceObjectConverter<T, O>
) : AbstractStep<Unit, O>(name, null) {

    private val rowIndex = AtomicLong()

    private val readingMutex = Mutex()

    override suspend fun start(context: StepStartStopContext) {
        log.trace { "Starting datasource reader for step $name" }
        rowIndex.set(0)
        converter.start(context)
        processor.start(context)
        reader.start(context)
    }

    override suspend fun stop(context: StepStartStopContext) {
        log.trace { "Stopping datasource reader for step $name" }
        kotlin.runCatching {
            reader.stop(context)
        }
        kotlin.runCatching {
            processor.stop(context)
        }
        kotlin.runCatching {
            converter.stop(context)
        }
        log.trace { "Datasource reader stopped for step $name" }
    }

    override suspend fun execute(context: StepContext<Unit, O>) {
        log.trace { "Sequential datasource reader for step $name" }
        // The minions share the reader, which is generally not thread-safe, and checking whether a record remains
        // must be atomic with reading it.
        readingMutex.withLock {
            if (reader.hasNext()) {
                val value = processor.process(rowIndex, reader.next())
                log.trace { "Received one record" }
                converter.supply(rowIndex, value, context)
            } else {
                context.isTail = true
            }
        }
    }

    companion object {

        private val log = logger()

    }
}
