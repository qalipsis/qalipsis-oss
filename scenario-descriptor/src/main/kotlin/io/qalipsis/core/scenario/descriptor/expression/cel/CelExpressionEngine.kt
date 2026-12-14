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

import dev.cel.common.CelOptions
import dev.cel.common.types.SimpleType
import dev.cel.common.values.CelValueConverter
import dev.cel.common.values.CelValueProvider
import dev.cel.compiler.CelCompiler
import dev.cel.compiler.CelCompilerFactory
import dev.cel.parser.CelStandardMacro
import dev.cel.runtime.CelEvaluationException
import dev.cel.runtime.CelRuntime
import dev.cel.runtime.CelRuntimeFactory
import dev.cel.runtime.CelVariableResolver
import dev.cel.runtime.Program
import io.qalipsis.api.scenario.descriptor.expression.EvaluationScope
import io.qalipsis.api.scenario.descriptor.expression.Expression
import io.qalipsis.api.scenario.descriptor.expression.ExpressionCompilationException
import io.qalipsis.api.scenario.descriptor.expression.ExpressionEngine
import io.qalipsis.api.scenario.descriptor.expression.ExpressionEvaluationException
import jakarta.inject.Singleton
import java.util.Optional
import java.util.concurrent.ConcurrentHashMap

/**
 * [ExpressionEngine] for the [Common Expression Language](https://cel.dev), the default language of the
 * declarative scenarios (`expressionLanguage: cel`).
 *
 * CEL is not Turing-complete: an expression cannot loop forever nor have side effects, and is cheap to evaluate
 * once compiled. Examples of expressions, with the output of an HTTP step as input:
 *
 * ```
 * input.response.status == 200                          // verification
 * input.response.body.items.size() > 0                  // size of a list
 * has(input.response.body.token)                        // presence of a field
 * input.response.body.items[0].price > 100             // comparison of a Double with an Int
 * input.response.body.total * 1.2                      // arithmetic, both operands of the same type
 * map(input.response.body.items, i, i.id)               // transformation of a list
 * count(input.response.body.items, i, i.price > 100.0)  // number of matching items
 * default(input.response.body.comment, "none")          // fallback for a null value
 * ```
 *
 * The variables are typed dynamically: the fields of the input are resolved at evaluation and an unknown field fails
 * with an [ExpressionEvaluationException], not at compilation. The functions and macros added to the standard ones
 * are listed in [CelFunctions].
 *
 * The comprehensions (`map`, `filter`, `all`, `exists`, `count`) are limited to [MAX_ITERATIONS] iterations,
 * to protect the campaign from an expression applied to a huge list.
 *
 * The compilers are cached by set of variables, since they only differ by the declared variables; the runtime is
 * shared by all the expressions.
 */
@Singleton
class CelExpressionEngine : ExpressionEngine {

    override val language = "cel"

    private val options = CelOptions.current()
        .enableHeterogeneousNumericComparisons(true)
        .comprehensionMaxIterations(MAX_ITERATIONS)
        .build()

    // Only the declared variables differ from a compiler to another.
    private val compilers = ConcurrentHashMap<Set<String>, CelCompiler>()

    private val runtime: CelRuntime = CelRuntimeFactory.plannerRuntimeBuilder()
        .setOptions(options)
        .setValueProvider(KotlinValueProvider)
        .addFunctionBindings(CelFunctions.bindings)
        .build()

    override fun compile(source: String, variables: Set<String>): Expression<Any?> {
        val validation = compilers.computeIfAbsent(variables, ::createCompiler).compile(source)
        if (validation.hasError()) {
            val issue = validation.errors.first()
            throw ExpressionCompilationException(
                issue.message,
                issue.sourceLocation.line,
                issue.sourceLocation.column + 1
            )
        }
        return CelExpression(source, runtime.createProgram(validation.ast))
    }

    private fun createCompiler(variables: Set<String>): CelCompiler =
        CelCompilerFactory.standardCelCompilerBuilder()
            .setOptions(options)
            // The list macros are only offered in their global form.
            .setStandardMacros(CelStandardMacro.HAS)
            .addMacros(CelFunctions.macros)
            .addFunctionDeclarations(CelFunctions.declarations)
            .apply { variables.forEach { addVar(it, SimpleType.DYN) } }
            .build()

    private class CelExpression(private val source: String, private val program: Program) : Expression<Any?> {

        override fun evaluate(scope: EvaluationScope): Any? = try {
            CelValueAdapter.toKotlin(program.eval(ScopeResolver(scope)))
        } catch (e: CelEvaluationException) {
            throw ExpressionEvaluationException("The expression `$source` failed: ${e.message}", e)
        }
    }

    private class ScopeResolver(private val scope: EvaluationScope) : CelVariableResolver {

        override fun find(name: String): Optional<Any> =
            if (name in scope) Optional.of(CelValueAdapter.toCel(scope[name])) else Optional.empty()
    }

    private object KotlinValueProvider : CelValueProvider {

        override fun newValue(structType: String, fields: Map<String, Any>): Optional<Any> = Optional.empty()

        override fun celValueConverter(): CelValueConverter = CelValueAdapter
    }

    private companion object {
        const val MAX_ITERATIONS = 100_000
    }
}
