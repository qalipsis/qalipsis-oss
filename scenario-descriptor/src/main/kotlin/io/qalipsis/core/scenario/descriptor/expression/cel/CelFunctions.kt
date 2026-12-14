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

import com.fasterxml.jackson.databind.SerializationFeature
import com.fasterxml.jackson.datatype.jsr310.JavaTimeModule
import com.fasterxml.jackson.module.kotlin.jsonMapper
import com.fasterxml.jackson.module.kotlin.kotlinModule
import dev.cel.common.CelFunctionDecl
import dev.cel.common.CelOverloadDecl
import dev.cel.common.ast.CelExpr
import dev.cel.common.types.SimpleType
import dev.cel.common.values.NullValue
import dev.cel.parser.CelMacro
import dev.cel.parser.CelStandardMacro
import dev.cel.runtime.CelFunctionBinding

/**
 * Functions and macros added to the standard ones of CEL for the declarative scenarios.
 *
 * Functions, all accepting any type:
 *
 * | Function              | Example                                  | Result                          |
 * |-----------------------|------------------------------------------|---------------------------------|
 * | `lowercase(value)`    | `lowercase("SKU-1")`                     | `"sku-1"`                       |
 * | `uppercase(value)`    | `uppercase("eur")`                       | `"EUR"`                         |
 * | `toInt(value)`        | `toInt("42")`, `toInt(4.7)`              | `42`, `4`                       |
 * | `toString(value)`     | `toString(42)`                           | `"42"`                          |
 * | `toJson(value)`       | `toJson({"id": 1})`                      | `"{\"id\":1}"`                  |
 * | `default(value, def)` | `default(input.comment, "none")`         | `"none"` when the value is null |
 *
 * `lowercase`, `uppercase`, `toInt` and `toString` return `null` for a `null` value, so that they can be combined
 * with `default`. `toJson` serializes the dates as ISO-8601 texts.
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

    private val mapper = jsonMapper {
        addModule(kotlinModule())
        addModule(JavaTimeModule())
        disable(SerializationFeature.WRITE_DATES_AS_TIMESTAMPS)
    }

    private class Function(val name: String, val arguments: Int, val body: (Array<Any?>) -> Any?) {

        private val overload = "qalipsis_${name}_$arguments"

        val declaration: CelOverloadDecl =
            CelOverloadDecl.newGlobalOverload(overload, SimpleType.DYN, List(arguments) { SimpleType.DYN })

        val binding: CelFunctionBinding = CelFunctionBinding.from(overload, List(arguments) { Any::class.java }) { args ->
            CelValueAdapter.toCel(body(args))
        }
    }

    private val functions = listOf(
        nullSafe("lowercase") { it.toString().lowercase() },
        nullSafe("uppercase") { it.toString().uppercase() },
        nullSafe("toInt") { (it as? Number)?.toLong() ?: it.toString().toLong() },
        nullSafe("toString") { CelValueAdapter.toKotlin(it).toString() },
        Function("toJson", 1) { (value) -> mapper.writeValueAsString(CelValueAdapter.toKotlin(value)) },
        Function("default", 2) { (value, default) -> if (value is NullValue) default else value }
    )

    private val functionsByName = functions.groupBy { it.name }

    val declarations: List<CelFunctionDecl> = functionsByName.map { (name, overloads) ->
        CelFunctionDecl.newFunctionDeclaration(name, overloads.map { it.declaration })
    }

    val bindings: List<CelFunctionBinding> = functionsByName.flatMap { (name, overloads) ->
        CelFunctionBinding.fromOverloads(name, overloads.map { it.binding })
    }

    /**
     * Global forms `map(list, x, expr)` of the macros, which CEL only offers as `list.map(x, expr)`.
     */
    val macros: List<CelMacro> = listOf(
        global("map", CelStandardMacro.MAP),
        global("filter", CelStandardMacro.FILTER),
        global("all", CelStandardMacro.ALL),
        global("exists", CelStandardMacro.EXISTS),
        CelMacro.newGlobalMacro("count", 3) { factory, _, arguments ->
            CelStandardMacro.FILTER.definition.expander.expandMacro(factory, arguments[0], arguments.subList(1, 3))
                .map { filtered -> factory.newGlobalCall("size", filtered) }
        }
    )

    private fun nullSafe(name: String, body: (Any) -> Any?) =
        Function(name, 1) { (value) -> value?.takeUnless { it is NullValue }?.let(body) }

    private fun global(name: String, standard: CelStandardMacro): CelMacro =
        CelMacro.newGlobalMacro(name, 3) { factory, _: CelExpr, arguments ->
            standard.definition.expander.expandMacro(factory, arguments[0], arguments.subList(1, 3))
        }
}
