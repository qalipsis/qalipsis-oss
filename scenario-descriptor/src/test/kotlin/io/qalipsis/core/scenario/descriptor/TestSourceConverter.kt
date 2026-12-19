/*
 * QALIPSIS
 * Copyright (C) 2022 AERIS IT Solutions GmbH
 *
 * This program is dual-licensed: you may use, modify and distribute it under the terms of either
 *
 *   1. the GNU Affero General Public License as published by the Free Software Foundation,
 *      either version 3 of the License, or (at your option) any later version; or
 *   2. a commercial license agreement concluded with AERIS IT Solutions GmbH.
 *
 * Under the GNU Affero General Public License, this program is distributed in the hope that it
 * will be useful, but WITHOUT ANY WARRANTY; without even the implied warranty of
 * MERCHANTABILITY or FITNESS FOR A PARTICULAR PURPOSE.  See the
 * GNU Affero General Public License for more details.
 *
 * You should have received a copy of the GNU Affero General Public License
 * along with this program.  If not, see <http://www.gnu.org/licenses/>.
 * For the commercial license, see LICENSE-COMMERCIAL.md at the root of the repository.
 *
 */

package io.qalipsis.core.scenario.descriptor

import io.qalipsis.api.annotations.StepConverter
import io.qalipsis.api.steps.StepCreationContext
import io.qalipsis.api.steps.StepSpecification
import io.qalipsis.api.steps.StepSpecificationConverter
import io.qalipsis.api.steps.datasource.DatasourceIterativeReader
import io.qalipsis.api.steps.datasource.DatasourceRecordObjectConverter
import io.qalipsis.api.steps.datasource.IterativeDatasourceStep
import io.qalipsis.api.steps.datasource.processors.NoopDatasourceObjectProcessor

/**
 * Converts the `test.source` into a singleton step emitting the records `r0` to `r3`, one record by minion of a
 * campaign with 4 minions.
 */
@StepConverter
internal class TestSourceConverter : StepSpecificationConverter<TestSourceSpecification> {

    override fun support(stepSpecification: StepSpecification<*, *, *>) = stepSpecification is TestSourceSpecification

    override suspend fun <I, O> convert(creationContext: StepCreationContext<TestSourceSpecification>) {
        val reader = object : DatasourceIterativeReader<String> {
            private val values = ArrayDeque<String>()

            override fun start(context: io.qalipsis.api.context.StepStartStopContext) {
                values.clear()
                values.addAll((0 until RECORDS).map { "r$it" })
            }

            override suspend fun hasNext() = values.isNotEmpty()

            override suspend fun next() = values.removeFirst()
        }
        creationContext.createdStep(
            IterativeDatasourceStep(
                creationContext.stepSpecification.name, reader, NoopDatasourceObjectProcessor(), DatasourceRecordObjectConverter()
            )
        )
    }

    companion object {
        const val RECORDS = 4
    }
}
