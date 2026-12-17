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

package io.qalipsis.api.scenario.descriptor.expression

import assertk.assertThat
import assertk.assertions.isEqualTo
import io.micronaut.core.beans.BeanIntrospection
import io.mockk.every
import io.qalipsis.api.context.StepContext
import io.qalipsis.test.mockk.relaxedMockk
import org.junit.jupiter.api.Test

internal class StepContextViewTest {

    @Test
    internal fun `should expose the properties of the context to the expressions`() {
        val context = relaxedMockk<StepContext<Any?, Any?>> {
            every { minionId } returns "minion-1"
            every { scenarioName } returns "checkout"
            every { stepName } returns "pay"
            every { stepIterationIndex } returns 3
            every { isTail } returns true
            every { toEventTags() } returns mapOf("zone" to "at")
        }

        val view = StepContextView(context)
        val properties = BeanIntrospection.getIntrospection(StepContextView::class.java).beanProperties
            .associate { it.name to it.get(view) }

        assertThat(properties).isEqualTo(
            mapOf(
                "minionId" to "minion-1", "scenarioName" to "checkout", "stepName" to "pay",
                "stepIterationIndex" to 3L, "isTail" to true, "tags" to mapOf("zone" to "at")
            )
        )
    }
}
