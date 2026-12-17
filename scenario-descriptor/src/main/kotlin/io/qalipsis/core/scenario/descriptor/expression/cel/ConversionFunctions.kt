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
import java.math.BigDecimal
import java.math.BigInteger
import java.math.RoundingMode
import java.nio.charset.Charset
import java.time.Duration
import java.time.Instant

/**
 * | Function                                  | Example                                   | Result                            |
 * |-------------------------------------------|-------------------------------------------|-----------------------------------|
 * | `toString(x)`                             | `toString(42)`                            | `"42"`, the bytes being in UTF-8  |
 * | `toInt(x)`, `toLong(x)`                   | `toInt("42")`, `toInt(4.7)`               | `42`, `4`: always 64 bits         |
 * | `toInt(x, default)`, `toLong(x, default)` | `toInt("abc", 0)`                         | `0`, also when `x` is null        |
 * | `toDouble(x)`                             | `toDouble("1.5")`                         | `1.5`                             |
 * | `toDecimal(x)`                            | `toDecimal("10.50")`                      | an exact decimal number           |
 * | `toBool(x)`                               | `toBool("TRUE")`                          | `true`, any other text fails      |
 * | `toDuration(x)`                           | `toDuration("500ms")`, `toDuration(500)`  | half a second                     |
 * | `toInstant(x)`                            | `toInstant("2026-01-01")`, `toInstant(0)` | a date and time, see [instant]    |
 * | `toBytes(s)`, `toBytes(s, charset)`       | `toBytes("abc", "UTF-16")`                | the bytes of the text             |
 * | `type(x)`                                 | `type([1])`                               | `"list"`, see [typeOf]            |
 *
 * The decimal numbers can only be used in the functions, not with the operators of CEL such as `+` or `>`.
 */
internal val conversionFunctions: List<LibraryFunction> = listOf(
    LibraryFunction("toString", 1..1) { text(it[0]!!) },
    LibraryFunction("toInt", 1..2, acceptsNull = true, body = ::toLongOrDefault),
    LibraryFunction("toLong", 1..2, acceptsNull = true, body = ::toLongOrDefault),
    LibraryFunction("toDouble", 1..1) { arguments ->
        arguments[0]!!.let { (it as? Number ?: text(it).trim().toDouble()).toDouble() }
    },
    LibraryFunction("toDecimal", 1..1) { arguments ->
        arguments[0]!!.let { if (it is Number) decimal(it) else BigDecimal(text(it).trim()) }
    },
    LibraryFunction("toBool", 1..1) { arguments ->
        arguments[0]!!.let { it as? Boolean ?: text(it).trim().lowercase().toBooleanStrict() }
    },
    LibraryFunction("toDuration", 1..1) { duration(it[0]!!) },
    LibraryFunction("toInstant", 1..1) { instant(it[0]!!) },
    LibraryFunction("toBytes", 1..2) { arguments ->
        val charset = arguments[1]?.let { Charset.forName(text(it)) } ?: Charsets.UTF_8
        arguments[0]!!.let { it as? CelByteString ?: text(it).toByteArray(charset) }
    },
    LibraryFunction("type", 1..1, acceptsNull = true) { typeOf(it[0]) }
)

/**
 * Converts a number or a text into a 64-bit integer. The digits after the decimal point of a number are lost, while
 * a text should be an integer.
 */
internal fun toLong(value: Any): Long = when (value) {
    is Long -> value
    is Number -> decimal(value).setScale(0, RoundingMode.DOWN).longValueExact()
    else -> text(value).trim().toLong()
}

/**
 * Converts the first argument with [toLong], the second one being the default value when the first one is null or
 * cannot be converted. Without default value, null is returned for null, and a wrong value is an error.
 */
private fun toLongOrDefault(arguments: Arguments): Any? = try {
    arguments[0]?.let(::toLong) ?: arguments[1]
} catch (e: RuntimeException) {
    if (arguments.size == 1) throw e else arguments[1]
}

/**
 * Returns the name of the type of a value: `null`, `string`, `int`, `double`, `decimal`, `bool`, `bytes`, `duration`,
 * `instant`, `list`, `map` or `object`.
 */
internal fun typeOf(value: Any?): String = when (value) {
    null -> "null"
    is String -> "string"
    is Long -> "int"
    is Double -> "double"
    is BigDecimal, is BigInteger -> "decimal"
    is Boolean -> "bool"
    is CelByteString -> "bytes"
    is Duration -> "duration"
    is Instant -> "instant"
    is List<*> -> "list"
    is Map<*, *> -> "map"
    else -> "object"
}

/**
 * | Function                       | Example                                      | Result                                        |
 * |--------------------------------|----------------------------------------------|-----------------------------------------------|
 * | `isNull(x)`                    | `isNull(input.comment)`                      | `true` when the value is null                 |
 * | `coalesce(a, b, ...)`          | `coalesce(input.nickname, input.name, "-")`  | the first value which is not null             |
 * | `default(x, d)`                | `default(input.comment, "none")`             | `"none"` when the value is null               |
 * | `get(x, path)`                 | `get(input, "order.items[0].sku")`           | the value, or null when any part is missing   |
 * | `get(x, path, d)`              | `get(input, "order.discount", 0)`            | `0` when the value is null or missing         |
 *
 * See [ValuePath] for the syntax of the paths.
 */
internal val nullFunctions: List<LibraryFunction> = listOf(
    LibraryFunction("isNull", 1..1, acceptsNull = true) { it[0] == null },
    LibraryFunction("coalesce", atLeast(1), acceptsNull = true) { arguments -> arguments.all().firstOrNull { it != null } },
    LibraryFunction("default", 2..2, acceptsNull = true) { it[0] ?: it[1] },
    LibraryFunction("get", 2..3, acceptsNull = true) { arguments ->
        ValuePath.of(arguments.text(1)).read(arguments[0]) ?: arguments[2]
    }
)
