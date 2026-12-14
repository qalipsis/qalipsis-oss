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
 * Compiles the strings containing `{{ ... }}` placeholders. A single placeholder keeps the type of its value.
 */
class TemplateCompiler(private val engine: ExpressionEngine) {

    fun compile(template: String, variables: Set<String> = emptySet()): Expression<Any?> {
        val parts = split(template, variables)
        return when {
            parts.isEmpty() -> Expression { "" }
            parts.size == 1 -> parts.single()
            else -> Expression { scope ->
                buildString { parts.forEach { append(it.evaluate(scope)) } }
            }
        }
    }

    private fun split(template: String, variables: Set<String>): List<Expression<Any?>> {
        val parts = mutableListOf<Expression<Any?>>()
        var position = 0
        while (position < template.length) {
            val start = template.indexOf(OPENING, position).takeIf { it >= 0 } ?: template.length
            if (start > position) {
                val literal = template.substring(position, start)
                parts += Expression { literal }
            }
            position = start
            if (start < template.length) {
                val end = template.indexOf(CLOSING, start)
                if (end < 0) {
                    throw ExpressionCompilationException("The placeholder is not closed", 1, start + 1)
                }
                parts += engine.compile(template.substring(start + OPENING.length, end).trim(), variables)
                position = end + CLOSING.length
            }
        }
        return parts
    }

    private companion object {
        const val OPENING = "{{"
        const val CLOSING = "}}"
    }
}
