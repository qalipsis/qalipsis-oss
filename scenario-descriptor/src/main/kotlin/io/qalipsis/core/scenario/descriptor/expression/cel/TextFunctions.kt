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

import dev.cel.common.values.NullValue
import java.util.Locale

/**
 * The values which are not texts are converted first, as by `toString`.
 *
 * | Function                                          | Example                              | Result                          |
 * |---------------------------------------------------|--------------------------------------|---------------------------------|
 * | `lowercase(s)`, `uppercase(s)`, `capitalize(s)`   | `capitalize("order")`                | `"Order"`                       |
 * | `trim(s)`                                         | `trim(" a ")`                        | `"a"`                           |
 * | `length(s)`                                       | `length("abc")`                      | `3`                             |
 * | `substring(s, start)`, `substring(s, start, end)` | `substring("abcd", 1, 3)`            | `"bc"`, `end` being excluded    |
 * | `indexOf(s, sub)`                                 | `indexOf("abc", "c")`                | `2`, or `-1` when absent        |
 * | `contains(s, sub)`, `contains(list, item)`        | `contains([1, 2], 2)`                | `true`, also for a key of a map |
 * | `startsWith(s, prefix)`, `endsWith(s, suffix)`    | `startsWith("abc", "a")`             | `true`                          |
 * | `replace(s, old, new)`                            | `replace("a.b", ".", "-")`           | `"a-b"`                         |
 * | `replaceRegex(s, regex, replacement)`             | `replaceRegex("a1b2", "[0-9]", "")`  | `"ab"`, `$1` being a group      |
 * | `matches(s, regex)`                               | `matches("SKU-1", "[0-9]$")`         | `true` when a part matches      |
 * | `split(s, separator)`                             | `split("a,b", ",")`                  | `["a", "b"]`                    |
 * | `join(list, separator)`                           | `join([1, 2], "-")`                  | `"1-2"`                         |
 * | `padLeft(s, length, char)`, `padRight(...)`       | `padLeft(7, 3, "0")`                 | `"007"`                         |
 * | `repeat(s, n)`                                    | `repeat("ab", 2)`                    | `"abab"`                        |
 * | `format(pattern, args...)`                        | `format("%s: %.2f", "total", 1.5)`   | `"total: 1.50"`, as in Java     |
 *
 * The regular expressions have the syntax of [RE2](https://github.com/google/re2/wiki/Syntax), like in the rest of CEL.
 */
internal val textFunctions: List<LibraryFunction> = listOf(
    LibraryFunction("lowercase", 1..1) { it.text(0).lowercase() },
    LibraryFunction("uppercase", 1..1) { it.text(0).uppercase() },
    LibraryFunction("capitalize", 1..1) { arguments -> arguments.text(0).replaceFirstChar { it.titlecase(Locale.ROOT) } },
    LibraryFunction("trim", 1..1) { it.text(0).trim() },
    LibraryFunction("length", 1..1) { it.text(0).length },
    LibraryFunction("substring", 2..3) { arguments ->
        val text = arguments.text(0)
        text.substring(arguments.int(1), if (arguments.size == 3) arguments.int(2) else text.length)
    },
    LibraryFunction("indexOf", 2..2) { it.text(0).indexOf(it.text(1)) },
    LibraryFunction("contains", 2..2) { arguments ->
        when (val container = arguments[0]!!) {
            is List<*> -> container.any { isSame(it, arguments[1]!!) }
            is Map<*, *> -> container.containsKey(arguments[1]!!)
            else -> arguments.text(1) in text(container)
        }
    },
    LibraryFunction("startsWith", 2..2) { it.text(0).startsWith(it.text(1)) },
    LibraryFunction("endsWith", 2..2) { it.text(0).endsWith(it.text(1)) },
    LibraryFunction("replace", 3..3) { it.text(0).replace(it.text(1), it.text(2)) },
    LibraryFunction("replaceRegex", 3..3) { patterns[it.text(1)].matcher(it.text(0)).replaceAll(it.text(2)) },
    LibraryFunction("matches", 2..2) { patterns[it.text(1)].matcher(it.text(0)).find() },
    LibraryFunction("split", 2..2) { it.text(0).split(it.text(1)) },
    LibraryFunction("join", 2..2) { arguments ->
        arguments.list(0).joinToString(arguments.text(1)) { if (it == null) "null" else text(it) }
    },
    LibraryFunction("padLeft", 3..3) { arguments ->
        verifySize(arguments.long(1))
        arguments.text(0).padStart(arguments.int(1), arguments.text(2).single())
    },
    LibraryFunction("padRight", 3..3) { arguments ->
        verifySize(arguments.long(1))
        arguments.text(0).padEnd(arguments.int(1), arguments.text(2).single())
    },
    LibraryFunction("repeat", 2..2) { arguments ->
        val text = arguments.text(0)
        verifySize(Math.multiplyExact(text.length.toLong(), arguments.long(1)))
        text.repeat(arguments.int(1))
    },
    LibraryFunction("format", atLeast(1), acceptsNull = true) { arguments ->
        arguments[0]?.let { pattern ->
            text(pattern).format(Locale.ROOT, *arguments.all().drop(1).map(CelValueAdapter::toKotlin).toTypedArray())
        }
    }
)

/**
 * Compares two values as the operator `==`: the numbers are compared by value, whatever their type.
 */
private fun isSame(first: Any?, second: Any): Boolean = when {
    first == null || first is NullValue -> false
    first is Number && second is Number -> compare(first, second) == 0
    else -> first == second
}
