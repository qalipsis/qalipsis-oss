/*
 * QALIPSIS
 * Copyright (C) 2026 AERIS IT Solutions GmbH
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

package io.qalipsis.api.steps

import assertk.assertThat
import assertk.assertions.containsExactly
import io.qalipsis.api.exceptions.InvalidSpecificationException
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.assertThrows
import java.time.Duration

internal class RandomDelayStepSpecificationTest {

    @Test
    fun `given durations when adding a random delay then the step is added as next`() {
        val previousStep = DummyStepSpecification()

        previousStep.randomDelay(Duration.ofMillis(12), Duration.ofMillis(123))

        assertThat(previousStep.nextSteps).containsExactly(
            RandomDelayStepSpecification<Int>(Duration.ofMillis(12), Duration.ofMillis(123))
        )
    }

    @Test
    fun `given milliseconds when adding a random delay then the step is added as next`() {
        val previousStep = DummyStepSpecification()

        previousStep.randomDelay(12, 123)

        assertThat(previousStep.nextSteps).containsExactly(
            RandomDelayStepSpecification<Int>(Duration.ofMillis(12), Duration.ofMillis(123))
        )
    }

    @Test
    fun `given no bound when adding a random delay then the delay is between 0 and 1 second`() {
        val previousStep = DummyStepSpecification()

        previousStep.randomDelay()

        assertThat(previousStep.nextSteps).containsExactly(
            RandomDelayStepSpecification<Int>(Duration.ZERO, Duration.ofSeconds(1))
        )
    }

    @Test
    fun `given equal bounds when adding a random delay then the step is added as next`() {
        val previousStep = DummyStepSpecification()

        previousStep.randomDelay(min = Duration.ofMillis(50), max = Duration.ofMillis(50))

        assertThat(previousStep.nextSteps).containsExactly(
            RandomDelayStepSpecification<Int>(Duration.ofMillis(50), Duration.ofMillis(50))
        )
    }

    @Test
    fun `given a negative minimum when adding a random delay then an error is thrown`() {
        assertThrows<InvalidSpecificationException> {
            DummyStepSpecification().randomDelay(-1, 10)
        }
    }

    @Test
    fun `given a zero maximum when adding a random delay then an error is thrown`() {
        assertThrows<InvalidSpecificationException> {
            DummyStepSpecification().randomDelay(Duration.ZERO, Duration.ZERO)
        }
    }

    @Test
    fun `given a maximum shorter than 1 ms when adding a random delay then an error is thrown`() {
        assertThrows<InvalidSpecificationException> {
            DummyStepSpecification().randomDelay(Duration.ZERO, Duration.ofNanos(999_999))
        }
    }

    @Test
    fun `given a maximum shorter than the minimum when adding a random delay then an error is thrown`() {
        assertThrows<InvalidSpecificationException> {
            DummyStepSpecification().randomDelay(20, 10)
        }
    }
}
