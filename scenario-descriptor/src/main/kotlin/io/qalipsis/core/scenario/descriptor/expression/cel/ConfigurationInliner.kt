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

import dev.cel.common.CelAbstractSyntaxTree
import dev.cel.common.CelSource
import dev.cel.common.Operator
import dev.cel.common.ast.CelConstant
import dev.cel.common.ast.CelExpr.ExprKind.Kind
import dev.cel.common.ast.CelMutableExpr
import dev.cel.common.ast.CelMutableExpr.CelMutableCall
import dev.cel.common.ast.CelMutableExprConverter
import io.qalipsis.api.scenario.descriptor.configuration.ScenarioConfiguration
import io.qalipsis.api.scenario.descriptor.expression.ExpressionCompilationException
import java.time.Duration

/**
 * Replaces the references to the configuration by their values in a parsed expression, before its types are checked:
 *
 * | Expression                         | Replaced by                                                              |
 * |------------------------------------|--------------------------------------------------------------------------|
 * | `config("target.url")`             | `"http://localhost"`, or an error when the property is not set           |
 * | `config("load.minions", 100)`      | the value converted to the type of the literal default, or the default   |
 * | `config.target.url`                | the same as `config("target.url")`                                       |
 * | `has(config.target.url)`           | `true` or `false`                                                        |
 * | `secret("db.password")`            | the value of the secret, the whole expression being then secret          |
 * | `env("HOME")`, `env("HOME", "/")`  | the value of the environment variable, or the default                    |
 *
 * The keys have to be literals, so that any missing one is detected when the scenario is loaded, with its location.
 *
 * An instance is used for a single expression.
 *
 * @param variables names of the variables having a value only at runtime
 */
