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

package io.qalipsis.api.scenario.descriptor.steps

import io.qalipsis.api.annotations.PluginComponent
import io.qalipsis.api.scenario.descriptor.BindingContext
import io.qalipsis.api.scenario.descriptor.ObjectNode
import io.qalipsis.api.scenario.descriptor.atLeast
import io.qalipsis.api.scenario.descriptor.expression.EvaluationScope
import io.qalipsis.api.scenario.descriptor.positiveDuration
import io.qalipsis.api.scenario.descriptor.properties
import io.qalipsis.api.scenario.descriptor.value
import io.qalipsis.api.steps.StepSpecification
import io.qalipsis.api.steps.acceleratingPace
import io.qalipsis.api.steps.constantPace
import io.qalipsis.api.steps.delay
import io.qalipsis.api.steps.pace
import io.qalipsis.api.steps.randomDelay
import java.time.Duration

/**
 * Waits before forwarding the input: `delay: 200ms`.
 */
@PluginComponent
internal class DelayBinder : NextStepBinder("delay") {

    override val properties = properties {
        value(DURATION, Duration::class, "Duration to wait, at least 1 ms", required = true, shorthand = true)
    }

    override fun bind(previous: AnyStep, node: ObjectNode, context: BindingContext) =
        previous.delay(context.value<Duration>(node.required(DURATION)))

    private companion object {
        const val DURATION = "duration"
    }
}

/**
 * Waits for a random duration before forwarding the input: `randomDelay: { min: 100ms, max: 2s }`.
 */
@PluginComponent
internal class RandomDelayBinder : NextStepBinder("randomDelay") {

    override val properties = properties {
        value(MIN, Duration::class, "Shortest duration to wait, defaults to 0")
        value(MAX, Duration::class, "Longest duration to wait, at least 1 ms, defaults to 1 second")
    }

    override fun bind(previous: AnyStep, node: ObjectNode, context: BindingContext): StepSpecification<*, *, *> {
        val min = context.value<Duration>(node, MIN)
        val max = context.value<Duration>(node, MAX)
        // The default values are the ones of the DSL.
        return when {
            min != null && max != null -> previous.randomDelay(min, max)
            min != null -> previous.randomDelay(min = min)
            max != null -> previous.randomDelay(max = max)
            else -> previous.randomDelay()
        }
    }

    private companion object {
        const val MIN = "min"
        const val MAX = "max"
    }
}

/**
 * Forwards the inputs of each minion at a given pace, whatever the one of the previous step is:
 *
 * ```yaml
 * - pace: { constant: 1s }
 * - pace: { accelerating: { startPeriodMs: 1000, accelerator: 1.5, minPeriodMs: 100 } }
 * - pace: { expression: pastPeriodMs + 10 }
 * ```
 */
@PluginComponent
internal class PaceBinder : NextStepBinder("pace") {

    override val properties = properties {
        value(CONSTANT, Duration::class, "Period between two records")
        obj(ACCELERATING, "Period divided by a factor after each record") {
            value(START_PERIOD, Long::class, "First period, in milliseconds", required = true)
            value(ACCELERATOR, Double::class, "Factor dividing the period after each record", required = true)
            value(MIN_PERIOD, Long::class, "Shortest period, in milliseconds", required = true)
        }
        expression(EXPRESSION, "Expression returning the next period from `$PAST_PERIOD`, the previous one or 0, in milliseconds")
    }

    override fun bind(previous: AnyStep, node: ObjectNode, context: BindingContext): StepSpecification<*, *, *> =
        when (node.exactlyOneOf(CONSTANT, ACCELERATING, EXPRESSION)) {
            CONSTANT -> previous.constantPace(context.positiveDuration(node, CONSTANT)!!)
            ACCELERATING -> accelerate(previous, node.required(ACCELERATING).asObject(), context)
            else -> context.duration(node.required(EXPRESSION), setOf(PAST_PERIOD)).let { period ->
                previous.pace { period.evaluate(EvaluationScope(null, mapOf(PAST_PERIOD to it))).toMillis() }
            }
        }

    /**
     * Binds `accelerating`, whose period is divided by the accelerator after each record, until the minimum is reached.
     */
    private fun accelerate(previous: AnyStep, node: ObjectNode, context: BindingContext): StepSpecification<*, *, *> {
        val accelerator = context.value<Double>(node.required(ACCELERATOR))
        if (accelerator <= 0) throw node.required(ACCELERATOR).error("The value of '$ACCELERATOR' should be positive")
        return previous.acceleratingPace(
            startPeriodMs = context.atLeast(node, START_PERIOD, 1L)!!,
            accelerator = accelerator,
            minPeriodMs = context.atLeast(node, MIN_PERIOD, 0L)!!
        )
    }

    private companion object {
        const val CONSTANT = "constant"
        const val ACCELERATING = "accelerating"
        const val EXPRESSION = "expression"
        const val START_PERIOD = "startPeriodMs"
        const val ACCELERATOR = "accelerator"
        const val MIN_PERIOD = "minPeriodMs"
        const val PAST_PERIOD = "pastPeriodMs"
    }
}
