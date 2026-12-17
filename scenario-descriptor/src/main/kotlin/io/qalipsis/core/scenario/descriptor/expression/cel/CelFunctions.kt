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

import dev.cel.common.CelFunctionDecl
import dev.cel.common.CelOverloadDecl
import dev.cel.common.ast.CelExpr
import dev.cel.common.types.SimpleType
import dev.cel.common.values.NullValue
import dev.cel.parser.CelMacro
import dev.cel.parser.CelStandardMacro
import dev.cel.runtime.CelFunctionBinding
import java.util.Optional

/**
 * Functions and macros added to the standard ones of CEL for the declarative scenarios.
 *
 * All of them are global, so that a user does not have to know the type of a value to know which functions apply:
 * `lowercase(x)`, never `x.lowercase()`. They accept values of any type.
 *
 * - Conversion, see [conversionFunctions]: `toString`, `toInt`, `toLong`, `toDouble`, `toDecimal`, `toBool`, `toDuration`,
 *   `toInstant`, `toBytes`, `type`;
 * - Null and defaults, see [nullFunctions]: `isNull`, `coalesce`, `default`, `get`;
 * - Texts, see [textFunctions]: `lowercase`, `uppercase`, `capitalize`, `trim`, `length`, `substring`, `indexOf`, `contains`,
 *   `startsWith`, `endsWith`, `replace`, `replaceRegex`, `matches`, `split`, `join`, `padLeft`, `padRight`, `repeat`, `format`;
 * - Encoding, see [encodingFunctions]: `base64`, `base64Decode`, `hex`, `hexDecode`, `urlEncode`, `urlDecode`, `md5`, `sha1`,
 *   `sha256`, `hmacSha256`, `hash`;
 * - JSON, see [jsonFunctions]: `toJson`, `fromJson`, `jsonPath`;
 * - Collections, see [collectionFunctions]: `size`, `isEmpty`, `first`, `last`, `at`, `keys`, `values`, `sort`, `distinct`,
 *   `flatten`, `range`, `sum`, `avg`;
 * - Maths, see [mathFunctions]: `abs`, `min`, `max`, `round`, `floor`, `ceil`, `pow`;
 * - Time, see [timeFunctions]: `now`, `nowMillis`, `toMillis`, `formatDate`, `parseDate`, `plus`, `minus`;
 * - Random, see [randomFunctions]: `uuid`, `random`, `randomDouble`, `randomString`, `pick`.
 *
 * Unless described otherwise, a function returns `null` when one of its arguments is `null`, and can be combined with
 * `default`: `default(lowercase(input.comment), "none")`.
 *
 * Macros: CEL only offers `list.map(x, expr)` and the like; the global forms are added, being easier to read in a
 * YAML document and closer to the other languages:
 *
 * | Macro                    | Example                                        |
 * |--------------------------|------------------------------------------------|
 * | `map(list, x, expr)`     | `map(input.items, i, i.id)`                    |
 * | `filter(list, x, expr)`  | `filter(input.items, i, i.price > 10.0)`       |
 * | `all(list, x, expr)`     | `all(input.items, i, i.stock > 0)`             |
 * | `exists(list, x, expr)`  | `exists(input.items, i, i.sku == "SKU-1")`     |
 * | `count(list, x, expr)`   | `count(input.items, i, i.price > 10.0)`        |
 *
 * `count` is a shortcut for `size(filter(list, x, expr))`.
 */
internal object CelFunctions {

    /**
     * Prefix of the functions in the compiled expressions. CEL already defines some of the names, such as `size` or `type`,
     * with another behavior: a macro replaces the name written by the user by the one with the prefix.
     */
    private const val PREFIX = "qalipsis_"

    private val functions = listOf(
        conversionFunctions, nullFunctions, textFunctions, encodingFunctions, jsonFunctions, collectionFunctions,
        mathFunctions, timeFunctions, randomFunctions
    ).flatten()

    private val volatileFunctions = functions.filter { it.volatile }.map { PREFIX + it.name }.toSet()

