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
import io.qalipsis.api.meters.steps.GaugeOperation
import io.qalipsis.api.meters.steps.RateIncrement
import io.qalipsis.api.meters.steps.counter
import io.qalipsis.api.meters.steps.expectations.CounterExpectationSpec
import io.qalipsis.api.meters.steps.expectations.DistributionSummaryExpectationSpec
import io.qalipsis.api.meters.steps.expectations.GaugeExpectationSpec
import io.qalipsis.api.meters.steps.expectations.RateExpectationSpec
import io.qalipsis.api.meters.steps.expectations.ThroughputExpectationSpec
import io.qalipsis.api.meters.steps.expectations.TimerExpectationSpec
import io.qalipsis.api.meters.steps.gauge
import io.qalipsis.api.meters.steps.rate
import io.qalipsis.api.meters.steps.summary
import io.qalipsis.api.meters.steps.throughput
import io.qalipsis.api.meters.steps.timer
import io.qalipsis.api.scenario.descriptor.BindingContext
import io.qalipsis.api.scenario.descriptor.CommonStepProperties
import io.qalipsis.api.scenario.descriptor.ObjectNode
import io.qalipsis.api.scenario.descriptor.PropertiesBuilder
import io.qalipsis.api.scenario.descriptor.PropertiesDeclaration
import io.qalipsis.api.scenario.descriptor.properties
import io.qalipsis.api.scenario.descriptor.value
import io.qalipsis.api.steps.StepSpecification
import java.time.Duration

private const val VALUE = "value"

/**
 * Declares the properties of a meter: its name, the ones of [content], then its expectations.
 */
private fun meterProperties(expectations: MeterExpectations<*, *>, content: PropertiesBuilder.() -> Unit): PropertiesDeclaration =
    properties {
        value(
            CommonStepProperties.NAME, String::class, "Name of the meter and of the step, unique in the scenario",
            required = true, display = true
        )
        content()
        expectations.declare(this)
    }

/**
 * Returns the property `name`, which is the name of the meter and not only the one of the step.
 */
private fun BindingContext.meterName(node: ObjectNode): String = value(node.required(CommonStepProperties.NAME))

/**
 * Adds the value to a counter: `counter: { name: items, value: input.items.size() }`.
 */
@PluginComponent
internal class CounterBinder : NextStepBinder("counter") {

    private val expectations = MeterExpectations<CounterExpectationSpec, Double>(Double::class, mapOf("count" to { count }))

    override val properties = meterProperties(expectations) {
        expression(VALUE, "Expression returning the number to add, using `input` and `context`", required = true)
    }

    override fun bind(previous: AnyStep, node: ObjectNode, context: BindingContext): StepSpecification<*, *, *> {
        val value = context.number(node.required(VALUE), INPUT_AND_CONTEXT)
        return previous.counter(context.meterName(node)) { stepContext, input -> value.evaluate(stepContext.scope(input)) }
            .apply { shouldSatisfy { expectations.bind(this, node, context) } }
    }
}

/**
 * Sets the value of a gauge, or adds to it: `gauge: { name: pending, operation: ADD, value: input.delta }`.
 */
@PluginComponent
internal class GaugeBinder : NextStepBinder("gauge") {

    private val expectations = MeterExpectations<GaugeExpectationSpec, Double>(Double::class, mapOf("value" to { value }))

    override val properties = meterProperties(expectations) {
        expression(VALUE, "Expression returning the number to set or to add, using `input` and `context`", required = true)
        value(OPERATION, GaugeOperation::class, "Whether the number replaces the current one or is added to it, defaults to SET")
    }

    override fun bind(previous: AnyStep, node: ObjectNode, context: BindingContext): StepSpecification<*, *, *> {
        val value = context.number(node.required(VALUE), INPUT_AND_CONTEXT)
        val operation = context.value<GaugeOperation>(node, OPERATION) ?: GaugeOperation.SET
        return previous.gauge(context.meterName(node), operation) { stepContext, input -> value.evaluate(stepContext.scope(input)) }
            .apply { shouldSatisfy { expectations.bind(this, node, context) } }
    }

    private companion object {
        const val OPERATION = "operation"
    }
}

