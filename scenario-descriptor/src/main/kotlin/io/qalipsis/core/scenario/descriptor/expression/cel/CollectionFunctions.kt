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

import dev.cel.common.values.CelByteString
import dev.cel.common.values.NullValue
import java.math.BigDecimal

/**
 * | Function                  | Example                           | Result                                                     |
 * |---------------------------|-----------------------------------|------------------------------------------------------------|
 * | `size(x)`                 | `size(input.items)`               | size of a text, of bytes, of a list or of a map            |
 * | `isEmpty(x)`              | `isEmpty([])`                     | `true`, also for a null value                              |
 * | `first(list)`             | `first([1, 2])`                   | `1`, or null when the list is empty                        |
 * | `last(list)`              | `last([1, 2])`                    | `2`, or null when the list is empty                        |
 * | `at(list, index)`         | `at([1, 2], 5)`                   | null when there is no such item, while `list[5]` fails     |
 * | `keys(map)`               | `keys({"a": 1})`                  | `["a"]`, also the names of the fields of an object         |
 * | `values(map)`             | `values({"a": 1})`                | `[1]`                                                      |
 * | `sort(list)`              | `sort([3, 1, 2])`                 | `[1, 2, 3]`, the null items being the last ones            |
 * | `distinct(list)`          | `distinct([1, 1, 2])`             | `[1, 2]`                                                   |
 * | `flatten(list)`           | `flatten([[1], [2, 3], 4])`       | `[1, 2, 3, 4]`, for a single level                         |
 * | `range(from, to)`         | `range(0, 3)`                     | `[0, 1, 2]`, `to` being excluded                           |
 * | `sum(list)`, `avg(list)`  | `sum(map(input.items, i, i.qty))` | `0` and null for an empty list, the null items are ignored |
 */
internal val collectionFunctions: List<LibraryFunction> = listOf(
    LibraryFunction("size", 1..1) { size(it[0]!!) },
    LibraryFunction("isEmpty", 1..1, acceptsNull = true) { arguments -> arguments[0]?.let { size(it) == 0 } ?: true },
    LibraryFunction("first", 1..1) { arguments -> items(arguments[0]!!).firstOrNull() },
    LibraryFunction("last", 1..1) { arguments -> items(arguments[0]!!).lastOrNull() },
    LibraryFunction("at", 2..2) { arguments -> items(arguments[0]!!).getOrNull(arguments.int(1)) },
    LibraryFunction("keys", 1..1) { arguments ->
        when (val container = arguments[0]!!) {
            is Map<*, *> -> container.keys.toList()
            is ObjectValue -> container.names.toList()
            else -> throw IllegalArgumentException("A map is expected, but was ${typeOf(container)}")
        }
    },
    LibraryFunction("values", 1..1) { arguments ->
        when (val container = arguments[0]!!) {
            is Map<*, *> -> container.values.toList()
            is ObjectValue -> container.names.map { container.select(it) }
            else -> throw IllegalArgumentException("A map is expected, but was ${typeOf(container)}")
        }
    },
    LibraryFunction("sort", 1..1) { it.list(0).sortedWith(nullsLast(Comparator(::compare))) },
    LibraryFunction("distinct", 1..1) { it.list(0).distinct() },
    LibraryFunction("flatten", 1..1) { arguments -> arguments.list(0).flatMap { if (it is List<*>) it else listOf(it) } },
    LibraryFunction("range", 2..2) { arguments ->
        val (from, to) = arguments.long(0) to arguments.long(1)
        if (to > from) verifySize(Math.subtractExact(to, from))
        (from until to).toList()
    },
    LibraryFunction("sum", 1..1) { sum(it.list(0).filterNotNull()) },
    LibraryFunction("avg", 1..1) { arguments ->
        arguments.list(0).filterNotNull().takeIf { it.isNotEmpty() }?.let { number(sum(it)).toDouble() / it.size }
    }
)

/**
 * Returns the argument as a list without converting its items, unlike [list] which reads all of them.
 */
private fun items(value: Any): List<*> = value as? List<*>
    ?: throw IllegalArgumentException("A list is expected, but was ${typeOf(value)}")

/**
 * Returns the number of items of a list or map, of fields of an object, of bytes, or of characters of any other value
 * once converted into a text.
 */
private fun size(value: Any): Int = when (value) {
    is List<*> -> value.size
    is Map<*, *> -> value.size
    is CelByteString -> value.size()
    is ObjectValue -> value.names.size
    else -> text(value).length
}

/**
 * Adds the numbers: the result is an integer when all of them are, a decimal number when one of them is, else a double.
 *
 * The sum of integers fails when it exceeds 64 bits, rather than returning a wrong value.
 */
private fun sum(values: List<Any>): Any = when {
    values.all { it is Long } -> values.fold(0L) { total, value -> Math.addExact(total, value as Long) }
    values.any { it is BigDecimal } -> values.fold(BigDecimal.ZERO) { total, value -> total + decimal(value) }
    else -> values.sumOf { number(it).toDouble() }
}
