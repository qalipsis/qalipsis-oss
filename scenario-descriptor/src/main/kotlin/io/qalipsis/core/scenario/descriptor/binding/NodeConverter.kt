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

package io.qalipsis.core.scenario.descriptor.binding

import io.micronaut.core.beans.BeanIntrospection
import io.micronaut.core.beans.BeanIntrospector
import io.micronaut.core.beans.BeanProperty
import io.micronaut.core.convert.ConversionService
import io.micronaut.core.type.Argument
import io.qalipsis.api.scenario.descriptor.DescriptorNode
import io.qalipsis.api.scenario.descriptor.ListNode
import io.qalipsis.api.scenario.descriptor.ObjectNode
import io.qalipsis.api.scenario.descriptor.ScalarNode
import io.qalipsis.api.scenario.descriptor.configuration.ScenarioConfiguration
import io.qalipsis.api.scenario.descriptor.configuration.Secret
import io.qalipsis.api.scenario.descriptor.expression.EvaluationScope
import io.qalipsis.api.scenario.descriptor.expression.Expression
import io.qalipsis.api.scenario.descriptor.expression.ExpressionCompilationException
import io.qalipsis.api.scenario.descriptor.expression.ExpressionEngine
import io.qalipsis.core.scenario.descriptor.expression.ConstantExpression
import io.qalipsis.core.scenario.descriptor.expression.TemplateCompiler
import io.qalipsis.core.scenario.descriptor.expression.compose
import java.math.BigDecimal
import java.util.Collections
import java.util.IdentityHashMap

/**
 * Converts the nodes into values, expressions and plain configuration objects.
 */
