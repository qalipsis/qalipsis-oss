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
import io.qalipsis.api.context.StepContext
import io.qalipsis.api.context.StepError
import io.qalipsis.api.scenario.descriptor.BindingContext
import io.qalipsis.api.scenario.descriptor.CommonStepProperties
import io.qalipsis.api.scenario.descriptor.ObjectNode
import io.qalipsis.api.scenario.descriptor.expression.EvaluationScope
import io.qalipsis.api.scenario.descriptor.properties
import io.qalipsis.api.scenario.descriptor.value
import io.qalipsis.api.steps.EvolutionVerificationStepSpecification
import io.qalipsis.api.steps.StepSpecification
import io.qalipsis.api.steps.validate
import io.qalipsis.api.steps.verify
import io.qalipsis.api.steps.verifyAndMap
import io.qalipsis.api.steps.verifyDecreasing
import io.qalipsis.api.steps.verifyIncreasing

/**
 * Adds an error for each condition that the input does not satisfy:
 *
 * ```yaml
 * - validate:
 *     - input.id != ""
 *     - { expression: input.price > 0, message: "The price is {{ input.price }}" }
 * ```
 */
@PluginComponent
internal class ValidateBinder : NextStepBinder("validate") {

    override val properties = properties {
        objects(RULES, "Conditions that the input should satisfy", Rule.PROPERTIES, required = true, shorthand = true)
    }

    override fun bind(previous: AnyStep, node: ObjectNode, context: BindingContext): StepSpecification<*, *, *> {
        val rules = Rule.listOf(node.required(RULES), context)
        return previous.validate { input -> rules.mapNotNull { it.violation(input) }.map { StepError(it) } }
    }

    private companion object {
        const val RULES = "rules"
    }
}

private const val THAT = "that"

/**
 * Fails with the messages of all the conditions that the input does not satisfy, as the assertions of a Kotlin scenario.
 */
private fun List<Rule>.verify(input: Any?) {
    val violations = mapNotNull { it.violation(input) }
    if (violations.isNotEmpty()) throw AssertionError(violations.joinToString("; "))
}

/**
 * Verifies the input, and forwards it when all the conditions are satisfied:
 *
 * ```yaml
 * - verify: input.status == 200
 * - verify: { that: [ { expression: input.status == 200, message: "The status is {{ input.status }}" } ] }
 * ```
 */
@PluginComponent
internal class VerifyBinder : NextStepBinder("verify") {

    override val properties = properties {
        objects(THAT, "Conditions that the input should satisfy", Rule.PROPERTIES, required = true, shorthand = true)
    }

    override fun bind(previous: AnyStep, node: ObjectNode, context: BindingContext): StepSpecification<*, *, *> {
        val rules = Rule.listOf(node.required(THAT), context)
        return previous.verify { input -> rules.verify(input) }
    }
}

/**
 * Verifies the input, and converts it when all the conditions are satisfied:
 * `verifyAndMap: { that: input.status == 200, map: input.body }`.
 */
@PluginComponent
internal class VerifyAndMapBinder : NextStepBinder("verifyAndMap") {

    override val properties = properties {
        objects(THAT, "Conditions that the input should satisfy", Rule.PROPERTIES, required = true)
        expression(MAP, "Expression returning the output, using `input`", required = true)
    }

    override fun bind(previous: AnyStep, node: ObjectNode, context: BindingContext): StepSpecification<*, *, *> {
        val rules = Rule.listOf(node.required(THAT), context)
        val output = context.expression(node.required(MAP), INPUT_ONLY)
        return previous.verifyAndMap { input ->
            rules.verify(input)
            output.evaluate(EvaluationScope(input))
        }
    }

    private companion object {
        const val MAP = "map"
    }
}

/**
 * Verifies how a value evolves from a record to the next one having the same key:
 *
 * ```yaml
 * - verifyIncreasing:
 *     name: growing-balance
 *     key: input.accountId
 *     value: input.balance
 *     orderedBy: input.timestamp
 *     percentile: 95
 * ```
 */
internal abstract class EvolutionBinder(
    type: String,
    private val verification: AnyStep.(
        name: String, key: (StepContext<Any?, Any?>, Any?) -> Any?, value: (Any?) -> Comparable<Any>?
    ) -> EvolutionVerificationStepSpecification<Any?>
) : NextStepBinder(type) {

    override val properties = properties {
        value(CommonStepProperties.NAME, String::class, "Name of the step, unique in the scenario", required = true, display = true)
        expression(KEY, "Expression returning the key of the record, using `input` and `context`", required = true)
        expression(VALUE, "Expression returning the value to compare with the previous one, using `input`", required = true)
        expression(ORDERED_BY, "Expression returning the position of the record, using `input`, defaults to the order of arrival")
        value(PERCENTILE, Double::class, "Minimal percentage of the evolutions in the expected direction, defaults to 100")
    }

    override fun bind(previous: AnyStep, node: ObjectNode, context: BindingContext): StepSpecification<*, *, *> {
        val key = context.expression(node.required(KEY), INPUT_AND_CONTEXT)
        val value = context.comparable(node.required(VALUE))
        val order = node[ORDERED_BY]?.let { context.comparable(it) }
        val percentile = context.value<Double>(node, PERCENTILE)
        return previous.verification(
            context.value(node.required(CommonStepProperties.NAME)),
            { stepContext, input -> key.evaluate(stepContext.scope(input)) },
            { input -> value.evaluate(EvaluationScope(input)) }
        ).also { step ->
            order?.let { step.orderedBy { input -> it.evaluate(EvaluationScope(input)) } }
            percentile?.let { step.shouldSatisfy { percentile(it) } }
        }
    }

    private companion object {
        const val KEY = "key"
        const val VALUE = "value"
        const val ORDERED_BY = "orderedBy"
        const val PERCENTILE = "percentile"
    }
}

@PluginComponent
internal class VerifyIncreasingBinder :
    EvolutionBinder("verifyIncreasing", { name, key, value -> verifyIncreasing(name, key, value) })

@PluginComponent
internal class VerifyDecreasingBinder :
    EvolutionBinder("verifyDecreasing", { name, key, value -> verifyDecreasing(name, key, value) })
