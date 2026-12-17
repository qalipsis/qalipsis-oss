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

package io.qalipsis.core.scenario.descriptor.expression.cel

import java.math.BigDecimal
import java.math.RoundingMode
import kotlin.math.pow

/**
 * | Function                         | Example                              | Result                                             |
 * |----------------------------------|--------------------------------------|----------------------------------------------------|
 * | `abs(x)`                         | `abs(-1.5)`                          | `1.5`                                              |
 * | `min(a, b, ...)`, `min(list)`    | `min(3, 1.5, 2)`                     | `1.5`, also for texts, durations and instants      |
 * | `max(a, b, ...)`, `max(list)`    | `max(input.prices)`                  | null for an empty list or when an item is null     |
 * | `round(x)`, `floor(x)`, `ceil(x)`| `round(2.5)`, `floor(2.5)`           | `3`, `2`: integers, the half being rounded up      |
 * | `round(x, digits)`               | `round(2.345, 2)`                    | `2.35`                                             |
 * | `pow(x, y)`                      | `pow(2, 10)`                         | `1024.0`, always a double                          |
 */
internal val mathFunctions: List<LibraryFunction> = listOf(
    LibraryFunction("abs", 1..1) { arguments ->
        when (val value = number(arguments[0]!!)) {
            is Long -> if (value < 0) Math.negateExact(value) else value
            is Double -> kotlin.math.abs(value)
            else -> decimal(value).abs()
        }
    },
    LibraryFunction("min", atLeast(1)) { arguments -> extremum(arguments) { it < 0 } },
    LibraryFunction("max", atLeast(1)) { arguments -> extremum(arguments) { it > 0 } },
    LibraryFunction("round", 1..2) { arguments ->
        val value = number(arguments[0]!!)
        if (arguments.size == 1) {
            toLong(round(value, 0))
        } else {
            round(value, arguments.int(1)).let { if (value is BigDecimal) it else it.toDouble() }
        }
    },
    LibraryFunction("floor", 1..1) { decimal(it[0]!!).setScale(0, RoundingMode.FLOOR).longValueExact() },
    LibraryFunction("ceil", 1..1) { decimal(it[0]!!).setScale(0, RoundingMode.CEILING).longValueExact() },
    LibraryFunction("pow", 2..2) { number(it[0]!!).toDouble().pow(number(it[1]!!).toDouble()) }
)

/**
 * Rounds to the closest number, the half being rounded up as at school: `-2.5` becomes `-3`.
 */
private fun round(value: Number, digits: Int): BigDecimal = decimal(value).setScale(digits, RoundingMode.HALF_UP)

/**
 * Returns the minimum or maximum of the arguments, or of the items when the only argument is a list.
 *
 * The result is `null` when there is no value, or when one of them is null.
 *
 * @param isBetter whether a value replaces the best one so far, given the result of their comparison: negative when the
 * value is lower, positive when it is greater
 */
private fun extremum(arguments: Arguments, isBetter: (Int) -> Boolean): Any? {
    val values = (arguments[0] as? List<*>)?.takeIf { arguments.size == 1 }?.let(::list) ?: arguments.all()
    return if (null in values) null else values.filterNotNull().reduceOrNull { best, value ->
        if (isBetter(compare(value, best))) value else best
    }
}
