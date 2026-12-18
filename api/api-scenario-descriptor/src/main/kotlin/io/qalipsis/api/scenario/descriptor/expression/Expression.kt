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

package io.qalipsis.api.scenario.descriptor.expression

import io.qalipsis.api.scenario.descriptor.configuration.ScenarioConfiguration

/**
 * Compiled expression of a declarative scenario, evaluated each time a value depends on runtime data.
 *
 * In a declarative scenario, the values that are not known before the campaign starts are written as expressions:
 * they are compiled once, when the scenario is loaded, then evaluated for each minion or each record,
 * with an [EvaluationScope] carrying the data of the moment.
 *
 * Typical use cases:
 * - building a value from the output of the previous step: `input.user.id` to read the identifier of a user;
 * - filtering or verifying: `input.response.status == 200` returns a [Boolean];
 * - computing the load of a campaign: `totalMinions / 10` in the execution profile `define`;
 * - formatting a text in a template: `/orders/{{ input.id }}`, see `TemplateCompiler` in the scenario loader.
 *
 * A step binder receives its expressions already compiled and evaluates them in its step:
 *
 * ```kotlin
 * val url: Expression<Any?> = context.template(node.required("url"))
 * // Later, in the step, for each record:
 * val target = url.evaluate(EvaluationScope(input)).toString()
 * ```
 *
 * Instances are thread-safe and stateless: the same instance is evaluated concurrently by all the minions.
 *
 * @param T type of the result, `Any?` for the expressions written by the users, whose type is only known at runtime
 */
fun interface Expression<T> {

    /**
     * Whether the value does not depend on any runtime data: it was computed when the scenario was loaded,
     * and is the same for each evaluation.
     */
    val isConstant: Boolean get() = false

    /**
     * Whether a secret is used to compute the value, which should then never be displayed.
     */
    val isSecret: Boolean get() = false

    /**
     * Computes the value of the expression with the values of [scope].
     *
     * @throws ExpressionEvaluationException when the expression cannot be evaluated with these values,
     * for example when a field is missing or when the types do not match
     */
    fun evaluate(scope: EvaluationScope): T
}

/**
 * Values visible to an expression when it is evaluated, by the name used in the expression.
 *
 * [input], named `input` in the expressions, is the value received by the step: the output of the previous step,
 * or `null` when there is none. The other variables depend on where the expression is used, they must have been
 * declared when compiling the expression (see [ExpressionEngine.compile]).
 *
 * Examples:
 * - in a step, the expression `input.price * input.quantity` is evaluated with `EvaluationScope(order)`;
 * - in a step consuming records, `input + record.value` is compiled with the variables `input` and `record`, then evaluated
 *   with `EvaluationScope(previous, mapOf("record" to record))`;
 * - in the execution profile `define`, `totalMinions / 10` has no input, and is evaluated with
 *   `EvaluationScope(null, mapOf("pastPeriodMs" to 1000L, "totalMinions" to 100, "speedFactor" to 1.0))`.
 *
 * An engine may read the values lazily: the CEL engine never reads a property of [input] that the expression does
 * not use.
 *
 * @param variables values of the variables other than [INPUT], by name
 */
class EvaluationScope(
    val input: Any?,
    private val variables: Map<String, Any?> = emptyMap()
) {

    /**
     * Returns the value of the variable, [input] for [INPUT], or `null` when it is unknown.
     */
    operator fun get(name: String): Any? = if (name == INPUT) input else variables[name]

    /**
     * Returns `true` when the variable has a value, even `null`. [INPUT] is always present.
     */
    operator fun contains(name: String): Boolean = name == INPUT || name in variables

    /**
     * Returns a scope having the same variables, plus [name] set to [value].
     */
    fun with(name: String, value: Any?) = EvaluationScope(input, variables + (name to value))

    companion object {

        /**
         * Name of the variable referencing the input of the step.
         */
        const val INPUT = "input"

        /**
         * Name of the variable referencing the context of the step, see [StepContextView].
         */
        const val CONTEXT = "context"

        /**
         * Name of the variable referencing the record to correlate, a [io.qalipsis.api.context.CorrelationRecord].
         */
        const val RECORD = "record"
    }
}

/**
 * Compiles the expressions written in one language.
 *
 * A document chooses its language with the key `expressionLanguage`, CEL (`cel`) being the default. The engines are
 * beans of the scenario loader, selected by [language]: adding a language consists in providing another bean.
 *
 * The compilation detects the errors before the campaign starts: syntax, unknown function or undeclared variable.
 *
 * ```kotlin
 * val isSuccessful = engine.compile("input.status >= 200 && input.status < 300")
 * isSuccessful.evaluate(EvaluationScope(response)) // true or false
 *
 * engine.compile("input.a == other")
 * // Fails with ExpressionCompilationException, because 'other' is not declared.
 *
 * engine.compile("input + record.value", setOf("input", "record"))
 * // Valid, both variables are declared.
 * ```
 */
interface ExpressionEngine {

    /**
     * Name of the language, as set in the key `expressionLanguage` of the documents.
     */
    val language: String

    /**
     * Compiles a raw expression, written without the `{{ }}` of the templates.
     *
     * @param source the expression, for example `input.items.size() > 0`
     * The values of the [configuration] are read once, at the compilation. An expression which uses no variable nor
     * random value, such as `1000 * 60` or `config("target.url")`, is evaluated at once and its result is kept:
     * see [Expression.isConstant].
     *
     * @param variables names of the variables the expression can use
     * @param configuration properties, secrets and environment variables the expression can read
     * @throws ExpressionCompilationException when the expression is not valid, uses a configuration property or a secret
     * that does not exist, or is constant and cannot be evaluated
     */
    fun compile(
        source: String,
        variables: Set<String> = setOf(EvaluationScope.INPUT),
        configuration: ScenarioConfiguration = ScenarioConfiguration.EMPTY
    ): Expression<Any?>
}

/**
 * Error in the source of an expression, detected when the scenario is loaded.
 *
 * [line] and [column] are relative to the expression and start at 1: for the expression `input.a == other` compiled
 * without the variable `other`, the error is reported at line 1, column 12.
 * The scenario loader adds the location of the expression in the document to the message.
 */
class ExpressionCompilationException(message: String, val line: Int, val column: Int) : RuntimeException(message)

/**
 * Error when evaluating a valid expression, caused by the values of the [EvaluationScope],
 * for example `input.unknown` when the input has no property `unknown`, or `toInt(input)` when the input is `"abc"`.
 */
class ExpressionEvaluationException(message: String, cause: Throwable? = null) : RuntimeException(message, cause)
