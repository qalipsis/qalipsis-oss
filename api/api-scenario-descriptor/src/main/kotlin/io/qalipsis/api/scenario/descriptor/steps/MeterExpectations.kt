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

import io.qalipsis.api.meters.steps.expectations.MeterExpectationSpecification
import io.qalipsis.api.scenario.descriptor.BindingContext
import io.qalipsis.api.scenario.descriptor.DescriptorNode
import io.qalipsis.api.scenario.descriptor.ObjectNode
import io.qalipsis.api.scenario.descriptor.PropertiesBuilder
import io.qalipsis.api.scenario.descriptor.value
import kotlin.reflect.KClass

/**
 * Expectations on the statistics of a meter, verified all along the campaign:
 *
 * ```yaml
 * percentiles: [ 95 ]                                                 # computed, without any expectation
 * shouldSatisfy:
 *   - { statistic: mean, isLessThan: 200ms }
 *   - { statistic: percentile(99), isBetween: [ 100ms, 800ms ] }
 * ```
 *
 * @param S type of the specification of the expectations in the DSL
 * @param T type of the statistics
 * @property type type of the statistics
 * @property statistics supported statistics by name, in addition to the percentiles
 * @property percentile statistic for a percentile, or `null` when the meter does not support them
 */
internal class MeterExpectations<S, T : Comparable<T>>(
    private val type: KClass<T>,
    private val statistics: Map<String, S.() -> MeterExpectationSpecification<T>>,
    private val percentile: (S.(Double) -> MeterExpectationSpecification<T>)? = null
) {

    private val names = statistics.keys + listOfNotNull(percentile?.let { "percentile(...)" })

    /**
     * Declares the properties of the expectations.
     */
    fun declare(builder: PropertiesBuilder) = with(builder) {
        if (percentile != null) {
            values(PERCENTILES, Double::class, "Percentiles to compute, in addition to the ones having an expectation")
        }
        objects(SHOULD_SATISFY, "Expectations on the statistics") {
            value(STATISTIC, String::class, "Statistic to verify: ${names.joinToString()}", required = true)
            THRESHOLDS.forEach { (name, description) -> value(name, type, description) }
            RANGES.forEach { (name, description) -> values(name, type, description) }
        }
    }

    /**
     * Applies the expectations of the document to the ones of the DSL.
     */
    fun bind(specification: S, node: ObjectNode, context: BindingContext) {
        node[PERCENTILES]?.asList()?.items?.forEach { item ->
            // Without any check, the percentile is only computed.
            percentile!!(specification, percentileOf(context.value(item), item))
        }
        node[SHOULD_SATISFY]?.asList()?.items?.forEach { bindExpectation(specification, it.asObject(), context) }
    }

    /**
     * Applies a single item of `shouldSatisfy`: exactly one check on one statistic, for example
     * `{ statistic: mean, isLessThan: 200 }` or `{ statistic: max, isBetween: [ 100, 500 ] }`.
     */
    private fun bindExpectation(specification: S, node: ObjectNode, context: BindingContext) {
        val check = node.exactlyOneOf(*THRESHOLDS.keys.toTypedArray(), *RANGES.keys.toTypedArray())
        val statistic = node.required(STATISTIC)
        if (check in RANGES) {
            val (lower, upper) = range(node.required(check), context)
            with(statistic(specification, statistic, context)) {
                if (check == IS_BETWEEN) isBetween(lower, upper) else isNotBetween(lower, upper)
            }
        } else {
            val threshold = context.value(node.required(check), type.javaObjectType)
            with(statistic(specification, statistic, context)) {
                when (check) {
                    IS_EQUAL -> isEqual(threshold)
                    IS_GREATER_THAN -> isGreaterThan(threshold)
                    IS_GREATER_THAN_OR_EQUAL -> isGreaterThanOrEqual(threshold)
                    IS_LESS_THAN -> isLessThan(threshold)
                    else -> isLessThanOrEqual(threshold)
                }
            }
        }
    }

    /**
     * Finds the statistic from its name, such as `mean` or `percentile(99.9)`.
     */
    private fun statistic(specification: S, node: DescriptorNode, context: BindingContext): MeterExpectationSpecification<T> {
        val name = context.value<String>(node)
        statistics[name]?.let { return it(specification) }
        val value = PERCENTILE.matchEntire(name)?.groupValues?.get(1)?.toDouble()
        if (value == null || percentile == null) {
            throw node.error("The statistic '$name' is unknown, expected: ${names.joinToString()}")
        }
        return percentile.invoke(specification, percentileOf(value, node))
    }

    /**
     * Verifies the percentile, to report the error at the location of the node rather than when the meter is evaluated.
     */
    private fun percentileOf(value: Double, node: DescriptorNode): Double = value.also {
        if (it <= 0 || it > MAX_PERCENTILE) throw node.error("The percentile should be greater than 0 and at most 100")
    }

    /**
     * Reads the bounds of `isBetween` and `isNotBetween`, written as a list of two values: `[ lower, upper ]`.
     */
    private fun range(node: DescriptorNode, context: BindingContext): Pair<T, T> {
        val bounds = node.asList().items.map { context.value(it, type.javaObjectType) }
        if (bounds.size != 2) throw node.error("Two values are expected: the lower and the upper bounds")
        val (lower, upper) = bounds
        if (lower > upper) throw node.error("The lower bound should not be greater than the upper one")
        return lower to upper
    }

    private companion object {
        const val PERCENTILES = "percentiles"
        const val SHOULD_SATISFY = "shouldSatisfy"
        const val STATISTIC = "statistic"
        const val IS_EQUAL = "isEqual"
        const val IS_GREATER_THAN = "isGreaterThan"
        const val IS_GREATER_THAN_OR_EQUAL = "isGreaterThanOrEqual"
        const val IS_LESS_THAN = "isLessThan"
        const val IS_LESS_THAN_OR_EQUAL = "isLessThanOrEqual"
        const val IS_BETWEEN = "isBetween"
        const val IS_NOT_BETWEEN = "isNotBetween"
        const val MAX_PERCENTILE = 100.0

        val PERCENTILE = Regex("""percentile\(\s*(\d+(?:\.\d+)?)\s*\)""")

        val THRESHOLDS = mapOf(
            IS_EQUAL to "Expected value",
            IS_GREATER_THAN to "Exclusive minimum",
            IS_GREATER_THAN_OR_EQUAL to "Inclusive minimum",
            IS_LESS_THAN to "Exclusive maximum",
            IS_LESS_THAN_OR_EQUAL to "Inclusive maximum"
        )

        val RANGES = mapOf(
            IS_BETWEEN to "Lower and upper bounds of the expected values",
            IS_NOT_BETWEEN to "Lower and upper bounds of the refused values"
        )
    }
}
