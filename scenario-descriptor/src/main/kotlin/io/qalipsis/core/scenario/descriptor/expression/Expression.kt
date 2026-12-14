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

/**
 * Compiled expression, evaluated for each minion. Instances are thread-safe.
 */
fun interface Expression<T> {

    fun evaluate(scope: EvaluationScope): T
}

/**
 * Values visible to the expressions.
 */
class EvaluationScope(
    val input: Any?,
    private val variables: Map<String, Any?> = emptyMap()
) {

    operator fun get(name: String): Any? = if (name == INPUT) input else variables[name]

    operator fun contains(name: String): Boolean = name == INPUT || name in variables

    companion object {
        const val INPUT = "input"
    }
}

/**
 * Compiles the expressions of one language.
 */
interface ExpressionEngine {

    /**
     * Name of the language, as set in the key `expressionLanguage` of the documents.
     */
    val language: String

    /**
     * Compiles a raw expression.
     *
     * @param variables names of the variables the expression can use, in addition to the input
     * @throws ExpressionCompilationException when the expression is not valid
     */
    fun compile(source: String, variables: Set<String> = emptySet()): Expression<Any?>
}

/**
 * Error in the source of an expression, [line] and [column] are relative to the expression and start at 1.
 */
class ExpressionCompilationException(message: String, val line: Int, val column: Int) : RuntimeException(message)

/**
 * Error when evaluating a valid expression.
 */
class ExpressionEvaluationException(message: String, cause: Throwable) : RuntimeException(message, cause)
