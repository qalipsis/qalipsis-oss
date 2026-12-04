/*
 * QALIPSIS
 * Copyright (C) 2026 AERIS IT Solutions GmbH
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

package io.qalipsis.core.factory.steps.converters

import assertk.all
import assertk.assertThat
import assertk.assertions.isEmpty
import assertk.assertions.isEqualTo
import assertk.assertions.isInstanceOf
import assertk.assertions.prop
import io.qalipsis.api.steps.RandomDelayStepSpecification
import io.qalipsis.api.steps.StepCreationContext
import io.qalipsis.api.steps.StepCreationContextImpl
import io.qalipsis.core.factory.steps.RandomDelayStep
import io.qalipsis.test.assertk.prop
import io.qalipsis.test.mockk.relaxedMockk
import io.qalipsis.test.steps.AbstractStepSpecificationConverterTest
import kotlinx.coroutines.runBlocking
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import java.time.Duration

/**
 * @author Eric Jessé
 */
@Suppress("UNCHECKED_CAST")
internal class RandomDelayStepSpecificationConverterTest :
    AbstractStepSpecificationConverterTest<RandomDelayStepSpecificationConverter>() {

    @Test
    override fun `should support expected spec`() {
        // when+then
        assertTrue(converter.support(relaxedMockk<RandomDelayStepSpecification<*>>()))
    }

    @Test
    override fun `should not support unexpected spec`() {
        // when+then
        assertFalse(converter.support(relaxedMockk()))
    }

    @Test
    internal fun `should convert spec with name to step`() = runBlocking {
        // given
        val spec = RandomDelayStepSpecification<Int>(Duration.ofMillis(12), Duration.ofMillis(123))
        spec.name = "my-step"
        val creationContext = StepCreationContextImpl(scenarioSpecification, directedAcyclicGraph, spec)

        // when
        converter.convert<String, Int>(creationContext as StepCreationContext<RandomDelayStepSpecification<*>>)

        // then
        assertThat(creationContext.createdStep!!).isInstanceOf(RandomDelayStep::class).all {
            prop(RandomDelayStep<*>::name).isEqualTo("my-step")
            prop("minMillis").isEqualTo(12L)
            prop("maxMillisExclusive").isEqualTo(124L)
        }
    }

    @Test
    internal fun `should convert spec without name to step`() = runBlocking {
        // given
        val spec = RandomDelayStepSpecification<Int>(Duration.ofMillis(12), Duration.ofMillis(123))
        val creationContext = StepCreationContextImpl(scenarioSpecification, directedAcyclicGraph, spec)

        // when
        converter.convert<String, Int>(creationContext as StepCreationContext<RandomDelayStepSpecification<*>>)

        // then
        assertThat(creationContext.createdStep!!).isInstanceOf(RandomDelayStep::class).all {
            prop(RandomDelayStep<*>::name).isEmpty()
            prop("minMillis").isEqualTo(12L)
            prop("maxMillisExclusive").isEqualTo(124L)
        }
    }
}
