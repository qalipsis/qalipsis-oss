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

import com.google.re2j.Pattern
import dev.cel.common.values.CelByteString
import dev.cel.common.values.NullValue
import java.math.BigDecimal
import java.util.concurrent.ConcurrentHashMap

/**
 * Function available in the expressions.
 *
 * @property arguments accepted numbers of arguments, without limit when it ends with [Int.MAX_VALUE]
 * @property acceptsNull when `false`, the function returns `null` without being called if an argument is `null`
 * @property volatile whether the function may return a different value at each call, and cannot be evaluated only once
 * @property body implementation, returning a value of any type supported by [CelValueAdapter.toCel]
 */
internal class LibraryFunction(
    val name: String,
    val arguments: IntRange,
    val acceptsNull: Boolean = false,
    val volatile: Boolean = false,
    val body: (Arguments) -> Any?
) {

    val isVariadic = arguments.last == Int.MAX_VALUE
}

/**
 * Accepted numbers of arguments for a function without upper limit.
 */
internal fun atLeast(count: Int) = count..Int.MAX_VALUE

/**
 * Arguments of a function, as converted by [CelValueAdapter]. They are converted again when they are read, because CEL gives
 * the original objects to the functions.
 */
internal class Arguments(private val values: Array<Any?>) {

    val size get() = values.size

    /**
     * Returns the argument, or `null` when it is absent or null.
     */
    operator fun get(index: Int): Any? = adapted(values.getOrNull(index))

    fun all(): List<Any?> = values.indices.map(::get)

    fun text(index: Int): String = text(get(index)!!)

    fun int(index: Int): Int = Math.toIntExact(long(index))

    fun long(index: Int): Long = toLong(get(index)!!)

    fun list(index: Int): List<Any?> = list(get(index)!!)
}

/**
 * Maximal size of the texts and lists created by a function, to protect the campaign from a wrong argument.
 */
internal const val MAX_SIZE = 1_000_000

internal fun verifySize(size: Number) = require(size.toLong() in 0..MAX_SIZE) {
    "The size should be between 0 and $MAX_SIZE, but was $size"
}

/**
 * Returns the text representation of a value, the bytes being decoded as UTF-8.
 */
internal fun text(value: Any): String = when (value) {
    is String -> value
    is CelByteString -> value.toByteArray().toString(Charsets.UTF_8)
    is BigDecimal -> value.toPlainString()
    else -> CelValueAdapter.toKotlin(value).toString()
}

internal fun bytes(value: Any): ByteArray = (value as? CelByteString)?.toByteArray() ?: text(value).toByteArray()

/**
 * Converts a value for CEL, except the null ones that remain `null`, and the maps that are always converted already.
 */
internal fun adapted(value: Any?): Any? = if (value is Map<*, *>) value else CelValueAdapter.toCel(value).takeUnless { it is NullValue }

internal fun list(value: Any): List<Any?> = (value as? List<*>)?.map(::adapted)
    ?: throw IllegalArgumentException("A list is expected, but was ${typeOf(value)}")

internal fun number(value: Any): Number = value as? Number
    ?: throw IllegalArgumentException("A number is expected, but was ${typeOf(value)}")

internal fun decimal(value: Any): BigDecimal = when (val number = number(value)) {
    is BigDecimal -> number
    is Long -> BigDecimal.valueOf(number)
    is Double -> BigDecimal.valueOf(number)
    else -> BigDecimal(number.toString())
}

/**
 * Orders two values of the same type, or two numbers of any type.
 */
internal fun compare(first: Any, second: Any): Int = when {
    first is Number && second is Number -> decimal(first).compareTo(decimal(second))
    first is Comparable<*> && first.javaClass == second.javaClass -> {
        @Suppress("UNCHECKED_CAST")
        (first as Comparable<Any>).compareTo(second)
    }

    else -> throw IllegalArgumentException("A ${typeOf(first)} cannot be compared to a ${typeOf(second)}")
}

/**
 * Keeps the results of costly operations, such as the compilation of regular expressions, whose arguments are nearly always
 * the same from a call to another. When the cache is full, the new results are computed again at each call.
 */
internal class BoundedCache<V : Any>(private val maxSize: Int = 1_000, private val supplier: (String) -> V) {

    private val values = ConcurrentHashMap<String, V>()

    operator fun get(key: String): V = values[key] ?: supplier(key).also { if (values.size < maxSize) values[key] = it }
}

/**
 * Compiled regular expressions. The library is the same as for CEL: its execution time is linear, whatever the expression.
 */
internal val patterns = BoundedCache(supplier = Pattern::compile)
