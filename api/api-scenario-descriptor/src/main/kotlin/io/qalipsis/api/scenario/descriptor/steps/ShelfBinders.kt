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
import io.qalipsis.api.scenario.descriptor.DescriptorNode
import io.qalipsis.api.scenario.descriptor.ObjectNode
import io.qalipsis.api.scenario.descriptor.expression.EvaluationScope
import io.qalipsis.api.scenario.descriptor.properties
import io.qalipsis.api.scenario.descriptor.value
import io.qalipsis.api.steps.StepSpecification
import io.qalipsis.api.steps.shelve
import io.qalipsis.api.steps.unshelve
import io.qalipsis.api.steps.unshelveAndDelete

/**
 * Saves values, to read them later in the scenario of the same minion:
 *
 * ```yaml
 * - shelve: order                                            # the input
 * - shelve: { key: orderId, value: input.id }                # a value
 * - shelve: { values: { orderId: "{{ input.id }}", step: 1 } } # several values
 * ```
 *
 * The key is not called `name` as in Kotlin, because `name` is the one of the step.
 */
@PluginComponent
internal class ShelveBinder : NextStepBinder("shelve") {

    override val properties = properties {
        value(KEY, String::class, "Key of the single value to save", shorthand = true)
        expression(VALUE, "Expression returning the value to save with the key, using `input`, defaults to the input")
        map(VALUES, "Values to save by key, whose placeholders can use `input`")
    }

    override fun bind(previous: AnyStep, node: ObjectNode, context: BindingContext): StepSpecification<*, *, *> {
        if (node.exactlyOneOf(KEY, VALUES) == VALUES) {
            if (VALUE in node.fields) throw node.incompatible(VALUES, VALUE)
            return shelveAll(previous, node.required(VALUES).asObject(), context)
        }
        val key = context.key(node.required(KEY))
        val value = node[VALUE]?.let { context.expression(it, INPUT_ONLY) } ?: return previous.shelve(key)
        return previous.shelve(key) { input -> value.evaluate(EvaluationScope(input)) }
    }

    /**
     * Shelves several values at once, each field of the node being a key with the template of its value.
     */
    private fun shelveAll(previous: AnyStep, node: ObjectNode, context: BindingContext): StepSpecification<*, *, *> {
        if (node.fields.isEmpty()) throw node.error("At least one value is expected")
        val values = node.fields.mapValues { (_, value) -> context.template(value, INPUT_ONLY) }
        return previous.shelve { input ->
            val scope = EvaluationScope(input)
            values.mapValues { (_, value) -> value.evaluate(scope) }
        }
    }

    private companion object {
        const val VALUE = "value"
        const val VALUES = "values"
    }
}

/**
 * Reads the values saved by `shelve`. The output is a pair: `first` is the input, and `second` the saved value, or a map
 * of the values by key when several keys are set:
 *
 * ```yaml
 * - unshelve: order                          # the value is deleted, unless `delete: false` is set
 * - unshelve: { keys: [ orderId, step ] }    # the values are kept, unless `delete: true` is set
 * ```
 */
@PluginComponent
internal class UnshelveBinder : NextStepBinder("unshelve") {

    override val properties = properties {
        value(KEY, String::class, "Key of the single value to read", shorthand = true)
        values(KEYS, String::class, "Keys of the values to read")
        value(DELETE, Boolean::class, "Deletes the values once read, defaults to true with `$KEY` and to false with `$KEYS`")
    }

    override fun bind(previous: AnyStep, node: ObjectNode, context: BindingContext): StepSpecification<*, *, *> {
        val delete = context.value<Boolean>(node, DELETE)
        if (node.exactlyOneOf(KEY, KEYS) == KEY) {
            return previous.unshelve<Any?, Any?>(context.key(node.required(KEY)), delete ?: true)
        }
        val keys = node.required(KEYS).asList()
        if (keys.items.isEmpty()) throw keys.error("At least one key is expected")
        val names = keys.items.map(context::key).toTypedArray()
        return if (delete == true) previous.unshelveAndDelete(*names) else previous.unshelve(*names)
    }

    private companion object {
        const val KEYS = "keys"
        const val DELETE = "delete"
    }
}

private const val KEY = "key"

/**
 * Reads the key of a shelved value, which has to be known when the scenario is loaded.
 */
private fun BindingContext.key(node: DescriptorNode): String =
    value<String>(node).also { if (it.isBlank()) throw node.error("The key should not be blank") }
