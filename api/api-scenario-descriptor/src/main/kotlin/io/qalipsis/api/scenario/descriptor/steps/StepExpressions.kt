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

import io.qalipsis.api.context.StepContext
import io.qalipsis.api.scenario.descriptor.BindingContext
import io.qalipsis.api.scenario.descriptor.DescriptorException
import io.qalipsis.api.scenario.descriptor.DescriptorNode
import io.qalipsis.api.scenario.descriptor.ObjectNode
import io.qalipsis.api.scenario.descriptor.expression.EvaluationScope
import io.qalipsis.api.scenario.descriptor.expression.Expression
import io.qalipsis.api.scenario.descriptor.expression.ExpressionEvaluationException
import io.qalipsis.api.scenario.descriptor.expression.StepContextView
import io.qalipsis.api.scenario.descriptor.value
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.asFlow
import java.math.BigDecimal
import java.time.Duration

internal val INPUT_ONLY = setOf(EvaluationScope.INPUT)

internal val CONTEXT_ONLY = setOf(EvaluationScope.CONTEXT)

internal val INPUT_AND_CONTEXT = setOf(EvaluationScope.INPUT, EvaluationScope.CONTEXT)

/**
 * Creates the values of the variables `input` and `context`.
 */
internal fun StepContext<*, *>.scope(input: Any?, others: Map<String, Any?> = emptyMap()) =
    EvaluationScope(input, others + (EvaluationScope.CONTEXT to StepContextView(this)))

/**
 * Creates an expression from a function.
 *
 * The constructor `Expression { ... }` must not be used in this module: when the lambda is compiled together with the
 * interface, Kotlin 1.9 gives invalid names to the getters of its default properties, and the class cannot be loaded
 * (`ClassFormatError: Illegal method name "<get-isConstant>"`). An incremental build hides the problem.
 */
internal fun <T> expressionOf(evaluation: (EvaluationScope) -> T): Expression<T> = object : Expression<T> {
    override fun evaluate(scope: EvaluationScope) = evaluation(scope)
}

/**
 * Compiles an expression returning a condition.
 */
internal fun BindingContext.condition(node: DescriptorNode, variables: Set<String> = INPUT_ONLY): Expression<Boolean> =
    typedExpression(node, variables, "a boolean") { it as? Boolean }

/**
 * Compiles an expression returning a number.
 */
internal fun BindingContext.number(node: DescriptorNode, variables: Set<String> = INPUT_ONLY): Expression<Double> =
    typedExpression(node, variables, "a number") { (it as? Number)?.toDouble() }

/**
 * Compiles an expression returning a duration, a number being a count of milliseconds.
 */
internal fun BindingContext.duration(node: DescriptorNode, variables: Set<String> = INPUT_ONLY): Expression<Duration> =
    typedExpression(node, variables, "a duration or a number of milliseconds") {
        when (it) {
            is Duration -> it
            is Double, is Float -> Duration.ofNanos(((it as Number).toDouble() * NANOS_PER_MILLISECOND).toLong())
            is Number -> Duration.ofMillis(it.toLong())
            else -> null
        }
    }

/**
 * Compiles an expression returning several values: a list or any other collection, or a map whose entries become pairs.
 */
internal fun BindingContext.values(node: DescriptorNode, variables: Set<String> = INPUT_ONLY): Expression<Flow<Any?>> =
    typedExpression(node, variables, "a list", ::asFlow)

/**
 * Compiles an expression returning a list: a list or any other collection, or a map whose entries become pairs.
 */
internal fun BindingContext.items(node: DescriptorNode, variables: Set<String> = INPUT_ONLY): Expression<List<Any?>> =
    typedExpression(node, variables, "a list", ::asList)

/**
 * Returns the name of the variable of an item, read from the property [name] or [default], which should be usable in
 * the expressions without hiding one of the [variables].
 */