internal class NodeConverter(
    private val engine: ExpressionEngine,
    private val conversionService: ConversionService<*>,
    private val configuration: ScenarioConfiguration = ScenarioConfiguration.EMPTY
) {

    private val templates = TemplateCompiler(engine, configuration)

    /**
     * Nodes whose expression uses a secret, by identity.
     */
    private val secretNodes: MutableSet<DescriptorNode> = Collections.newSetFromMap(IdentityHashMap())

    fun <T : Any> value(node: DescriptorNode, type: Argument<T>): T {
        val value = if (type.type == String::class.java && node is ScalarNode && !node.isTemplate()) {
            // Keeps the texts looking like numbers as they were written.
            node.text.takeIf { node.value != null }
        } else {
            constant(node)
        } ?: throw node.error("A value is expected")

        return convert(value, type)
            ?: throw node.error("The value '${describe(node, value)}' is not a valid ${type.type.simpleName}")
    }

    fun expression(node: DescriptorNode, variables: Set<String>): Expression<Any?> {
        val source = node.asScalar().text
        // Frequent confusion with the templates, for which the engine would only give an obscure syntax error.
        if (source.trimStart().startsWith("{{")) {
            throw node.error("An expression is expected, it should be written without {{ }}")
        }
        return compile(node) { engine.compile(source, variables, configuration) }
    }

    fun template(node: DescriptorNode, variables: Set<String>): Expression<Any?> = when (node) {
        is ScalarNode -> if (node.isTemplate()) {
            compile(node) { templates.compile(node.text, variables) }
        } else {
            ConstantExpression(node.value)
        }

        is ListNode -> node.items.map { template(it, variables) }.let { items ->
            compose(items) { scope -> items.map { it.evaluate(scope) } }
        }

        is ObjectNode -> node.fields.mapValues { (_, field) -> template(field, variables) }.let { fields ->
            compose(fields.values) { scope -> fields.mapValues { (_, field) -> field.evaluate(scope) } }
        }
    }

    /**
     * Returns the first node using a secret in the tree, among the nodes already converted, or `null` when there is none.
     */
    fun findSecret(node: DescriptorNode): DescriptorNode? = when (node) {
        is ScalarNode -> node.takeIf { it in secretNodes }
        is ListNode -> node.items.firstNotNullOfOrNull(::findSecret)
        is ObjectNode -> node.fields.values.firstNotNullOfOrNull(::findSecret)
    }

    fun bindBean(bean: Any, node: ObjectNode) {
        val introspection = BeanIntrospector.SHARED.findIntrospection(bean.javaClass)
            .orElseThrow { node.error("The type ${bean.javaClass.name} cannot be configured") }
        node.fields.forEach { (name, field) ->
            val property = introspection.getProperty(name).orElseThrow {
                node.errorOn(
                    name,
                    "The property '$name' is unknown, expected: ${introspection.beanProperties.joinToString { it.name }}"
                )
            }
            bindProperty(bean, property, field)
        }
    }

    /**
     * Sets a property of the bean from the node: when the node is an object and the property is itself a bean,
     * the bean of the property is configured field by field, else the node is converted to the type of the property.
     *
     * For example, `{ connection: { host: localhost, port: 8080 } }` configures the existing `connection` of the bean
     * (or a new instance), while `{ timeout: PT5S }` replaces the value of `timeout`.
     */
    @Suppress("UNCHECKED_CAST")
    private fun bindProperty(bean: Any, property: BeanProperty<Any, Any>, node: DescriptorNode) {
        val nested = if (node is ObjectNode) nestedBean(bean, property) else null
        when {
            nested != null -> {
                bindBean(nested, node as ObjectNode)
                if (!property.isReadOnly) property.set(bean, nested)
            }

            property.isReadOnly -> throw node.error("The property '${property.name}' cannot be set")
            else -> property.set(bean, value(node, property.asArgument() as Argument<Any>))
        }
    }

    /**
     * Returns the current value of the property or a new instance when it is an object to be configured, or `null`
     * when the property is another kind of value, such as a map.
     */
    private fun nestedBean(bean: Any, property: BeanProperty<Any, Any>): Any? {
        val current = if (property.isWriteOnly) null else property.get(bean)
        return if (current != null) {
            current.takeIf { BeanIntrospector.SHARED.findIntrospection(it.javaClass).isPresent }
        } else {
            BeanIntrospector.SHARED.findIntrospection(property.type).map(BeanIntrospection<Any>::instantiate).orElse(null)
        }
    }

    /**
     * Evaluates the tree of values without any runtime data.
     */
    private fun constant(node: DescriptorNode): Any? {
        // The variables are declared to make the difference between a wrong expression and one used at a wrong place.
        val template = template(node, RUNTIME_VARIABLES)
        if (!template.isConstant) {
            throw node.error(
                "The value has to be known when the scenario is loaded, it cannot depend on the input, the context or a random value"
            )
        }
        return template.evaluate(EvaluationScope(null))
    }

    /**
     * Converts a value into the expected type, or returns `null` when it is not possible.
     *
     * The conversion is stricter than the one of Micronaut: an unknown text is not a `false` [Boolean],
     * and a number cannot lose digits, such as `1.5` converted into the [Int] `1`.
     */
    private fun <T : Any> convert(value: Any, type: Argument<T>): T? = when {
        type.type.isInstance(value) && type.typeParameters.isEmpty() -> type.type.cast(value)
        type.type.isEnum && value is String -> enumConstant(type.type, value)
        // The conversion service considers any unknown text as false.
        type.wrapper() == Boolean::class.javaObjectType && value.toString() !in BOOLEANS -> null
        else -> conversionService.convert(value, type).orElse(null)?.takeUnless { isTruncated(value, it) }
    }

    /**
     * Finds the constant of an enum by its name, ignoring the case.
     */
    private fun <T : Any> enumConstant(type: Class<T>, name: String): T? =
        type.enumConstants.firstOrNull { (it as Enum<*>).name.equals(name.trim(), ignoreCase = true) }

    /**
     * Returns the boxed class of the type, for example [Boolean] instead of `boolean`, so that both are compared alike.
     */
    private fun Argument<*>.wrapper(): Class<*> = type.kotlin.javaObjectType

    /**
     * Detects the loss of digits when converting a number into a smaller type.
     */
    private fun isTruncated(value: Any, converted: Any): Boolean = value is Number && converted is Number
            && converted !is Double && converted !is Float
            && BigDecimal(value.toString()).compareTo(BigDecimal(converted.toString())) != 0

    /**
     * Compiles an expression, reporting its errors at the location of the node in the document,
     * the line and the column in the expression being added to the message.
     */
    private fun compile(node: DescriptorNode, compilation: () -> Expression<Any?>): Expression<Any?> = try {
        compilation().also { if (it.isSecret) secretNodes += node }
    } catch (e: ExpressionCompilationException) {
        throw node.error("${e.message} (line ${e.line}, column ${e.column} of the expression)", e)
    }

    /**
     * Returns the value for the error messages: as written in the document when it is a single value, for example `1.10`
     * rather than `1.1`, else as evaluated unless it contains a secret.
     */
    private fun describe(node: DescriptorNode, value: Any): String = when {
        node is ScalarNode -> node.text
        findSecret(node) != null -> Secret.MASK
        else -> value.toString()
    }

    /**
     * Returns `true` when the node is a text with at least one `{{ ... }}` placeholder.
     */
    private fun ScalarNode.isTemplate(): Boolean = value is String && TemplateCompiler.isTemplate(text)

    private companion object {
        val BOOLEANS = setOf("true", "false")

        val RUNTIME_VARIABLES = setOf(EvaluationScope.INPUT, EvaluationScope.CONTEXT, EvaluationScope.RECORD)
    }
}
