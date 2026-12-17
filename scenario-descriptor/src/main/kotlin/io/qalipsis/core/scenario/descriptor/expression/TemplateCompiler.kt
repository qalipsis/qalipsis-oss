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

package io.qalipsis.core.scenario.descriptor.expression

import io.qalipsis.api.scenario.descriptor.configuration.ScenarioConfiguration
import io.qalipsis.api.scenario.descriptor.expression.EvaluationScope
import io.qalipsis.api.scenario.descriptor.expression.Expression
import io.qalipsis.api.scenario.descriptor.expression.ExpressionCompilationException
import io.qalipsis.api.scenario.descriptor.expression.ExpressionEngine

/**
 * Compiles the texts of a declarative scenario containing `{{ ... }}` placeholders, each placeholder holding an
 * expression of the [engine]. The texts without placeholder are not expressions and are used as they are.
 *
 * Use cases and results, with an input `{ id: 42, sku: "SKU-1", comment: null }`:
 *
 * | Template                                     | Result                      |
 * |----------------------------------------------|-----------------------------|
 * | `/orders/{{ input.id }}`                     | `"/orders/42"`              |
 * | `/orders/{{ input.id }}?sku={{ lowercase(input.sku) }}` | `"/orders/42?sku=sku-1"` |
 * | `{{ input.id }}`                             | `42L`, a number, not a text |
 * | `{{ input.comment }}`                        | `null`                      |
 * | `Bearer {{ input.comment }}`                 | `"Bearer null"`             |
 * | `Bearer {{ default(input.comment, "") }}`    | `"Bearer "`                 |
 *
 * A template made of a single placeholder keeps the type of its value, so that `timeout: "{{ input.delay }}"`
 * can configure a number or a duration. As soon as the placeholder is mixed with text, the result is a [String].
 *
 * The placeholders are not nested, and `{{` always opens a placeholder: to write double braces in the text,
 * use a placeholder returning them, `{{ '{{' }}`.
 *
 * When all the placeholders are constant, for example `{{ config("target.url") }}/orders`, the text is built only once.
 */
class TemplateCompiler(
    private val engine: ExpressionEngine,
    private val configuration: ScenarioConfiguration = ScenarioConfiguration.EMPTY
) {

    /**
     * Compiles the template once, for evaluations with different [EvaluationScope]s.
     *
     * @param variables names of the variables the placeholders can use, see [ExpressionEngine.compile]
     * @throws ExpressionCompilationException when a placeholder is not closed or contains an invalid expression;
     * for a placeholder not closed, the column is the one of its `{{` in the template
     */
    fun compile(template: String, variables: Set<String> = setOf(EvaluationScope.INPUT)): Expression<Any?> {
        val parts = split(template, variables)
        return when {
            parts.isEmpty() -> ConstantExpression("")
            // A single placeholder without text around keeps the type of its value: `{{ input.id }}` returns a number.
            parts.size == 1 -> parts.single()
            // The parts are concatenated, a null value being written as `null`.
            else -> compose(parts) { scope -> buildString { parts.forEach { append(it.evaluate(scope)) } } }
        }
    }

    /**
     * Cuts the template into its successive parts, in their order: a constant [Expression] for each text between
     * the placeholders, and the compiled expression of each placeholder, without its braces and surrounding spaces.
     *
     * For example, `/orders/{{ input.id }}?sku={{ lowercase(input.sku) }}` gives four parts:
     * `"/orders/"`, `input.id`, `"?sku="` and `lowercase(input.sku)`.
     *
     * A placeholder ends at the first `}}` after its `{{`: an expression containing `}}`, such as the nested map
     * `{'a': {'b': 1}}`, has to be written with a space between the braces: `{'a': {'b': 1} }`.
     */
    private fun split(template: String, variables: Set<String>): List<Expression<Any?>> {
        val parts = mutableListOf<Expression<Any?>>()
        var position = 0
        while (position < template.length) {
            // Start of the next placeholder, or end of the template when there is none.
            val start = template.indexOf(OPENING, position).takeIf { it >= 0 } ?: template.length
            if (start > position) {
                parts += ConstantExpression(template.substring(position, start))
            }
            position = start
            if (start < template.length) {
                val end = template.indexOf(CLOSING, start)
                if (end < 0) {
                    throw ExpressionCompilationException("The placeholder is not closed", 1, start + 1)
                }
                parts += engine.compile(template.substring(start + OPENING.length, end).trim(), variables, configuration)
                position = end + CLOSING.length
            }
        }
        return parts
    }

    companion object {

        /**
         * Start of a placeholder.
         */
        private const val OPENING = "{{"

        /**
         * End of a placeholder.
         */
        private const val CLOSING = "}}"

        /**
         * Returns `true` when the text contains at least one placeholder and has to be compiled.
         */
        fun isTemplate(text: String) = OPENING in text
    }
}
