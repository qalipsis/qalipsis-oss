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

package io.qalipsis.api.scenario.descriptor

import io.qalipsis.api.scenario.descriptor.expression.EvaluationScope
import io.qalipsis.api.scenario.descriptor.expression.Expression
import io.qalipsis.api.steps.StepMonitoringConfiguration
import io.qalipsis.api.steps.StepSpecification

/**
 * Tools to convert the nodes of a declarative scenario. All the errors are [DescriptorException]s.
 */
interface BindingContext {

    /**
     * Converts a node into a value, which has to be known when the scenario is loaded. The strings can contain
     * placeholders, as long as they do not refer to runtime data: literals, configuration properties, secrets and
     * environment variables are accepted, neither the variables such as `input` nor the random values are.
     */
    fun <T : Any> value(node: DescriptorNode, type: Class<T>): T

    /**
     * Compiles a raw expression.
     *
     * @param variables names of the variables that the expression can use
     */
    fun expression(node: DescriptorNode, variables: Set<String> = INPUT_ONLY): Expression<Any?>

    /**
     * Compiles a value or a tree of values, whose strings may contain placeholders.
     *
     * @param variables names of the variables that the placeholders can use
     */
    fun template(node: DescriptorNode, variables: Set<String> = INPUT_ONLY): Expression<Any?>

    /**
     * Finds an object by its alias.
     */
    fun <T : Any> alias(category: AliasCategory<T>, node: DescriptorNode): T

    /**
     * Sets the properties of an introspected object having the same names as the fields of the node.
     */
    fun bindBean(bean: Any, node: ObjectNode)

    /**
     * Applies the option `monitoring`.
     */
    fun bindMonitoring(configuration: StepMonitoringConfiguration, node: DescriptorNode)

    /**
     * Creates a chain of steps after the anchor, and returns the last one.
     */
    fun bindSteps(anchor: StepAnchor, node: DescriptorNode): StepSpecification<*, *, *>

    companion object {

        private val INPUT_ONLY = setOf(EvaluationScope.INPUT)
    }
}

/**
 * Converts a node into a value, see [BindingContext.value].
 */
inline fun <reified T : Any> BindingContext.value(node: DescriptorNode): T = value(node, T::class.javaObjectType)

/**
 * Converts a field into a value, or returns `null` when the field is absent.
 */
inline fun <reified T : Any> BindingContext.value(node: ObjectNode, name: String): T? = node[name]?.let { value<T>(it) }
