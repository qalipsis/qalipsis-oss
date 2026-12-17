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
import io.qalipsis.api.context.CorrelationRecord
import io.qalipsis.api.scenario.ScenarioSpecification
import io.qalipsis.api.scenario.descriptor.BindingContext
import io.qalipsis.api.scenario.descriptor.DescriptorNode
import io.qalipsis.api.scenario.descriptor.ObjectNode
import io.qalipsis.api.scenario.descriptor.PropertiesDeclaration
import io.qalipsis.api.scenario.descriptor.ScalarNode
import io.qalipsis.api.scenario.descriptor.StepAnchor
import io.qalipsis.api.scenario.descriptor.expression.EvaluationScope
import io.qalipsis.api.scenario.descriptor.positiveDuration
import io.qalipsis.api.scenario.descriptor.properties
import io.qalipsis.api.steps.StepSpecification
import io.qalipsis.api.steps.ZipLastStepSpecification
import io.qalipsis.api.steps.ZipStepSpecification
import io.qalipsis.api.steps.innerJoin
import io.qalipsis.api.steps.zip
import io.qalipsis.api.steps.zipLast
import java.time.Duration

private const val ON = "on"

/**
 * Associates the records of two steps having the same key. The output is a pair: `first` is the input, and `second` the
 * record of the other step:
 *
 * ```yaml
 * - innerJoin:
 *     using: record.value.orderId     # key of the input
 *     on: consumed-orders             # name of the other step, or { steps: [ ... ] }
 *     having: record.value.id         # key of the records of the other step
 *     cacheTimeout: 30s
 * ```
 */
@PluginComponent
internal class InnerJoinBinder : NextStepBinder("innerJoin") {

    override val properties = properties {
        expression(USING, "Expression returning the key of the input, using `record.value` and `record.minionId`", required = true)
        stepSource(ON, "Other step providing records", required = true)
        expression(
            HAVING, "Expression returning the key of the records of the other step, using `record.value` and `record.minionId`",
            required = true
        )
        value(CACHE_TIMEOUT, Duration::class, "Duration to keep a record waiting for the other one, defaults to no limit")
    }

    override fun bind(previous: AnyStep, node: ObjectNode, context: BindingContext): StepSpecification<*, *, *> {
        val primaryKey = key(node.required(USING), context)
        val secondaryKey = key(node.required(HAVING), context)
        val cacheTimeout = context.positiveDuration(node, CACHE_TIMEOUT)
        val join = previous.innerJoin().using(primaryKey)
        val on = node.required(ON)
        val source = if (on is ScalarNode) join.on<Any?>(context.stepReference(on)) else join.on(chain(on, context))
        return source.having(secondaryKey).apply { cacheTimeout?.let { this.cacheTimeout = it } }
    }

    /**
     * Compiles the expression extracting the key of correlation, which only knows the variable `record`.
     */
    private fun key(node: DescriptorNode, context: BindingContext): (CorrelationRecord<out Any?>) -> Any? {
        val key = context.expression(node, setOf(EvaluationScope.RECORD))
        return { record -> key.evaluate(EvaluationScope(null, mapOf(EvaluationScope.RECORD to record))) }
    }

    private companion object {
        const val USING = "using"
        const val HAVING = "having"
        const val CACHE_TIMEOUT = "cacheTimeout"
    }
}

/**
 * Associates each input with the next record of another step. The output is a pair: `first` is the input, and `second` the
 * record of the other step. `zip: { on: { steps: [ ... ] } }` or `zip: { on: my-step }`.
 */
@PluginComponent
internal class ZipBinder : NextStepBinder("zip") {

    override val properties = ZIP_PROPERTIES

    override fun bind(previous: AnyStep, node: ObjectNode, context: BindingContext): StepSpecification<*, *, *> {
        val on = node.required(ON)
        return if (on is ScalarNode) {
            // The function of the DSL requires a step which is already created, while it can be declared later.
            ZipStepSpecification<Any?, Any?>(context.stepReference(on)).also(previous::add)
        } else {
            previous.zip(chain(on, context))
        }
    }
}

/**
 * Associates each input with the latest record of another step, with the same options and output as [ZipBinder].
 */
@PluginComponent
internal class ZipLastBinder : NextStepBinder("zipLast") {

    override val properties = ZIP_PROPERTIES

    override fun bind(previous: AnyStep, node: ObjectNode, context: BindingContext): StepSpecification<*, *, *> {
        val on = node.required(ON)
        return if (on is ScalarNode) {
            // The function of the DSL requires a step which is already created, while it can be declared later.
            ZipLastStepSpecification<Any?, Any?>(context.stepReference(on)).also(previous::add)
        } else {
            previous.zipLast(chain(on, context))
        }
    }
}

private val ZIP_PROPERTIES = properties { stepSource(ON, "Other step providing records", required = true) }

/**
 * Creates the chain written in `{ steps: [ ... ] }` as a new root of the scenario.
 */
private fun chain(node: DescriptorNode, context: BindingContext): (ScenarioSpecification) -> AnyStep = { scenario ->
    context.bindSteps(StepAnchor.Root(scenario), node.asObject().required(PropertiesDeclaration.SOURCE_STEPS)).asAny()
}