internal fun BindingContext.itemVariable(node: ObjectNode, name: String, default: String, variables: Set<String>): String {
    val variable = value<String>(node, name) ?: return default
    if (!IDENTIFIER.matches(variable) || variable in variables || variable in INPUT_AND_CONTEXT) {
        throw node.required(name).error("The name of variable '$variable' is not valid")
    }
    return variable
}

private val IDENTIFIER = Regex("[a-zA-Z_][a-zA-Z0-9_]*")

/**
 * Compiles an expression returning a value that can be ordered, or `null`.
 *
 * The numbers are converted into [BigDecimal]s, because the same field can be read as an integer for a record and as
 * a decimal number for the next one, such as `10` then `10.5` in JSON, which are not comparable together.
 */
internal fun BindingContext.comparable(node: DescriptorNode, variables: Set<String> = INPUT_ONLY): Expression<Comparable<Any>?> {
    val expression = typedExpression(node, variables, "a number, a text, a date or a duration") {
        when (it) {
            null -> NULL
            is BigDecimal -> it
            is Number -> it.toString().toBigDecimalOrNull()
            else -> it as? Comparable<*>
        }
    }
    @Suppress("UNCHECKED_CAST")
    return expressionOf { scope -> expression.evaluate(scope).takeUnless { it === NULL } as Comparable<Any>? }
}

/**
 * Compiles an expression, whose result is converted by [convert]. A result that cannot be converted is an error, located
 * in the document when the scenario is loaded if the expression is constant, else thrown at the evaluation.
 *
 * @param expected description of the accepted results, for the error message
 * @param convert returns `null` when the result has not the expected type
 */
private fun <T : Any> BindingContext.typedExpression(
    node: DescriptorNode, variables: Set<String>, expected: String, convert: (Any?) -> T?
): Expression<T> {
    val expression = expression(node, variables)
    val source = node.asScalar().text

    // The value is not part of the message, because it may be huge or sensitive.
    fun message(value: Any?) =
        "The expression `$source` should return $expected, but returned ${value?.let { it::class.simpleName } ?: "null"}"

    if (expression.isConstant) {
        val value = expression.evaluate(EvaluationScope(null))
        val converted = convert(value) ?: throw node.error(message(value))
        return expressionOf { converted }
    }
    return expressionOf { scope ->
        val value = expression.evaluate(scope)
        convert(value) ?: throw ExpressionEvaluationException(message(value))
    }
}

/**
 * Returns the items of a collection, the entries of a map becoming pairs, or `null` when the value is not a collection.
 */
internal fun asFlow(value: Any?): Flow<Any?>? = when (value) {
    is Iterable<*> -> value.asFlow()
    is Array<*> -> value.asFlow()
    is Sequence<*> -> value.asFlow()
    is Map<*, *> -> value.entries.map { it.key to it.value }.asFlow()
    else -> null
}

/**
 * Returns the items of a collection, the entries of a map becoming pairs, or `null` when the value is not a collection.
 */
internal fun asList(value: Any?): List<Any?>? = when (value) {
    is Iterable<*> -> value.toList()
    is Array<*> -> value.toList()
    is Sequence<*> -> value.toList()
    is Map<*, *> -> value.entries.map { it.key to it.value }
    else -> null
}

/**
 * Returns the only property which is set among [names], or fails when there is none or several.
 */
internal fun ObjectNode.exactlyOneOf(vararg names: String): String {
    val present = names.filter { it in fields }
    return when (present.size) {
        0 -> throw error("One of the properties ${names.joinToString()} is expected")
        1 -> present.single()
        else -> throw incompatible(present[0], present[1])
    }
}

/**
 * Creates the error of two properties which cannot be set together, located on the second one.
 */
internal fun ObjectNode.incompatible(first: String, second: String): DescriptorException =
    errorOn(second, "The properties '$first' and '$second' cannot be used together")

/**
 * Represents a `null` result, which is accepted.
 */
private val NULL = Any()

private const val NANOS_PER_MILLISECOND = 1_000_000
