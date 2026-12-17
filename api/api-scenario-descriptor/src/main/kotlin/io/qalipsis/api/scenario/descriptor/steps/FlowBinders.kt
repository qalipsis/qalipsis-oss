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
import io.qalipsis.api.scenario.descriptor.BindingContext
import io.qalipsis.api.scenario.descriptor.DescriptorNode
import io.qalipsis.api.scenario.descriptor.ListNode
import io.qalipsis.api.scenario.descriptor.ObjectNode
import io.qalipsis.api.scenario.descriptor.Placement
import io.qalipsis.api.scenario.descriptor.PropertiesDeclaration
import io.qalipsis.api.scenario.descriptor.StepAnchor
import io.qalipsis.api.scenario.descriptor.StepBinder
import io.qalipsis.api.scenario.descriptor.expression.EvaluationScope
import io.qalipsis.api.scenario.descriptor.expression.Expression
import io.qalipsis.api.scenario.descriptor.properties
import io.qalipsis.api.scenario.descriptor.value
import io.qalipsis.api.steps.StepSpecification
import io.qalipsis.api.steps.blackHole
import io.qalipsis.api.steps.execute
import io.qalipsis.api.steps.pipe
import io.qalipsis.api.steps.returns
import io.qalipsis.api.steps.singletonPipe
import kotlinx.coroutines.flow.toList

/**
 * Starts a chain with a value, computed for each minion:
 *
 * ```yaml
 * - returns: hash(context.minionId) % 1000            # expression
 * - returns: { value: "Minion {{ context.minionId }}" } # value or tree of values
 * ```
 */
@PluginComponent
internal class ReturnsBinder : StepBinder {

    override val type = "returns"

    override val placement = Placement.ROOT

    override val properties = properties {
        expression(EXPRESSION, "Expression returning the value, using `context`", shorthand = true)
        template(VALUE, "Value to return, whose placeholders can use `context`")
    }

    override fun bind(anchor: StepAnchor, node: ObjectNode, context: BindingContext): StepSpecification<*, *, *> {
        val property = node.exactlyOneOf(EXPRESSION, VALUE)
        val content = node.required(property)
        val value = if (property == EXPRESSION) context.expression(content, CONTEXT_ONLY) else context.template(content, CONTEXT_ONLY)
        return (anchor as StepAnchor.Root).scenario.returns<Any?> { value.evaluate(it.scope(null)) }
    }

    private companion object {
        const val EXPRESSION = "expression"
        const val VALUE = "value"
    }
}

/**
 * Sends any number of values for each execution:
 *
 * ```yaml
 * - execute: [ input.first, input.last ]                                  # two values
 * - execute: { forEach: input.items }                                     # each item
 * - execute: { forEach: input.items, as: product, send: product.price }   # a value for each item
 * ```
 */
@PluginComponent
internal class ExecuteBinder : StepBinder {

    override val type = "execute"

    override val placement = Placement.BOTH

    override val properties = properties {
        expressions(SEND, "Expressions returning the values to send, using `context` and, after another step, `input`", shorthand = true)
        expression(FOR_EACH, "Expression returning a list: the values are sent for each item, which is itself sent by default")
        value(AS, String::class, "Name of the variable containing the item of `forEach`, defaults to `$DEFAULT_ITEM`")
    }

    override fun bind(anchor: StepAnchor, node: ObjectNode, context: BindingContext): StepSpecification<*, *, *> = when (anchor) {
        is StepAnchor.Root -> {
            val values = outputs(node, context, CONTEXT_ONLY)
            anchor.scenario.execute<Any?> { it.sendAll(values(it.scope(null), it)) }
        }

        is StepAnchor.Next -> {
            val values = outputs(node, context, INPUT_AND_CONTEXT)
            anchor.previous.asAny().execute<Any?, Any?> {
                val input = it.receive()
                it.sendAll(values(it.scope(input), it))
            }
        }
    }

    /**
     * Returns the function computing all the values to send.
     */
    private fun outputs(
        node: ObjectNode, context: BindingContext, variables: Set<String>
    ): suspend (EvaluationScope, StepContext<*, *>) -> List<Any?> {
        val forEach = node[FOR_EACH]
        if (forEach == null) {
            node[AS]?.let { throw node.errorOn(AS, "The property '$AS' is only used with '$FOR_EACH'") }
            val values = expressions(node.required(SEND), context, variables)
            return { scope, _ -> values.map { it.evaluate(scope) } }
        }
        val item = itemName(node, context)
        val items = context.values(forEach, variables)
        val values = node[SEND]?.let { expressions(it, context, variables + item) } ?: listOf(expressionOf { it[item] })
        return { scope, stepContext ->
            items.evaluate(scope).toList().flatMap { value ->
                val itemScope = stepContext.scope(scope.input, mapOf(item to value))
                values.map { it.evaluate(itemScope) }
            }
        }
    }

    /**
     * Compiles a list of expressions, or a single one when the node is not a list.
     */
    private fun expressions(node: DescriptorNode, context: BindingContext, variables: Set<String>): List<Expression<Any?>> {
        val nodes = (node as? ListNode)?.items ?: listOf(node)
        if (nodes.isEmpty()) throw node.error("At least one expression is expected")
        return nodes.map { context.expression(it, variables) }
    }

    /**
     * Returns the name of the variable for the items, which should be usable in the expressions without hiding another one.
     */
    private fun itemName(node: ObjectNode, context: BindingContext): String {
        val name = context.value<String>(node, AS) ?: return DEFAULT_ITEM
        if (!IDENTIFIER.matches(name) || name in INPUT_AND_CONTEXT) {
            throw node.required(AS).error("The name of variable '$name' is not valid")
        }
        return name
    }

    private companion object {
        const val SEND = "send"
        const val FOR_EACH = "forEach"
        const val AS = "as"
        const val DEFAULT_ITEM = "item"
        val IDENTIFIER = Regex("[a-zA-Z_][a-zA-Z0-9_]*")
    }
}

/**
 * Sends all the values, only the last one being the tail when the context is the last one of the minion. Otherwise, the
 * next steps would complete after the first value.
 */
private suspend fun <O> StepContext<*, O>.sendAll(values: List<O>) {
    val wasTail = isTail
    values.forEachIndexed { index, value ->
        isTail = wasTail && index == values.lastIndex
        send(value)
    }
}

/**
 * Forwards its input: `pipe:`.
 */
@PluginComponent
internal class PipeBinder : StepBinder {

    override val type = "pipe"

    override val placement = Placement.BOTH

    override val properties = PropertiesDeclaration.NONE

    override fun bind(anchor: StepAnchor, node: ObjectNode, context: BindingContext): StepSpecification<*, *, *> = when (anchor) {
        is StepAnchor.Root -> anchor.scenario.pipe<Any?>()
        is StepAnchor.Next -> anchor.previous.asAny().pipe()
    }
}

/**
 * Forwards its input as a singleton, only after another singleton that is not under load: `singletonPipe:`.
 */
@PluginComponent
internal class SingletonPipeBinder : NextStepBinder("singletonPipe") {

    override val properties = PropertiesDeclaration.NONE

    override fun bind(previous: AnyStep, node: ObjectNode, context: BindingContext) = previous.singletonPipe()
}

/**
 * Consumes its input without any output: `blackHole:`.
 */
@PluginComponent
internal class BlackHoleBinder : NextStepBinder("blackHole") {

    override val properties = PropertiesDeclaration.NONE

    override fun bind(previous: AnyStep, node: ObjectNode, context: BindingContext) = previous.blackHole()
}