/**
 * Computes the rate of a quantity in a total:
 *
 * ```yaml
 * - rate:
 *     name: success
 *     value: { observedDelta: "input.success ? 1 : 0", totalDelta: 1 }
 * ```
 */
@PluginComponent
internal class RateBinder : NextStepBinder("rate") {

    private val expectations = MeterExpectations<RateExpectationSpec, Double>(Double::class, mapOf("current" to { current }))

    override val properties = meterProperties(expectations) {
        obj(VALUE, "Quantities to add", required = true) {
            expression(OBSERVED, "Expression returning the number to add to the observed quantity, using `input` and `context`", true)
            expression(TOTAL, "Expression returning the number to add to the total, using `input` and `context`", true)
        }
    }

    override fun bind(previous: AnyStep, node: ObjectNode, context: BindingContext): StepSpecification<*, *, *> {
        val value = node.required(VALUE).asObject()
        val observed = context.number(value.required(OBSERVED), INPUT_AND_CONTEXT)
        val total = context.number(value.required(TOTAL), INPUT_AND_CONTEXT)
        return previous.rate(context.meterName(node)) { stepContext, input ->
            val scope = stepContext.scope(input)
            RateIncrement(observed.evaluate(scope), total.evaluate(scope))
        }.apply { shouldSatisfy { expectations.bind(this, node, context) } }
    }

    private companion object {
        const val OBSERVED = "observedDelta"
        const val TOTAL = "totalDelta"
    }
}

/**
 * Computes a quantity by second: `throughput: { name: orders }`, or `throughput: { name: bytes, value: input.size }`.
 */
@PluginComponent
internal class ThroughputBinder : NextStepBinder("throughput") {

    private val expectations = MeterExpectations<ThroughputExpectationSpec, Double>(
        Double::class, mapOf("current" to { current }, "max" to { max }, "mean" to { mean }), { percentile(it) }
    )

    override val properties = meterProperties(expectations) {
        expression(VALUE, "Expression returning the number to add, using `input` and `context`, defaults to 1")
    }

    override fun bind(previous: AnyStep, node: ObjectNode, context: BindingContext): StepSpecification<*, *, *> {
        val value = node[VALUE]?.let { context.number(it, INPUT_AND_CONTEXT) }
        val name = context.meterName(node)
        val step = value?.let { previous.throughput(name) { stepContext, input -> it.evaluate(stepContext.scope(input)) } }
            ?: previous.throughput(name)
        return step.apply { shouldSatisfy { expectations.bind(this, node, context) } }
    }
}

/**
 * Computes the distribution of the values: `summary: { name: basket, value: input.total }`.
 */
@PluginComponent
internal class SummaryBinder : NextStepBinder("summary") {

    private val expectations = MeterExpectations<DistributionSummaryExpectationSpec, Double>(
        Double::class, mapOf("max" to { max }, "mean" to { mean }), { percentile(it) }
    )

    override val properties = meterProperties(expectations) {
        expression(VALUE, "Expression returning the number to record, using `input` and `context`", required = true)
    }

    override fun bind(previous: AnyStep, node: ObjectNode, context: BindingContext): StepSpecification<*, *, *> {
        val value = context.number(node.required(VALUE), INPUT_AND_CONTEXT)
        return previous.summary(context.meterName(node)) { stepContext, input -> value.evaluate(stepContext.scope(input)) }
            .apply { shouldSatisfy { expectations.bind(this, node, context) } }
    }
}

/**
 * Computes the distribution of the durations: `timer: { name: latency, value: input.duration }`.
 */
@PluginComponent
internal class TimerBinder : NextStepBinder("timer") {

    private val expectations = MeterExpectations<TimerExpectationSpec, Duration>(
        Duration::class, mapOf("max" to { max }, "mean" to { mean }), { percentile(it) }
    )

    override val properties = meterProperties(expectations) {
        expression(VALUE, "Expression returning the duration to record, or a number of milliseconds, using `input` and `context`", true)
    }

    override fun bind(previous: AnyStep, node: ObjectNode, context: BindingContext): StepSpecification<*, *, *> {
        val value = context.duration(node.required(VALUE), INPUT_AND_CONTEXT)
        return previous.timer(context.meterName(node)) { stepContext, input -> value.evaluate(stepContext.scope(input)) }
            .apply { shouldSatisfy { expectations.bind(this, node, context) } }
    }
}
