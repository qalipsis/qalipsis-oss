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

import io.qalipsis.api.scenario.descriptor.BindingContext
import io.qalipsis.api.scenario.descriptor.DescriptorNode
import io.qalipsis.api.scenario.descriptor.expression.EvaluationScope
import io.qalipsis.api.scenario.descriptor.expression.Expression
import io.qalipsis.api.scenario.descriptor.properties

/**
 * Condition that the input of a step should satisfy, with the [message] of the error when it does not.
 */
internal class Rule(private val condition: Expression<Boolean>, private val message: Expression<Any?>) {

    /**
     * Returns the message of the error, or `null` when the input satisfies the condition.
     */
    fun violation(input: Any?): String? = EvaluationScope(input).let { scope ->
        if (condition.evaluate(scope)) null else message.evaluate(scope).toString()
    }

    companion object {

        private const val EXPRESSION = "expression"

        private const val MESSAGE = "message"

        /**
         * Properties of a rule, which can be written as `input.price > 0`
         * or `{ expression: input.price > 0, message: "The price is {{ input.price }}" }`.
         */
        val PROPERTIES = properties {
            expression(EXPRESSION, "Condition to satisfy, using `input`", required = true, shorthand = true)
            template(MESSAGE, "Message of the error, whose placeholders can use `input`, defaults to the condition", display = true)
        }

        /**
         * Creates the rules of a list, each one being in short form or not.
         */
        fun listOf(node: DescriptorNode, context: BindingContext): List<Rule> {
            val rules = PROPERTIES.itemsOf(node).map { rule ->
                val condition = rule.required(EXPRESSION)
                val defaultMessage = "The condition `${condition.asScalar().text}` is not satisfied"
                Rule(
                    context.condition(condition),
                    rule[MESSAGE]?.let { context.template(it, INPUT_ONLY) } ?: expressionOf { defaultMessage }
                )
            }
            return rules.ifEmpty { throw node.error("At least one condition is expected") }
        }
    }
}