internal class ConfigurationInliner(
    private val configuration: ScenarioConfiguration, private val variables: Set<String>
) {

    /**
     * Whether the expression uses a secret.
     */
    var isSecret = false
        private set

    /**
     * Whether the expression uses neither a variable nor a function returning a different value at each call.
     */
    var isConstant = true
        private set

    // Identifiers of the added nodes, the ones of the parser being positive.
    private var newId = -1L

    private lateinit var source: CelSource

    fun inline(ast: CelAbstractSyntaxTree): CelAbstractSyntaxTree {
        source = ast.source
        val expression = visit(CelMutableExprConverter.fromCelExpr(ast.expr))
        return CelAbstractSyntaxTree.newParsedAst(CelMutableExprConverter.fromMutableExpr(expression), source)
    }

    /**
     * Returns the expression replacing [node], which is [node] itself when there is nothing to replace.
     *
     * The nodes containing other ones, such as a list or a call, are updated in place with the replaced children.
     */
    private fun visit(node: CelMutableExpr): CelMutableExpr {
        when (node.kind) {
            Kind.IDENT -> visitIdentifier(node)
            Kind.SELECT -> return visitSelection(node)
            Kind.CALL -> return visitCall(node)
            Kind.LIST -> node.list().let { list ->
                list.elements().toList().forEachIndexed { index, element -> list.setElement(index, visit(element)) }
            }

            Kind.MAP -> node.map().entries().forEach { entry ->
                entry.setKey(visit(entry.key()))
                entry.setValue(visit(entry.value()))
            }

            Kind.STRUCT -> node.struct().entries().forEach { it.setValue(visit(it.value())) }
            Kind.COMPREHENSION -> visitComprehension(node.comprehension())
            else -> Unit
        }
        return node
    }

    /**
     * Detects the use of a variable, which makes the expression depend on the runtime.
     *
     * `config` alone is not a value: it is only met here when it is not followed by a key.
     */
    private fun visitIdentifier(node: CelMutableExpr) {
        val name = node.ident().name()
        if (name == CONFIG) fail(node, "The key of the configuration property is missing, for example: config.target.url")
        if (name in variables) isConstant = false
    }

    /**
     * Visits all the parts of a loop, to which CEL converts the macros `map`, `filter`, `all`, `exists` and `count`.
     *
     * The variables of the loop, such as `i` in `map([1, 2], i, i * 2)`, do not belong to [variables]: an expression
     * only using them remains constant.
     */
    private fun visitComprehension(comprehension: CelMutableExpr.CelMutableComprehension) {
        comprehension.setIterRange(visit(comprehension.iterRange()))
        comprehension.setAccuInit(visit(comprehension.accuInit()))
        comprehension.setLoopCondition(visit(comprehension.loopCondition()))
        comprehension.setLoopStep(visit(comprehension.loopStep()))
        comprehension.setResult(visit(comprehension.result()))
    }

    /**
     * Replaces `config.a.b` by the value of the property, and `has(config.a.b)` by whether the property exists.
     *
     * For the selection of a field in any other value, such as `input.id`, only the selected value is visited.
     */
    private fun visitSelection(node: CelMutableExpr): CelMutableExpr {
        val key = configurationKey(node)
        return when {
            key == null -> node.apply { select().setOperand(visit(select().operand())) }
            node.select().testOnly() -> constant(node, locateErrors(node) { configuration.property(key) } != null)
            else -> property(node, key, null)
        }
    }

    /**
     * Returns the key `a.b.c` when the node is `config.a.b.c`, else `null`.
     *
     * The tree of `config.a.b.c` is nested from the last field to the first one, `c` being selected in `config.a.b`:
     * it is walked down to its root, which has to be the identifier `config`.
     */
    private fun configurationKey(node: CelMutableExpr): String? {
        val fields = ArrayDeque<String>()
        var current = node
        while (current.kind == Kind.SELECT) {
            fields.addFirst(current.select().field())
            current = current.select().operand()
        }
        return fields.joinToString(".").takeIf { current.kind == Kind.IDENT && current.ident().name() == CONFIG }
    }

    /**
     * Replaces the calls to `config`, `env` and `secret`. For any other function, the arguments are visited.
     *
     * Only the global functions are replaced: in `input.config("a")`, `config` is the function of another object.
     */
    private fun visitCall(node: CelMutableExpr): CelMutableExpr {
        val call = node.call()
        if (!call.target().isPresent) {
            when (call.function()) {
                CONFIG -> return property(node, key(node, 1..2), call.args().getOrNull(1))
                ENV -> return environmentVariable(node, key(node, 1..2), call.args().getOrNull(1))
                SECRET -> return secret(node, key(node, 1..1))
            }
        }
        if (CelFunctions.isVolatile(call.function())) isConstant = false
        call.target().ifPresent { call.setTarget(visit(it)) }
        call.args().toList().forEachIndexed { index, argument -> call.setArg(index, visit(argument)) }
        return if (call.function() in INDEX_OPERATORS) typedDynamically(node) else node
    }

    /**
     * Wraps an access by index into `dyn(...)`, keeping the identifier of [node] on the wrapper.
     *
     * The checker of CEL otherwise infers the type of the read value from the first operator using it: in
     * `input['a'] + input.b`, `input['a']` is considered as an integer, and the expression fails with texts.
     */
    private fun typedDynamically(node: CelMutableExpr): CelMutableExpr {
        val id = node.id()
        node.setId(newId--)
        return CelMutableExpr.ofCall(id, CelMutableCall.create(DYN, node))
    }

    /**
     * Returns the key given as first argument of `config`, `secret` or `env`, after having verified the number of arguments.
     *
     * A key computed by an expression is refused: its value could be unknown before the runtime.
     *
     * @param arguments accepted numbers of arguments
     */
    private fun key(node: CelMutableExpr, arguments: IntRange): String {
        val call = node.call()
        if (call.args().size !in arguments) {
            fail(node, "The function '${call.function()}' expects ${describe(arguments)}, but got ${call.args().size}")
        }
        val key = call.args().first()
        return key.takeIf { it.kind == Kind.CONSTANT && it.constant().kind == CelConstant.Kind.STRING_VALUE }
            ?.constant()?.stringValue()
            ?: fail(key, "The first argument of '${call.function()}' has to be a text between quotes")
    }

    /**
     * Returns the value of the configuration property as a constant, or else the expression of the default value.
     *
     * The default value is only visited when it is used, so that an unused one does not make the expression depend on
     * the runtime, nor fail because of a missing key.
     *
     * @param default second argument of `config`, or `null` when there is none
     */
    private fun property(node: CelMutableExpr, key: String, default: CelMutableExpr?): CelMutableExpr {
        val value = locateErrors(node) { configuration.property(key) }
        return when {
            value != null -> constant(node, if (value is String) convert(node, key, value, default) else value)
            default != null -> visit(default)
            else -> fail(node, "The configuration property '$key' is not set")
        }
    }

    /**
     * Returns the value of the environment variable as a constant, or else the expression of the default value,
     * with the same rules as for [property].
     */
    private fun environmentVariable(node: CelMutableExpr, name: String, default: CelMutableExpr?): CelMutableExpr {
        val value = configuration.environmentVariable(name)
        return when {
            value != null -> constant(node, convert(node, name, value, default))
            default != null -> visit(default)
            else -> fail(node, "The environment variable '$name' is not set")
        }
    }

    /**
     * Returns the value of the secret as a constant, and marks the whole expression as secret.
     *
     * There is no default value: it would be written in clear in the scenario.
     */
    private fun secret(node: CelMutableExpr, key: String): CelMutableExpr {
        isSecret = true
        val secret = locateErrors(node) { configuration.secret(key) } ?: fail(node, "The secret '$key' does not exist")
        return constant(node, secret.value)
    }

    /**
     * Converts the text into the type of the default value, when the latter is a literal, so that the type of
     * the result does not depend on whether the key is set.
     */
    private fun convert(node: CelMutableExpr, key: String, value: String, default: CelMutableExpr?): Any {
        val type = default?.takeIf { it.kind == Kind.CONSTANT }?.constant()?.kind
        return when (type) {
            CelConstant.Kind.INT64_VALUE -> value.toLongOrNull()
            CelConstant.Kind.DOUBLE_VALUE -> value.toDoubleOrNull()
            CelConstant.Kind.BOOLEAN_VALUE -> value.lowercase().toBooleanStrictOrNull()
            else -> value
        } ?: fail(node, "The value of '$key' does not have the same type as its default value")
    }

    /**
     * Creates the constant replacing [node], and keeping its identifier: the errors found later, such as a wrong type,
     * are then located on the reference written by the user.
     *
     * CEL has no constant for the durations, which are replaced by a call to its function `duration`.
     */
    private fun constant(node: CelMutableExpr, value: Any): CelMutableExpr = when (value) {
        is String -> CelMutableExpr.ofConstant(node.id(), CelConstant.ofValue(value))
        is Long -> CelMutableExpr.ofConstant(node.id(), CelConstant.ofValue(value))
        is Double -> CelMutableExpr.ofConstant(node.id(), CelConstant.ofValue(value))
        is Boolean -> CelMutableExpr.ofConstant(node.id(), CelConstant.ofValue(value))
        is Duration -> CelMutableExpr.ofCall(
            node.id(),
            CelMutableCall.create("duration", CelMutableExpr.ofConstant(newId--, CelConstant.ofValue(seconds(value))))
        )

        else -> fail(node, "The values of type ${value.javaClass.simpleName} are not supported")
    }

    /**
     * Writes the duration as expected by the function `duration` of CEL, for example `1.5s`.
     */
    private fun seconds(duration: Duration) =
        "${duration.seconds.toBigDecimal().add(duration.nano.toBigDecimal().movePointLeft(9)).toPlainString()}s"

    /**
     * Executes [block], converting the [IllegalArgumentException] thrown by the [ScenarioConfiguration], for example for a
     * value that does not have the declared type, into an error located on [node].
     */
    private fun <T> locateErrors(node: CelMutableExpr, block: () -> T): T = try {
        block()
    } catch (e: IllegalArgumentException) {
        fail(node, e.message.orEmpty())
    }

    /**
     * Throws an error with the position of [node] in the expression, the lines and columns starting from 1.
     */
    private fun fail(node: CelMutableExpr, message: String): Nothing {
        val location = source.positionsMap[node.id()]?.let { source.getOffsetLocation(it).orElse(null) }
        throw ExpressionCompilationException(message, location?.line ?: 1, (location?.column ?: 0) + 1)
    }

    companion object {

        private const val CONFIG = "config"

        private const val SECRET = "secret"

        private const val ENV = "env"

        private const val DYN = "dyn"

        private val INDEX_OPERATORS = setOf(Operator.INDEX.function, Operator.OPTIONAL_INDEX.function)

        fun describe(arguments: IntRange): String = when {
            arguments.last == Int.MAX_VALUE -> "at least ${arguments.first} argument(s)"
            arguments.first == arguments.last -> "${arguments.first} argument(s)"
            else -> "${arguments.first} to ${arguments.last} arguments"
        }
    }
}