    val declarations: List<CelFunctionDecl> = functions.map { function ->
        CelFunctionDecl.newFunctionDeclaration(PREFIX + function.name, function.arities.map { arity ->
            CelOverloadDecl.newGlobalOverload(function.overload(arity), SimpleType.DYN, List(arity) { SimpleType.DYN })
        })
    }

    val bindings: List<CelFunctionBinding> = functions.flatMap { function ->
        CelFunctionBinding.fromOverloads(PREFIX + function.name, function.arities.map { arity ->
            CelFunctionBinding.from(function.overload(arity), List(arity) { Any::class.java }) { arguments ->
                CelValueAdapter.toCel(function.call(arguments))
            }
        })
    }

    val macros: List<CelMacro> = functions.map(::prefixed) + listOf(
        global("map", CelStandardMacro.MAP),
        global("filter", CelStandardMacro.FILTER),
        global("all", CelStandardMacro.ALL),
        global("exists", CelStandardMacro.EXISTS),
        CelMacro.newGlobalMacro("count", 3) { factory, _, arguments ->
            CelStandardMacro.FILTER.definition.expander.expandMacro(factory, arguments[0], arguments.subList(1, 3))
                .map { filtered -> factory.newGlobalCall("${PREFIX}size", filtered) }
        }
    )

    /**
     * Whether the function, named as in a compiled expression, returns a different value at each call.
     */
    fun isVolatile(name: String) = name in volatileFunctions

    /**
     * Replaces the names of the compiled functions by the ones known by the users in an error message.
     */
    fun readable(message: String?): String = message.orEmpty().replace(PREFIX, "")

    /**
     * Arguments with which the function is called in the compiled expressions: CEL does not support the functions with
     * a variable number of arguments, which are given as a single list.
     */
    private val LibraryFunction.arities get() = if (isVariadic) 1..1 else arguments

    /**
     * Returns the identifier of the function for a number of arguments, for example `qalipsis_substring_3`.
     * CEL uses it to bind a declaration to its implementation, and requires it to be unique.
     */
    private fun LibraryFunction.overload(arity: Int) = "$PREFIX${name}_$arity"

    /**
     * Calls the function with its actual arguments, the ones of a variadic function being extracted from their list.
     *
     * This is where the null values are propagated: the function is not called when an argument is null, unless it
     * handles the null values by itself.
     */
    private fun LibraryFunction.call(arguments: Array<Any?>): Any? {
        val actual = if (isVariadic) (arguments.single() as List<*>).toTypedArray() else arguments
        return if (!acceptsNull && actual.any { it == null || it is NullValue }) null else body(Arguments(actual))
    }

    /**
     * Creates the macro replacing `name(...)` by `qalipsis_name(...)` in the parsed expression.
     *
     * The number of arguments is verified here rather than by CEL, whose message would list the internal identifiers
     * of the functions. The arguments of a variadic function are grouped in a list.
     */
    private fun prefixed(function: LibraryFunction): CelMacro =
        CelMacro.newGlobalVarArgMacro(function.name) { factory, _: CelExpr, arguments ->
            Optional.of(
                when {
                    arguments.size !in function.arguments -> factory.reportError(
                        "The function '${function.name}' expects ${ConfigurationInliner.describe(function.arguments)}, " +
                                "but got ${arguments.size}"
                    )

                    function.isVariadic -> factory.newGlobalCall(PREFIX + function.name, factory.newList(arguments))
                    else -> factory.newGlobalCall(PREFIX + function.name, arguments)
                }
            )
        }

    /**
     * Global form `map(list, x, expr)` of a macro, which CEL only offers as `list.map(x, expr)`.
     */
    private fun global(name: String, standard: CelStandardMacro): CelMacro =
        CelMacro.newGlobalMacro(name, 3) { factory, _: CelExpr, arguments ->
            standard.definition.expander.expandMacro(factory, arguments[0], arguments.subList(1, 3))
        }
}
