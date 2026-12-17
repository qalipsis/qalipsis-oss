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

import io.qalipsis.api.scenario.descriptor.expression.EvaluationScope
import io.qalipsis.api.scenario.descriptor.expression.Expression

/**
 * Expression whose value is known when the scenario is loaded.
 */
internal class ConstantExpression(private val value: Any?, override val isSecret: Boolean = false) : Expression<Any?> {

    override val isConstant = true

    override fun evaluate(scope: EvaluationScope): Any? = value
}

/**
 * Creates an expression from the values of other ones. It is evaluated only once when all of them are constant,
 * and is secret as soon as one of them is.
 */
internal fun compose(parts: Collection<Expression<*>>, evaluation: (EvaluationScope) -> Any?): Expression<Any?> {
    val isSecret = parts.any { it.isSecret }
    return if (parts.all { it.isConstant }) {
        ConstantExpression(evaluation(EvaluationScope(null)), isSecret)
    } else {
        ComposedExpression(isSecret, evaluation)
    }
}

private class ComposedExpression(
    override val isSecret: Boolean, private val evaluation: (EvaluationScope) -> Any?
) : Expression<Any?> {

    override fun evaluate(scope: EvaluationScope): Any? = evaluation(scope)
}
