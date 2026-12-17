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

package io.qalipsis.core.scenario.descriptor.binding

import io.qalipsis.api.scenario.descriptor.BindingContext
import io.qalipsis.api.scenario.descriptor.CommonStepProperties
import io.qalipsis.api.scenario.descriptor.DescriptorNode
import io.qalipsis.api.scenario.descriptor.ObjectNode
import io.qalipsis.api.scenario.descriptor.positiveDuration
import io.qalipsis.api.scenario.descriptor.value
import io.qalipsis.api.steps.BroadcastSpecification
import io.qalipsis.api.steps.ConfigurableStepSpecification
import io.qalipsis.api.steps.LoopableSpecification
import io.qalipsis.api.steps.NoSingletonSpecification
import io.qalipsis.api.steps.SingletonType
import io.qalipsis.api.steps.StepSpecification
import io.qalipsis.api.steps.UnicastSpecification
import java.time.Duration

/**
 * Applies the [CommonStepProperties] to a step.
 */
internal object CommonOptionsBinding {

    fun bind(specification: StepSpecification<*, *, *>, node: ObjectNode, context: BindingContext) {
        if (node.fields.isEmpty()) return
        node[CommonStepProperties.SINGLETON]?.let { bindSingleton(specification, it.asObject(), context) }

        @Suppress("UNCHECKED_CAST")
        val configurable = specification as? AnyConfigurableStep ?: throw node.error("The step does not accept any common option")
        configurable.configure {
            this as ConfigurableStepSpecification<*, *, *>
            context.value<String>(node, CommonStepProperties.NAME)?.let { name = it }
            context.positiveDuration(node, CommonStepProperties.TIMEOUT)?.let { timeout(it) }
            node[CommonStepProperties.RETRY]?.let { retry(context.retryPolicy(it)) }
            node[CommonStepProperties.TAGS]?.let { tag(tags(it.asObject(), context)) }
            node[CommonStepProperties.ITERATE]?.let { bindIteration(this, it.asObject(), context) }
            node[CommonStepProperties.REPORT]?.let { report ->
                context.value<Boolean>(report.asObject(), "reportErrors")?.let { report { reportErrors = it } }
            }
        }
    }

    /**
     * Converts the tags written as `{ key: value }` into texts, a value such as `1.10` being kept as written.
     */
    private fun tags(node: ObjectNode, context: BindingContext): Map<String, String> =
        node.fields.mapValues { (_, value) -> context.value<String>(value) }

    /**
     * Repeats the execution of the step for each received record, from the option
     * `iterate: { times: 3, period: PT1S, stopOnError: true }`; `period` defaults to no pause and `stopOnError` to `false`.
     */
    private fun bindIteration(step: ConfigurableStepSpecification<*, *, *>, node: ObjectNode, context: BindingContext) {
        step.iterate(
            iterations = context.value(node.required("times")),
            period = context.value<Duration>(node, "period") ?: Duration.ZERO,
            stopOnError = context.value<Boolean>(node, "stopOnError") ?: false
        )
    }

    /**
     * Makes a singleton step (a step executed once for all the minions, such as a poll of a database)
     * distribute its records, from the option `singleton: { type: UNICAST, bufferSize: 100, idleTimeout: PT10S }`.
     *
     * The type is only accepted when the specification supports it: `UNICAST` and `BROADCAST` are the only ones
     * with a buffer, unlimited when `bufferSize` is absent.
     */
    private fun bindSingleton(specification: StepSpecification<*, *, *>, node: ObjectNode, context: BindingContext) {
        val typeNode: DescriptorNode = node.required("type")
        val type = context.value<SingletonType>(typeNode)
        val bufferSize = context.value<Int>(node, "bufferSize")
        val idleTimeout = context.value<Duration>(node, "idleTimeout") ?: Duration.ZERO
        if (bufferSize != null && type !in BUFFERED_TYPES) {
            throw node.required("bufferSize").error("The type $type does not use any buffer")
        }
        when {
            type == SingletonType.UNICAST && specification is UnicastSpecification ->
                specification.unicast(bufferSize ?: UNLIMITED, idleTimeout)

            type == SingletonType.BROADCAST && specification is BroadcastSpecification ->
                specification.broadcast(bufferSize ?: UNLIMITED, idleTimeout)

            type == SingletonType.LOOP && specification is LoopableSpecification -> specification.loop(idleTimeout)
            type == SingletonType.SEQUENTIAL && specification is NoSingletonSpecification -> specification.sequential()
            else -> throw typeNode.error("The step does not support the singleton type $type")
        }
    }

    private const val UNLIMITED = -1

    private val BUFFERED_TYPES = setOf(SingletonType.UNICAST, SingletonType.BROADCAST)
}

private typealias AnyConfigurableStep = ConfigurableStepSpecification<Any?, Any?, *>
