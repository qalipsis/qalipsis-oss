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

import io.micronaut.core.annotation.Introspected
import io.qalipsis.api.constraints.PositiveDuration
import io.qalipsis.api.constraints.PositiveOrZeroDuration
import io.qalipsis.api.exceptions.InvalidSpecificationException
import java.time.Duration

/**
 * Specification of a step pausing each execution for a random duration between [minDuration] and [maxDuration],
 * both inclusive.
 *
 * @author Eric Jessé
 */
@Introspected
data class RandomDelayStepSpecification<INPUT>(
    @PositiveOrZeroDuration val minDuration: Duration,
    @PositiveDuration val maxDuration: Duration
) : AbstractStepSpecification<INPUT, INPUT, RandomDelayStepSpecification<INPUT>>()

private val DEFAULT_RANDOM_DELAY_MIN: Duration = Duration.ZERO

private val DEFAULT_RANDOM_DELAY_MAX: Duration = Duration.ofSeconds(1)

private val SHORTEST_RANDOM_DELAY_MAX: Duration = Duration.ofMillis(1)

/**
 * Delays each execution of the workflow with a duration randomly drawn between [minMillis] and [maxMillis]
 * milliseconds, both inclusive.
 *
 * @param minMillis the shortest delay, in milliseconds, zero or positive
 * @param maxMillis the longest delay, in milliseconds, at least 1 and not shorter than [minMillis]
 */
fun <INPUT> StepSpecification<*, INPUT, *>.randomDelay(
    minMillis: Long,
    maxMillis: Long
): RandomDelayStepSpecification<INPUT> = randomDelay(Duration.ofMillis(minMillis), Duration.ofMillis(maxMillis))

/**
 * Delays each execution of the workflow with a duration randomly drawn between [min] and [max], both inclusive,
 * with a precision of one millisecond: the bounds are truncated to the millisecond.
 *
 * @param min the shortest delay, zero or positive, defaults to 0
 * @param max the longest delay, at least 1 ms long and not shorter than [min], defaults to 1 second
 */
fun <INPUT> StepSpecification<*, INPUT, *>.randomDelay(
    min: Duration = DEFAULT_RANDOM_DELAY_MIN,
    max: Duration = DEFAULT_RANDOM_DELAY_MAX
): RandomDelayStepSpecification<INPUT> {
    when {
        min.isNegative -> throw InvalidSpecificationException("The minimal random delay should not be negative")
        max < SHORTEST_RANDOM_DELAY_MAX -> throw InvalidSpecificationException("The maximal random delay should be at least 1 ms long")
        max < min -> throw InvalidSpecificationException("The maximal random delay should not be shorter than the minimal one")
    }
    val step = RandomDelayStepSpecification<INPUT>(min, max)
    this.add(step)
    return step
}
